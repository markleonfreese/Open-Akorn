#!/usr/bin/env python3
"""Summarize Android btsnoop metadata without printing Bluetooth payload values.

The output is suitable for sharing after checking that the capture itself is
private. It deliberately omits device addresses, packet bytes, ATT values and
wall-clock timestamps. It is not a protocol decoder or proof of firmware behavior.
"""

from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import dataclass
from pathlib import Path
import struct
import sys


MAGIC = b"btsnoop\x00"
HEADER_SIZE = 16
RECORD_HEADER_SIZE = 24
HCI_UART_DATALINK = 1002
MAX_PACKET_SIZE = 1_048_576
ATT_NAMES = {
    0x01: "Error Response",
    0x02: "Exchange MTU Request",
    0x03: "Exchange MTU Response",
    0x04: "Find Information Request",
    0x05: "Find Information Response",
    0x06: "Find By Type Value Request",
    0x07: "Find By Type Value Response",
    0x08: "Read By Type Request",
    0x09: "Read By Type Response",
    0x0A: "Read Request",
    0x0B: "Read Response",
    0x0C: "Read Blob Request",
    0x0D: "Read Blob Response",
    0x0E: "Read Multiple Request",
    0x0F: "Read Multiple Response",
    0x10: "Read By Group Type Request",
    0x11: "Read By Group Type Response",
    0x12: "Write Request",
    0x13: "Write Response",
    0x16: "Prepare Write Request",
    0x17: "Prepare Write Response",
    0x18: "Execute Write Request",
    0x19: "Execute Write Response",
    0x1B: "Handle Value Notification",
    0x1D: "Handle Value Indication",
    0x1E: "Handle Value Confirmation",
    0x52: "Write Command",
    0xD2: "Signed Write Command",
}
SMP_NAMES = {
    0x01: "Pairing Request",
    0x02: "Pairing Response",
    0x03: "Pairing Confirm",
    0x04: "Pairing Random",
    0x05: "Pairing Failed",
    0x06: "Encryption Information",
    0x07: "Master Identification",
    0x08: "Identity Information",
    0x09: "Identity Address Information",
    0x0A: "Signing Information",
    0x0B: "Security Request",
    0x0C: "Pairing Public Key",
    0x0D: "Pairing DHKey Check",
    0x0E: "Keypress Notification",
}


class CaptureError(ValueError):
    """Raised when a snoop file is malformed or uses an unsupported link type."""


@dataclass(frozen=True)
class Record:
    timestamp: int
    flags: int
    original_length: int
    cumulative_drops: int
    packet: bytes


def _read_records(data: bytes) -> tuple[int, list[Record]]:
    if len(data) < HEADER_SIZE or data[:8] != MAGIC:
        raise CaptureError("Not a btsnoop file (header missing or invalid).")
    version, datalink = struct.unpack_from(">II", data, 8)
    if version != 1:
        raise CaptureError(f"Unsupported btsnoop version: {version}.")
    if datalink != HCI_UART_DATALINK:
        raise CaptureError(
            f"Unsupported datalink type {datalink}; expected HCI UART/H4 (1002)."
        )

    records: list[Record] = []
    offset = HEADER_SIZE
    while offset < len(data):
        if len(data) - offset < RECORD_HEADER_SIZE:
            raise CaptureError("Truncated btsnoop record header.")
        original_len, included_len, flags, drops, timestamp = struct.unpack_from(
            ">IIIIQ", data, offset
        )
        offset += RECORD_HEADER_SIZE
        if included_len > MAX_PACKET_SIZE or included_len > original_len:
            raise CaptureError("Invalid or excessive btsnoop packet length.")
        end = offset + included_len
        if end > len(data):
            raise CaptureError("Truncated btsnoop packet data.")
        records.append(Record(timestamp, flags, original_len, drops, data[offset:end]))
        offset = end
    return datalink, records


def _att_event(payload: bytes) -> tuple[str, int | None, int] | None:
    if not payload:
        return None
    opcode = payload[0]
    name = ATT_NAMES.get(opcode)
    if name is None:
        return None

    # ATT value bytes are never returned. Only an attribute handle and value
    # length are retained for operations that carry a single handle/value.
    if opcode in (0x01,):  # Error Response: request opcode, handle, error code
        if len(payload) >= 5:
            return name, int.from_bytes(payload[2:4], "little"), 0
        return name, None, 0
    if opcode in (0x12, 0x16, 0x17, 0x1B, 0x1D, 0x52, 0xD2):
        if len(payload) >= 3:
            return name, int.from_bytes(payload[1:3], "little"), len(payload) - 3
        return name, None, 0
    if opcode in (0x0A, 0x0C, 0x0B, 0x0D):
        if opcode in (0x0A, 0x0C):
            if len(payload) >= 3:
                return name, int.from_bytes(payload[1:3], "little"), 0
            return name, None, 0
        return name, None, len(payload) - 1
    if opcode in (0x02, 0x03) and len(payload) >= 3:
        return name, None, 2
    return name, None, max(0, len(payload) - 1)


