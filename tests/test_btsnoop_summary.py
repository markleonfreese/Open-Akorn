import struct
import unittest

from scripts.summarize_btsnoop import CaptureError, summarize


def btsnoop(*packets: tuple[int, bytes], datalink: int = 1002) -> bytes:
    result = bytearray(b"btsnoop\x00" + struct.pack(">II", 1, datalink))
    timestamp = 0x00DC_DDB3_0F2F_8000
    for flags, packet in packets:
        result.extend(struct.pack(">IIIIQ", len(packet), len(packet), flags, 0, timestamp))
        result.extend(packet)
        timestamp += 250_000
    return bytes(result)


def acl_l2cap(flags: int, pdu: bytes, cid: int, *, handle: int = 1, pb: int = 0) -> tuple[int, bytes]:
    l2cap = struct.pack("<HH", len(pdu), cid) + pdu
    acl = struct.pack("<HH", handle | (pb << 12), len(l2cap)) + l2cap
    return flags, b"\x02" + acl


def acl_fragment(flags: int, fragment: bytes, *, handle: int = 1, pb: int) -> tuple[int, bytes]:
    acl = struct.pack("<HH", handle | (pb << 12), len(fragment)) + fragment
    return flags, b"\x02" + acl


class BtsnoopSummaryTests(unittest.TestCase):
    def test_reports_service_and_characteristic_uuids_for_gatt_discovery(self):
        secret = b"PAIR-CODE-7391"
        output = summarize(
            btsnoop(
                acl_l2cap(1, b"\x11\x06\x01\x00\x05\x00\x00\x18", 0x0004),
                acl_l2cap(0, b"\x08\x01\x00\x05\x00\x03\x28", 0x0004),
                acl_l2cap(1, b"\x09\x07\x02\x00\x12\x03\x00\xe0\xfe", 0x0004),
                acl_l2cap(0, b"\x12\x03\x00" + secret, 0x0004),
            )
        )

        self.assertIn("service handles=0x0001-0x0005 uuid=0x1800", output)
        self.assertIn(
            "characteristic declaration=0x0002 value_handle=0x0003 properties=0x12 uuid=0xfee0",
            output,
        )
        self.assertIn("Write Request handle=0x0003", output)
        self.assertNotIn("PAIR-CODE", output)
        self.assertNotIn("7391", output)
        self.assertNotIn(secret.hex(), output)

    def test_reports_128_bit_uuid_from_find_information_response(self):
        raw_uuid = bytes.fromhex("78563412bc9af0de1122334455667788")
        output = summarize(
            btsnoop(acl_l2cap(1, b"\x05\x02\x0a\x00" + raw_uuid, 0x0004))
        )

        self.assertIn(
            "attribute handle=0x000a uuid=88776655-4433-2211-def0-9abc12345678",
            output,
        )
        self.assertNotIn(raw_uuid.hex(), output)

    def test_opaque_read_by_type_response_is_not_mistaken_for_a_uuid(self):
        opaque = bytes.fromhex("a1b2c3d4e5")
        output = summarize(
            btsnoop(acl_l2cap(1, b"\x09\x07\x02\x00" + opaque, 0x0004))
        )

        self.assertIn("Read By Type Response", output)
        self.assertIn("No recognized GATT discovery UUIDs", output)
        self.assertNotIn("0xb2a1", output)
        self.assertNotIn(opaque.hex(), output)

    def test_characteristic_response_requires_matching_connection_and_request(self):
        response = b"\x09\x07\x02\x00\x12\x03\x00\xe0\xfe"
        output = summarize(
            btsnoop(
                acl_l2cap(0, b"\x08\x01\x00\x05\x00\x03\x28", 0x0004),
                acl_l2cap(1, response, 0x0005),
            )
        )

        self.assertIn("No recognized GATT discovery UUIDs", output)
        self.assertNotIn("uuid=0xfee0", output)

    def test_reports_att_operation_metadata_without_value_bytes(self):
        # Synthetic sentinel stands in for any secret-bearing application value.
        secret = b"PAIR-CODE-7391"
        write_request = b"\x12\x0e\x00" + secret
        output = summarize(
            btsnoop(
                acl_l2cap(0, write_request, 0x0004),
                acl_l2cap(1, b"\x13", 0x0004),
                acl_l2cap(1, b"\x1b\x0e\x00" + b"reading", 0x0004),
            )
        )

        self.assertIn("host→controller Write Request handle=0x000e", output)
        self.assertIn(f"value_len={len(secret)}", output)
        self.assertIn("controller→host Write Response", output)
        self.assertIn("Handle Value Notification handle=0x000e value_len=7", output)
        self.assertNotIn("PAIR-CODE", output)
        self.assertNotIn("7391", output)
        self.assertNotIn(secret.hex(), output)

    def test_reassembles_fragmented_att_write_without_printing_values(self):
        secret = b"PAIR-CODE-7391"
        att = b"\x12\x0e\x00" + secret
        l2cap = struct.pack("<HH", len(att), 0x0004) + att
        output = summarize(
            btsnoop(
                acl_fragment(0, l2cap[:8], pb=0),
                acl_fragment(0, l2cap[8:], pb=1),
            )
        )

        self.assertIn("acl=2", output)
        self.assertIn("acl_fragment_start=1", output)
        self.assertIn("acl_continuation=1", output)
        self.assertIn("host→controller Write Request handle=0x000e", output)
        self.assertIn(f"value_len={len(secret)}", output)
        self.assertNotIn("PAIR-CODE", output)
        self.assertNotIn("7391", output)
        self.assertNotIn(secret.hex(), output)

    def test_incomplete_fragments_are_reported_but_not_decoded(self):
        att = b"\x12\x0e\x00PAIR-CODE-7391"
        l2cap = struct.pack("<HH", len(att), 0x0004) + att
        output = summarize(btsnoop(acl_fragment(0, l2cap[:8], pb=0)))

        self.assertIn("acl_fragment_start=1", output)
        self.assertIn("incomplete_l2cap=1", output)
        self.assertIn("No recognized ATT operations", output)
        self.assertNotIn("PAIR-CODE", output)

    def test_recorded_packet_loss_breaks_fragment_reassembly(self):
        att = b"\x12\x0e\x00PAIR-CODE-7391"
        l2cap = struct.pack("<HH", len(att), 0x0004) + att
        first = acl_fragment(0, l2cap[:8], pb=0)
        continuation = acl_fragment(0, l2cap[8:], pb=1)
        capture = bytearray(btsnoop(first, continuation))
        second_record_header = 16 + 24 + len(first[1])
        struct.pack_into(">I", capture, second_record_header + 12, 1)
        output = summarize(bytes(capture))

        self.assertIn("cumulative_drops=1", output)
        self.assertIn("incomplete_l2cap=1", output)
        self.assertIn("unparsed_acl=1", output)
        self.assertIn("No recognized ATT operations", output)
        self.assertNotIn("PAIR-CODE", output)

    def test_truncated_record_breaks_fragment_reassembly(self):
        att = b"\x12\x0e\x00PAIR-CODE-7391"
        l2cap = struct.pack("<HH", len(att), 0x0004) + att
        first = acl_fragment(0, l2cap[:8], pb=0)
        second = acl_fragment(0, l2cap[8:12], pb=1)
        third = acl_fragment(0, l2cap[12:], pb=1)
        capture = bytearray(btsnoop(first, second, third))
        second_record_header = 16 + 24 + len(first[1])
        struct.pack_into(">I", capture, second_record_header, len(second[1]) + 1)
        output = summarize(bytes(capture))

        self.assertIn("truncated_records=1", output)
        self.assertIn("incomplete_l2cap=1", output)
        self.assertIn("unparsed_acl=2", output)
        self.assertIn("No recognized ATT operations", output)
        self.assertNotIn("PAIR-CODE", output)

    def test_distinguishes_standard_smp_pairing_from_gatt_att(self):
        # The six trailing bytes are synthetic pairing parameters and must stay hidden.
        parameters = b"\x01\x06\x00\x00\x10\x07\x07"
        output = summarize(
            btsnoop(
                acl_l2cap(0, parameters, 0x0006),
                acl_l2cap(1, b"\x02\x06\x00\x00\x10\x07\x07", 0x0006),
            )
        )
        self.assertIn("Pairing Request pdu_len=7", output)
        self.assertIn("Pairing Response pdu_len=7", output)
        self.assertNotIn(parameters.hex(), output)

    def test_counts_acl_even_when_att_is_not_decodable(self):
        output = summarize(btsnoop((0, b"\x02\x01\x00\x08\x00\x04\x00\x02\x00\x08\x00")))
        self.assertIn("acl=1", output)
        self.assertIn("unparsed_acl=1", output)
        self.assertIn("No recognized ATT operations", output)

    def test_does_not_treat_previously_used_packet_boundary_flag_as_complete(self):
        output = summarize(btsnoop(acl_l2cap(0, b"\x12\x0e\x00VALUE", 0x0004, pb=3)))

        self.assertIn("unparsed_acl=1", output)
        self.assertIn("No recognized ATT operations", output)
        self.assertNotIn("Write Request", output)
        self.assertNotIn("VALUE", output)

    def test_rejects_non_btsnoop_and_unknown_datalink(self):
        with self.assertRaises(CaptureError):
            summarize(b"not a snoop file")
        with self.assertRaises(CaptureError):
            summarize(btsnoop(datalink=99))

    def test_rejects_truncated_records(self):
        valid = btsnoop((0, b"\x04\x0e\x00"))
        with self.assertRaises(CaptureError):
            summarize(valid[:-1])

    def test_reports_record_loss_metadata(self):
        capture = bytearray(btsnoop((0, b"\x04\x0e\x00")))
        struct.pack_into(">II", capture, 16, 8, 3)
        struct.pack_into(">I", capture, 28, 2)
        output = summarize(bytes(capture))
        self.assertIn("cumulative_drops=2", output)
        self.assertIn("truncated_records=1", output)


if __name__ == "__main__":
    unittest.main()
