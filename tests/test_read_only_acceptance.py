"""Additional read-only regression fixtures; no physical device or broker."""
import json
from pathlib import Path
import threading
import unittest
from datetime import datetime, timezone
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from monitor import FRAME, Snapshot, decode, server

ROOT = Path(__file__).resolve().parents[1]


class TransportWriteSafetyTests(unittest.TestCase):
    def test_android_sources_only_write_the_ble_notification_descriptor(self):
        source_root = ROOT / 'android/app/src/main/java'
        sources = '\n'.join(path.read_text() for path in source_root.rglob('*.kt'))
        self.assertNotRegex(sources, r'\.writeCharacteristic\s*\(')
        self.assertIn('writeDescriptor(descriptor, BleStatusSubscription.descriptorValue(subscriptionMode))', sources)
        self.assertIn('BluetoothGattCharacteristic.PROPERTY_INDICATE', sources)
        self.assertIn('descriptor.uuid == cccdUuid', sources)

    def test_tcp_and_python_ble_clients_have_no_controller_output_calls(self):
        tcp_source = (ROOT / 'android/app/src/main/java/com/openakorn/app/TcpMonitor.kt').read_text()
        self.assertIn('connection.getInputStream()', tcp_source)
        self.assertNotRegex(tcp_source, r'\.(?:getOutputStream|outputStream)\s*\(')
        python_source = (ROOT / 'monitor.py').read_text()
        self.assertNotRegex(python_source, r'\b(?:write_gatt_char|write_gatt_descriptor|sendall)\s*\(')

    def test_android_recovers_silent_ble_stalls_via_bounded_read_only_reconnect(self):
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        render_tick = activity.split('private val renderTick = object : Runnable {', 1)[1].split(
            'private val demoTick', 1,
        )[0]
        self.assertIn('BleReconnectPolicy.shouldReconnectForStaleStatus(', render_tick)
        self.assertIn('store.snapshot(SystemClock.elapsedRealtime()).state', render_tick)
        self.assertIn('errorCode = "ble-status-stale"', render_tick)
        self.assertIn('retryable = true', render_tick)

        policy = (ROOT / 'android/app/src/main/java/com/openakorn/app/BleReconnectPolicy.kt').read_text()
        self.assertIn('fun shouldReconnectForStaleStatus(', policy)
        self.assertIn('source == "ble" && state == LinkState.STALE && hasGatt && monitoringServiceStarted', policy)
        self.assertIn('BleReconnectPolicy.delayMillis(retryNumber)', activity)


class ProtocolFixtureTests(unittest.TestCase):
    def test_snapshot_exposes_timezone_aware_last_seen_and_keeps_it_after_disconnect(self):
        state = Snapshot()
        state.publish(
            decode(FRAME, 20), now=100,
            wall_now=datetime(2026, 12, 1, 7, 0, 0, tzinfo=timezone.utc),
        )
        self.assertEqual(state.get(now=101)['last_seen_at'], '2026-12-01T07:00:00Z')
        state.disconnect()
        disconnected = state.get(now=102)
        self.assertIsNone(disconnected['reading'])
        self.assertEqual(disconnected['last_seen_at'], '2026-12-01T07:00:00Z')

    def test_all_probe_sentinels_are_distinct_from_zero(self):
        frame = bytearray(FRAME)
        for offset in (0, 6, 10):
            frame[offset:offset + 4] = bytes.fromhex('03e81000')
        result = decode(bytes(frame), 20)
        for probe in ('pit', 'probe1', 'probe2'):
            with self.subTest(probe=probe):
                self.assertIsNone(result[probe]['current_f'])
                self.assertIsNone(result[probe]['current_c'])
                self.assertIsNone(result[probe]['target_f'])
                self.assertIsNone(result[probe]['target_c'])

    def test_alarm_remains_unknown_while_apk_derived_fan_setting_is_reported(self):
        self.assertIsNone(decode(FRAME, 20)['alarm'])
        self.assertEqual('auto', decode(FRAME, 20)['fan_mode'])
        self.assertIsNone(decode(FRAME, 20)['controller_error_code'])
        with self.assertRaises(ValueError):
            decode(FRAME[:14] + bytes.fromhex('1232') + FRAME[16:], 20)

    def test_apk_controller_message_labels_are_reported_without_interpreting_them_as_alarms(self):
        for code, label in ((1, 'ErH'), (2, 'ErP'), (3, 'ErF')):
            frame = bytearray(FRAME)
            frame[14:16] = bytes.fromhex(f'10{code}0')
            reading = decode(bytes(frame), 20)
            self.assertEqual(label, reading['controller_error_code'])
            self.assertIsNone(reading['alarm'])

    def test_example_misaligned_frame_rejected(self):
        # Not proof of universal alignment: raw TCP has no established checksum.
        with self.assertRaises(ValueError):
            decode(b'\xff' + FRAME[:-1], 20)

    def test_expired_snapshot_never_exposes_last_reading(self):
        state = Snapshot()
        state.publish(decode(FRAME, 20), now=100)
        self.assertIsNotNone(state.get(now=101)['reading'])
        self.assertIsNone(state.get(now=106)['reading'])
        state.disconnect()
        self.assertIsNone(state.get(now=101)['reading'])


class ReadOnlyHttpTests(unittest.TestCase):
    def test_loopback_demo_and_post_rejection(self):
        state = Snapshot()
        state.publish(decode(FRAME, 20))
        httpd = server(state, True, 0)
        worker = threading.Thread(target=httpd.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{httpd.server_port}'
        try:
            self.assertEqual(httpd.server_address[0], '127.0.0.1')
            with urlopen(base + '/api/status', timeout=3) as response:
                payload = json.load(response)
                self.assertTrue(payload['demo'])
                self.assertEqual(payload['schema_version'], 2)
                self.assertEqual(payload['source'], 'demo')
                self.assertTrue(payload['last_seen_at'].endswith('Z'))
                self.assertNotIn('raw_hex', payload['reading'])
                self.assertEqual(response.headers['Cache-Control'], 'no-store')
            with self.assertRaises(HTTPError) as error:
                urlopen(Request(base + '/api/command', data=b'{}',
                                method='POST'), timeout=3)
            self.assertEqual(error.exception.code, 405)
            error.exception.close()
            state.disconnect()
            with urlopen(base + '/api/status', timeout=3) as response:
                payload = json.load(response)
                self.assertEqual(payload['state'], 'disconnected')
                self.assertIsNone(payload['reading'])
        finally:
            httpd.shutdown()
            httpd.server_close()
            worker.join(3)


if __name__ == '__main__':
    unittest.main()
