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


def acl_l2cap(flags: int, pdu: bytes, cid: int) -> tuple[int, bytes]:
    l2cap = struct.pack("<HH", len(pdu), cid) + pdu
    acl = struct.pack("<HH", 0x0001, len(l2cap)) + l2cap
    return flags, b"\x02" + acl


class BtsnoopSummaryTests(unittest.TestCase):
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