def summarize(data: bytes) -> str:
    """Return a payload-redacted timeline of a btsnoop HCI H4 capture."""
    datalink, records = _read_records(data)
    counts: Counter[str] = Counter()
    att_events: list[tuple[float, str, int, int | None, int]] = []
    smp_events: list[tuple[float, str, str, int]] = []
    first_time = records[0].timestamp if records else 0
    last_time = first_time
    truncated_records = 0

    for record in records:
        last_time = record.timestamp
        truncated_records += record.original_length > len(record.packet)
        packet = record.packet
        if not packet:
            counts["empty"] += 1
            continue
        kind = packet[0]
        direction = "controller→host" if record.flags & 1 else "host→controller"
        if kind == 0x01:
            counts["command"] += 1
            continue
        if kind == 0x04:
            counts["event"] += 1
            continue
        if kind == 0x02:
            counts["acl"] += 1
            if len(packet) < 5:
                counts["malformed_acl"] += 1
                continue
            acl_len = int.from_bytes(packet[3:5], "little")
            if acl_len != len(packet) - 5 or acl_len < 4:
                counts["unparsed_acl"] += 1
                continue
            l2cap_len = int.from_bytes(packet[5:7], "little")
            cid = int.from_bytes(packet[7:9], "little")
            l2cap_payload = packet[9:]
            if l2cap_len != len(l2cap_payload):
                counts["unparsed_acl"] += 1
                continue
            if cid == 0x0004:
                counts["att_pdu"] += 1
                event = _att_event(l2cap_payload)
                if event:
                    name, handle, value_len = event
                    relative = (record.timestamp - first_time) / 1_000_000
                    att_events.append((relative, direction, l2cap_payload[0], handle, value_len))
                    counts[f"att:{name}"] += 1
                else:
                    counts["att:unclassified"] += 1
            elif cid == 0x0006:
                counts["smp_pdu"] += 1
                if l2cap_payload and l2cap_payload[0] in SMP_NAMES:
                    relative = (record.timestamp - first_time) / 1_000_000
                    name = SMP_NAMES[l2cap_payload[0]]
                    smp_events.append((relative, direction, name, len(l2cap_payload)))
                    counts[f"smp:{name}"] += 1
                else:
                    counts["smp:unclassified"] += 1
            else:
                counts["non_att_l2cap"] += 1
            continue
        counts["other_hci"] += 1

    duration = max(0, last_time - first_time) / 1_000_000 if records else 0
    lines = [
        f"btsnoop version 1; HCI UART/H4 datalink ({datalink})",
        f"Records: {len(records)}; capture span: {duration:.3f}s relative (wall-clock time omitted)",
        f"Capture loss: cumulative_drops={records[-1].cumulative_drops if records else 0}; truncated_records={truncated_records}",
        "HCI records: " + ", ".join(
            f"{kind}={counts[kind]}" for kind in ("command", "event", "acl", "other_hci", "empty")
        ),
        "ACL summary: " + ", ".join(
            f"{kind}={counts[kind]}"
            for kind in ("att_pdu", "smp_pdu", "non_att_l2cap", "unparsed_acl", "malformed_acl")
        ),
        "SMP pairing/security operations (separate from app-level GATT writes):",
    ]
    for relative, direction, name, pdu_len in smp_events:
        lines.append(f"  +{relative:.3f}s {direction} {name} pdu_len={pdu_len}")
    if not smp_events:
        lines.append("  (No recognized SMP operations in this capture.)")
    lines.extend([
        "ATT operations (payload values, device addresses, and wall-clock timestamps omitted):",
    ])
    for relative, direction, opcode, handle, value_len in att_events:
        handle_text = f" handle=0x{handle:04x}" if handle is not None else ""
        value_text = f" value_len={value_len}" if value_len else ""
        name = ATT_NAMES.get(opcode, "Unclassified ATT")
        lines.append(f"  +{relative:.3f}s {direction} {name}{handle_text}{value_text}")
    if not att_events:
        lines.append("  (No recognized ATT operations in this capture.)")
    lines.append(
        "Limit: the summary hides every ATT value and cannot establish protocol meaning, "
        "controller acceptance, or server dependence."
    )
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("capture", type=Path, help="private extracted .btsnoop/.log file")
    args = parser.parse_args(argv)
    try:
        output = summarize(args.capture.read_bytes())
    except (OSError, CaptureError) as error:
        print(f"Capture summary failed: {error}", file=sys.stderr)
        return 2
    print(output, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
