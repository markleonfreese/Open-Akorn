"""The same language-neutral byte fixtures are consumed by Python and Android."""
import csv
import unittest
from pathlib import Path

from monitor import decode, decode_ble_status_notification


FIXTURES = Path(__file__).resolve().parents[1] / 'protocol-fixtures' / 'status.csv'


class SharedFixtureTests(unittest.TestCase):
    def test_all_shared_status_fixtures(self):
        with FIXTURES.open(newline='', encoding='utf-8') as handle:
            rows = list(csv.DictReader(handle))
        self.assertEqual(len(rows), 13)
        self.assertTrue(all(None not in row for row in rows))
        allowed_provenance = {
            'synthetic-apk-derived-2.0.8',
            'community-report',
            'synthetic-invalid',
        }

        for fixture in rows:
            with self.subTest(fixture=fixture['name']):
                self.assertIn(fixture['provenance'], allowed_provenance)
                if fixture['valid'] == 'true':
                    self.assertEqual('synthetic-apk-derived-2.0.8', fixture['provenance'])
                payload = bytes.fromhex(fixture['payload_hex'])
                if fixture['valid'] != 'true':
                    message = 'unresolved native unit' if fixture['name'] == 'legacy_16_byte_ambiguous_rejected' else '.*'
                    with self.assertRaisesRegex(ValueError, message):
                        self.decode_fixture(fixture, payload)
                    continue

                reading = self.decode_fixture(fixture, payload)
                self.assertEqual(self.integer(fixture['pit_current_f']), reading['pit']['current_f'])
                self.assertEqual(self.integer(fixture['pit_target_f']), reading['pit']['target_f'])
                self.assertEqual(self.integer(fixture['probe1_current_f']), reading['probe1']['current_f'])
                self.assertEqual(self.integer(fixture['probe1_target_f']), reading['probe1']['target_f'])
                self.assertEqual(self.integer(fixture['probe2_current_f']), reading['probe2']['current_f'])
                self.assertEqual(self.integer(fixture['probe2_target_f']), reading['probe2']['target_f'])
                expected_alarm = {'true': True, 'false': False, '': None}[fixture['alarm_active']]
                self.assertEqual(expected_alarm, reading['alarm'])
                self.assertEqual(fixture['fan_mode'] or None, reading['fan_mode'])
                self.assertEqual(self.integer(fixture['fan_percent']), reading['fan_percent'])
                self.assertEqual(self.integer(fixture['fan_raw']), reading['fan_raw'])
                self.assertEqual(fixture['native_unit'] or None, reading['native_unit'])
                self.assertEqual(fixture['controller_state'] or None, reading['controller_state'])
                self.assertEqual(fixture['timer_raw'] or None, reading['timer_raw'])
                self.assertEqual(self.integer(fixture['controller_timer_minutes']),
                                 reading['controller_timer_minutes'])
                self.assertEqual(fixture['controller_error_code'] or None,
                                 reading['controller_error_code'])

    @staticmethod
    def decode_fixture(fixture, payload):
        if fixture['transport'] == 'ble':
            return decode_ble_status_notification(payload)
        return decode(payload, int(fixture['frame_size']))

    @staticmethod
    def integer(value):
        return int(value) if value else None


if __name__ == '__main__':
    unittest.main()
