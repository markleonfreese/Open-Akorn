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
from uuid import UUID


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


def _uuid_text(value: bytes) -> str | None:
    """Format only UUID fields identified by the GATT discovery structure."""
    if len(value) == 2:
        return f"0x{int.from_bytes(value, 'little'):04x}"
    if len(value) == 16:
        return str(UUID(bytes=value[::-1]))
    return None


def _att_discovery(payload: bytes, requested_type: bytes | None = None) -> list[str]:
    """Extract service/attribute UUID metadata, never opaque characteristic values."""
    if not payload:
        return []
    opcode = payload[0]
    entries: list[str] = []

    # Find Information Response: each item is a handle and an explicitly
    # typed 16-bit or 128-bit UUID, so these fields are safe to report.
    if opcode == 0x05 and len(payload) >= 2:
        entry_size = {0x01: 4, 0x02: 18}.get(payload[1])
        if entry_size is None or (len(payload) - 2) % entry_size:
            return []
        for offset in range(2, len(payload), entry_size):
            handle = int.from_bytes(payload[offset:offset + 2], "little")
            uuid = _uuid_text(payload[offset + 2:offset + entry_size])
            if uuid is not None:
                entries.append(f"attribute handle=0x{handle:04x} uuid={uuid}")

    # Read By Group Type Response carries start/end handles plus a service UUID.
    elif opcode == 0x11 and len(payload) >= 2:
        entry_size = payload[1]
        if entry_size not in (6, 20) or (len(payload) - 2) % entry_size:
            return []
        for offset in range(2, len(payload), entry_size):
            start = int.from_bytes(payload[offset:offset + 2], "little")
            end = int.from_bytes(payload[offset + 2:offset + 4], "little")
            uuid = _uuid_text(payload[offset + 4:offset + entry_size])
            if uuid is not None:
                entries.append(f"service handles=0x{start:04x}-0x{end:04x} uuid={uuid}")

    # Read By Type Response values are opaque in general. Decode their UUID
    # bytes only when the matching request explicitly queried the standard
    # Characteristic Declaration type (0x2803).
    elif opcode == 0x09 and requested_type == b"\x03\x28" and len(payload) >= 2:
        entry_size = payload[1]
        if entry_size not in (7, 21) or (len(payload) - 2) % entry_size:
            return []
        for offset in range(2, len(payload), entry_size):
            declaration = int.from_bytes(payload[offset:offset + 2], "little")
            properties = payload[offset + 2]
            value_handle = int.from_bytes(payload[offset + 3:offset + 5], "little")
            uuid = _uuid_text(payload[offset + 5:offset + entry_size])
            if uuid is not None:
                entries.append(
                    f"characteristic declaration=0x{declaration:04x} "
                    f"value_handle=0x{value_handle:04x} properties=0x{properties:02x} uuid={uuid}"
                )
    return entries


def _l2cap_fragment(
    packet: bytes,
    direction: str,
    pending: dict[tuple[str, int], tuple[int, bytearray]],
    counts: Counter[str],
) -> tuple[int, int, bytes] | None:
    """Return a complete L2CAP PDU, reassembling HCI ACL fragments by link."""
    if len(packet) < 5:
        counts["malformed_acl"] += 1
        return None
    handle_flags = int.from_bytes(packet[1:3], "little")
    handle = handle_flags & 0x0FFF
    packet_boundary = (handle_flags >> 12) & 0x03
    acl_len = int.from_bytes(packet[3:5], "little")
    fragment = packet[5:]
    if acl_len != len(fragment):
        counts["unparsed_acl"] += 1
        return None

    key = (direction, handle)
    if packet_boundary == 0x01:  # continuation
        current = pending.get(key)
        if current is None:
            counts["unparsed_acl"] += 1
            return None
        expected, assembled = current
        assembled.extend(fragment)
        if len(assembled) > expected or len(assembled) > MAX_PACKET_SIZE:
            pending.pop(key, None)
            counts["malformed_acl"] += 1
            return None
        counts["acl_continuation"] += 1
        if len(assembled) < expected:
            return None
        pending.pop(key, None)
        l2cap = bytes(assembled)
    elif packet_boundary in (0x00, 0x02):  # first fragment or an unfragmented PDU
        # A new start supersedes a truncated prior PDU on the same ACL link.
        if key in pending:
            pending.pop(key, None)
            counts["incomplete_l2cap"] += 1
        if len(fragment) < 4:
            counts["unparsed_acl"] += 1
            return None
        l2cap_len = int.from_bytes(fragment[:2], "little")
        expected = 4 + l2cap_len
        if expected > MAX_PACKET_SIZE:
            counts["malformed_acl"] += 1
            return None
        if len(fragment) > expected:
            counts["malformed_acl"] += 1
            return None
        if len(fragment) < expected:
            pending[key] = (expected, bytearray(fragment))
            counts["acl_fragment_start"] += 1
            return None
        if len(fragment) != expected:
            counts["unparsed_acl"] += 1
            return None
        l2cap = fragment
    else:  # Reserved/previously-used PB values are not interpreted.
        counts["unparsed_acl"] += 1
        return None

    cid = int.from_bytes(l2cap[2:4], "little")
    return handle, cid, l2cap[4:]


def summarize(data: bytes) -> str:
    """Return a payload-redacted timeline of a btsnoop HCI H4 capture."""
    datalink, records = _read_records(data)
    counts: Counter[str] = Counter()
    att_events: list[tuple[float, str, int, int | None, int]] = []
    discovery_events: list[tuple[float, str, str]] = []
    smp_events: list[tuple[float, str, str, int]] = []
    first_time = records[0].timestamp if records else 0
    last_time = first_time
    truncated_records = 0
    pending_l2cap: dict[tuple[str, int], tuple[int, bytearray]] = {}
    pending_att_requests: dict[tuple[int, str], bytes] = {}
    previous_drops = 0

    for record in records:
        last_time = record.timestamp
        truncated = record.original_length > len(record.packet)
        truncated_records += truncated
        if record.cumulative_drops > previous_drops or truncated:
            counts["incomplete_l2cap"] += len(pending_l2cap)
            pending_l2cap.clear()
            pending_att_requests.clear()
        previous_drops = max(previous_drops, record.cumulative_drops)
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
            l2cap_pdu = _l2cap_fragment(packet, direction, pending_l2cap, counts)
            if l2cap_pdu is None:
                continue
            link_handle, cid, l2cap_payload = l2cap_pdu
            if cid == 0x0004:
                counts["att_pdu"] += 1
                requested_type = None
                if l2cap_payload and l2cap_payload[0] == 0x08 and len(l2cap_payload) in (7, 21):
                    requested_type = l2cap_payload[5:]
                    pending_att_requests[(link_handle, direction)] = requested_type
                elif l2cap_payload and l2cap_payload[0] == 0x09:
                    request_direction = "controller→host" if direction == "host→controller" else "host→controller"
                    requested_type = pending_att_requests.pop((link_handle, request_direction), None)
                relative = (record.timestamp - first_time) / 1_000_000
                discovery_events.extend(
                    (relative, direction, event)
                    for event in _att_discovery(l2cap_payload, requested_type)
                )
                event = _att_event(l2cap_payload)
                if event:
                    name, handle, value_len = event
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
    counts["incomplete_l2cap"] += len(pending_l2cap)
    lines = [
        f"btsnoop version 1; HCI UART/H4 datalink ({datalink})",
        f"Records: {len(records)}; capture span: {duration:.3f}s relative (wall-clock time omitted)",
        f"Capture loss: cumulative_drops={records[-1].cumulative_drops if records else 0}; truncated_records={truncated_records}",
        "HCI records: " + ", ".join(
            f"{kind}={counts[kind]}" for kind in ("command", "event", "acl", "other_hci", "empty")
        ),
        "ACL summary: " + ", ".join(
            f"{kind}={counts[kind]}"
            for kind in (
                "att_pdu", "smp_pdu", "non_att_l2cap", "acl_fragment_start",
                "acl_continuation", "incomplete_l2cap", "unparsed_acl", "malformed_acl",
            )
        ),
        "SMP pairing/security operations (separate from app-level GATT writes):",
    ]
    for relative, direction, name, pdu_len in smp_events:
        lines.append(f"  +{relative:.3f}s {direction} {name} pdu_len={pdu_len}")
    if not smp_events:
        lines.append("  (No recognized SMP operations in this capture.)")
    lines.extend([
        "GATT discovery metadata (UUID fields only; opaque values omitted):",
    ])
    for relative, direction, event in discovery_events:
        lines.append(f"  +{relative:.3f}s {direction} {event}")
    if not discovery_events:
        lines.append("  (No recognized GATT discovery UUIDs in this capture.)")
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
        "Limit: the summary hides opaque ATT values and cannot establish protocol meaning, "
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
