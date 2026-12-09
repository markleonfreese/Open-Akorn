import unittest
import asyncio
import socket
import threading
import time
from contextlib import redirect_stdout
from io import BytesIO, StringIO
from pathlib import Path
from types import SimpleNamespace

from monitor import (BLE_STATUS_HEADER, BLE_STATUS_SERVICE_UUID, BLE_STATUS_UUID,
                     BleStatusFrameAssembler, FRAME, Snapshot,
                     decode, decode_ble_status_notification, demo_reading, read_frames,
                     receive, receive_ble, receive_ble_worker)

# Community-documented core example plus synthetic AKORN fan extension.
FRAME = bytes.fromhex('006900e110000045006003e81000100010321100')
BLE_SERVICE_UUID = '0000aaaa-0000-1000-8000-00805f9b34fb'

class MonitorTests(unittest.TestCase):
    def test_temperature_and_sentinels(self):
        v = decode(FRAME, 20)
        self.assertEqual(v['pit']['current_c'], 40.6)
        self.assertEqual(v['pit']['target_f'], 225)
        self.assertIsNone(v['probe2']['current_c'])
        self.assertIsNone(v['probe2']['target_c'])
        self.assertEqual(v['fan_mode'], 'auto')
        self.assertEqual(v['native_unit'], 'fahrenheit')
        self.assertEqual(v['controller_state'], 'on')
        self.assertEqual(v['timer_raw'], '1000')
        self.assertIsNone(v['alarm'])
        self.assertIsNone(v['fan_percent'])
        self.assertIsNone(v['controller_timer_minutes'])
        self.assertEqual(v['fan_raw'], 4146)

    def test_demo_reading_supports_configured_temperatures_probes_and_alarm(self):
        value = demo_reading(
            pit_c=100.0, pit_target_c=121.1,
            probe1_c=20.6, probe1_target_c=35.6,
            disconnected_probes=(2,), alarm=True,
        )
        self.assertEqual(value['pit']['current_f'], 212)
        self.assertEqual(value['pit']['current_c'], 100.0)
        self.assertEqual(value['pit']['target_c'], 121.1)
        self.assertEqual(value['probe1']['current_c'], 20.6)
        self.assertIsNone(value['probe2']['current_c'])
        self.assertIsNone(value['probe2']['target_c'])
        self.assertTrue(value['alarm'])

    def test_demo_default_matches_shared_fixture_and_does_not_offer_legacy_profile(self):
        self.assertEqual(demo_reading(), decode(FRAME, 20))

    def test_demo_rejects_non_protocol_temperature_ranges(self):
        for value in (float('nan'), -18.0, 399.0):
            with self.subTest(value=value), self.assertRaises(ValueError):
                demo_reading(pit_c=value)

    def test_demo_only_disconnects_meat_probes(self):
        with self.assertRaisesRegex(ValueError, 'only probes 1 and 2'):
            demo_reading(disconnected_probes=(0,))

    def test_apk_derived_fan_setting_is_reported_but_alarm_remains_unknown(self):
        v = decode(FRAME[:16] + bytes([0, 5, 17, 0]), 20)
        self.assertEqual(v['fan_mode'], 'manual')
        self.assertEqual(v['fan_percent'], 5)
        self.assertEqual(v['fan_raw'], 5)
        self.assertIsNone(v['alarm'])

    def test_unclassified_fan_setting_keeps_raw_value_for_diagnostics(self):
        frame = bytearray(FRAME)
        frame[16:18] = (512).to_bytes(2, 'big')
        reading = decode(bytes(frame), 20)
        self.assertIsNone(reading['fan_mode'])
        self.assertIsNone(reading['fan_percent'])
        self.assertEqual(reading['fan_raw'], 512)

    def test_legacy_profile_fails_closed_without_native_unit_semantics(self):
        with self.assertRaisesRegex(ValueError, 'unresolved native unit'):
            decode(FRAME[:16], 16)
        with self.assertRaisesRegex(ValueError, 'unresolved native unit'):
            list(read_frames(BytesIO(FRAME[:16]), 16))

    def test_legacy_live_profile_is_reported_ambiguous_without_connecting(self):
        state = Snapshot()
        with redirect_stdout(StringIO()):
            receive('192.168.1.2', 16, state, retry_delay=0)
        snapshot = state.get(now=0)
        self.assertEqual('ambiguous-status-profile', snapshot['last_error_code'])
        self.assertIsNone(snapshot['reading'])

    def test_wrong_size_and_bad_header(self):
        for frame in (FRAME[:-1], FRAME + b'x', FRAME[:14] + bytes.fromhex('1232') + FRAME[16:]):
            with self.assertRaises(ValueError):
                decode(frame, 20)

    def test_unknown_temperature_rejected(self):
        with self.assertRaises(ValueError):
            decode(b'\xff\xff' + FRAME[2:], 20)

    def test_unknown_packed_unit_rejected(self):
        with self.assertRaises(ValueError):
            decode(FRAME[:14] + bytes.fromhex('1232') + FRAME[16:], 20)

    def test_native_celsius_is_normalized_once(self):
        value = decode(bytes.fromhex('0064006e10000014002303e81000113210321100'), 20)
        self.assertEqual(value['native_unit'], 'celsius')
        self.assertEqual(value['pit']['current_c'], 100.0)
        self.assertEqual(value['pit']['current_f'], 212)
        self.assertEqual(value['pit']['target_c'], 110.0)
        self.assertEqual(value['probe1']['current_c'], 20.0)

    def test_stream_coalescing_and_truncation(self):
        self.assertEqual(list(read_frames(BytesIO(FRAME * 2), 20)), [FRAME, FRAME])
        with self.assertRaises(EOFError):
            list(read_frames(BytesIO(FRAME[:-1]), 20))

    def test_stream_fragmentation(self):
        class Fragmented(BytesIO):
            def read(self, size):
                return super().read(min(size, 3))
        self.assertEqual(list(read_frames(Fragmented(FRAME), 20)), [FRAME])

    def test_ble_notification_requires_documented_wrapper(self):
        value = decode_ble_status_notification(BLE_STATUS_HEADER + FRAME)
        self.assertEqual(value, decode(FRAME, 20))
        for payload in (FRAME, BLE_STATUS_HEADER + FRAME[:-1],
                        b'\xff' * 4 + FRAME):
            with self.subTest(payload=payload.hex()), self.assertRaises(ValueError):
                decode_ble_status_notification(payload)

    def test_ble_frame_assembler_matches_shared_synthetic_chunk_fixtures(self):
        fixture = Path(__file__).parents[1] / 'protocol-fixtures' / 'ble-notifications.csv'
        assemblers = {}
        rows = fixture.read_text().splitlines()[1:]
        self.assertEqual(7, len(rows))
        for line in rows:
            session, _sequence, provenance, chunk_hex, expected_count, expected_units = line.split(',')
            self.assertIn(provenance, ('synthetic-apk-derived-2.0.8', 'synthetic-invalid'))
            assembler = assemblers.setdefault(session, BleStatusFrameAssembler())
            chunk = bytes.fromhex(chunk_hex)
            if expected_count == 'error':
                with self.subTest(session=session), self.assertRaises(ValueError):
                    assembler.accept(chunk)
                continue
            readings = assembler.accept(chunk)
            self.assertEqual(int(expected_count), len(readings), session)
            if expected_units:
                self.assertEqual(expected_units.split('|'), [value['native_unit'] for value in readings])

    def test_ble_frame_assembler_clears_invalid_partial_data_before_next_frame(self):
        assembler = BleStatusFrameAssembler()
        with self.assertRaisesRegex(ValueError, 'header'):
            assembler.accept(b'\xff')
        self.assertEqual([decode(FRAME, 20)], assembler.accept(BLE_STATUS_HEADER + FRAME))

    def test_ble_frame_assembler_reset_discards_previous_session_fragment(self):
        assembler = BleStatusFrameAssembler()
        self.assertEqual([], assembler.accept(BLE_STATUS_HEADER + FRAME[:11]))

        assembler.reset()

        self.assertEqual([decode(FRAME, 20)], assembler.accept(BLE_STATUS_HEADER + FRAME))

    def test_stale_and_disconnected_never_live(self):
        state = Snapshot()
        self.assertEqual(state.get()['state'], 'waiting')
        self.assertEqual(state.get()['sample_sequence'], 0)
        state.publish(decode(FRAME, 20), 100)
        self.assertEqual(state.get(101)['state'], 'live')
        self.assertEqual(state.get(101)['sample_sequence'], 1)
        state.publish(decode(FRAME, 20), 102)
        self.assertEqual(state.get(102)['sample_sequence'], 2)
        self.assertEqual(state.get(102)['valid_frame_count'], 2)
        self.assertEqual(state.get(102)['rejected_frame_count'], 0)
        self.assertEqual(state.get(108)['state'], 'stale')
        self.assertEqual(state.get(108)['sample_sequence'], 2)
        state.note_reconnect()
        state.reject('invalid-status-frame')
        self.assertEqual(state.get(109)['rejected_frame_count'], 1)
        self.assertEqual(state.get(109)['reconnect_count'], 1)
        self.assertEqual(state.get(109)['last_error_code'], 'invalid-status-frame')
        state.disconnect()
        self.assertEqual(state.get(110)['state'], 'disconnected')

class TransportTests(unittest.TestCase):
    def test_tcp_fragmentation_coalescing_and_reconnect(self):
        listener = socket.socket()
        listener.bind(('127.0.0.1', 0))
        listener.listen()
        listener.settimeout(3)
        port = listener.getsockname()[1]
        stop = threading.Event()
        published = threading.Event()
        accepted = []
        server_errors = []

        class CountingSnapshot(Snapshot):
            def __init__(self):
                super().__init__()
                self.count = 0

            def publish(self, value, now=None):
                super().publish(value, now)
                self.count += 1
                if self.count == 3:
                    published.set()
                    stop.set()

        state = CountingSnapshot()

        def fake_device():
            try:
                for index in range(2):
                    conn, _ = listener.accept()
                    accepted.append(index)
                    with conn:
                        if index == 0:
                            conn.sendall(FRAME[:7])
                            time.sleep(0.01)
                            conn.sendall(FRAME[7:])
                        else:
                            conn.sendall(FRAME * 2)
            except Exception as exc:
                server_errors.append(exc)
            finally:
                listener.close()

        server_thread = threading.Thread(target=fake_device, daemon=True)
        receiver_thread = threading.Thread(
            target=receive,
            args=('127.0.0.1', 20, state),
            kwargs={'stop_event': stop, 'retry_delay': 0, 'port': port},
            daemon=True,
        )
        server_thread.start()
        receiver_thread.start()
        self.assertTrue(published.wait(3), 'receiver did not process three frames')
        receiver_thread.join(3)
        server_thread.join(3)
        self.assertFalse(receiver_thread.is_alive())
        self.assertFalse(server_thread.is_alive())
        self.assertEqual(accepted, [0, 1])
        self.assertEqual(server_errors, [])
        self.assertEqual(state.count, 3)
        self.assertEqual(state.value, decode(FRAME, 20))
        self.assertEqual(state.get()['state'], 'disconnected')
        self.assertEqual(state.get()['reconnect_count'], 1)
        self.assertEqual(state.get()['valid_frame_count'], 3)


class BleTests(unittest.IsolatedAsyncioTestCase):
    async def test_ble_worker_retries_named_read_only_session_and_sanitizes_errors(self):
        state = Snapshot()
        stop = threading.Event()
        attempts = []
        output = StringIO()

        def run_once():
            attempts.append(1)
            if len(attempts) == 1:
                raise OSError('private BLE address AA:BB:CC:DD:EE:FF')
            stop.set()

        with redirect_stdout(output):
            receive_ble_worker('Akorn-test-device', state, stop, retry_delay=0, run_once=run_once)
        self.assertEqual(len(attempts), 2)
        self.assertEqual(state.get()['reconnect_count'], 1)
        self.assertNotIn('AA:BB:CC:DD:EE:FF', output.getvalue())
        self.assertIn('retrying', output.getvalue())

    async def test_ble_refuses_status_characteristic_outside_expected_service(self):
        state = Snapshot()
        calls = {}

        class FakeScanner:
            @staticmethod
            async def find_device_by_name(name, timeout):
                return object()

        class FakeClient:
            services = SimpleNamespace(get_service=lambda uuid: None)

            def __init__(self, device, disconnected_callback):
                calls['disconnected_callback'] = disconnected_callback

            async def __aenter__(self):
                return self

            async def __aexit__(self, *_):
                return False

            async def start_notify(self, characteristic, callback):
                calls['started'] = characteristic
                calls['disconnected_callback'](self)

        api = SimpleNamespace(BleakScanner=FakeScanner, BleakClient=FakeClient)
        with self.assertRaisesRegex(OSError, 'expected BLE status service'):
            await receive_ble('Akorn-test-device', state, bleak_api=api)
        self.assertNotIn('started', calls)
        self.assertEqual(state.get()['state'], 'disconnected')

    async def test_named_ble_subscription_is_status_read_only(self):
        state = Snapshot()
        calls = {}
        characteristic = SimpleNamespace(uuid=BLE_STATUS_UUID, properties=['notify'])
        service = SimpleNamespace(
            get_characteristic=lambda uuid: characteristic if uuid == BLE_STATUS_UUID else None,
        )
        services = SimpleNamespace(
            get_service=lambda uuid: service if uuid == BLE_STATUS_SERVICE_UUID else None,
        )

        class FakeScanner:
            @staticmethod
            async def find_device_by_name(name, timeout):
                calls['scan'] = (name, timeout)
                return object()

        class FakeClient:
            def __init__(self, device, disconnected_callback):
                calls['device'] = device
                calls['disconnected_callback'] = disconnected_callback
                self.services = services

            async def __aenter__(self):
                return self

            async def __aexit__(self, *_):
                return False

            async def start_notify(self, characteristic, callback):
                calls['characteristic'] = characteristic
                notification = BLE_STATUS_HEADER + FRAME
                callback(characteristic, notification[:15])
                callback(characteristic, notification[15:])
                calls['disconnected_callback'](self)

        api = SimpleNamespace(BleakScanner=FakeScanner, BleakClient=FakeClient)
        await receive_ble('Akorn-test-device', state, bleak_api=api,
                          scan_timeout=2.5)
        self.assertEqual(calls['scan'], ('Akorn-test-device', 2.5))
        self.assertIs(calls['characteristic'], characteristic)
        self.assertEqual(state.value, decode(FRAME, 20))
        self.assertEqual(state.get()['state'], 'disconnected')
        self.assertEqual(state.get()['reconnect_count'], 0)
        self.assertEqual(state.get()['valid_frame_count'], 1)
        # FakeClient deliberately exposes no write method: this path only subscribes.

    async def test_ble_rejects_non_notifying_status_characteristic(self):
        state = Snapshot()
        calls = {}
        characteristic = SimpleNamespace(uuid=BLE_STATUS_UUID, properties=['read'])
        service = SimpleNamespace(get_characteristic=lambda uuid: characteristic)
        services = SimpleNamespace(get_service=lambda uuid: service)

        class FakeScanner:
            @staticmethod
            async def find_device_by_name(name, timeout):
                return object()

        class FakeClient:
            def __init__(self, device, disconnected_callback):
                self.services = services

            async def __aenter__(self):
                return self

            async def __aexit__(self, *_):
                return False

            async def start_notify(self, characteristic, callback):
                calls['started'] = characteristic

        api = SimpleNamespace(BleakScanner=FakeScanner, BleakClient=FakeClient)
        with self.assertRaisesRegex(OSError, 'notifiable BLE status characteristic'):
            await receive_ble('Akorn-test-device', state, bleak_api=api)
        self.assertNotIn('started', calls)
        self.assertEqual(state.get()['state'], 'disconnected')

    async def test_ble_silent_status_stream_fails_closed_for_worker_reconnect(self):
        state = Snapshot()
        characteristic = SimpleNamespace(uuid=BLE_STATUS_UUID, properties=['notify'])
        service = SimpleNamespace(get_characteristic=lambda uuid: characteristic)
        services = SimpleNamespace(get_service=lambda uuid: service)

        class FakeScanner:
            @staticmethod
            async def find_device_by_name(name, timeout):
                return object()

        class FakeClient:
            def __init__(self, device, disconnected_callback):
                self.services = services

            async def __aenter__(self):
                return self

            async def __aexit__(self, *_):
                return False

            async def start_notify(self, characteristic, callback):
                return None

        api = SimpleNamespace(BleakScanner=FakeScanner, BleakClient=FakeClient)
        with self.assertRaisesRegex(OSError, 'notifications became stale'):
            await receive_ble('Akorn-test-device', state, bleak_api=api, status_timeout=0.001)
        self.assertEqual(state.get()['state'], 'disconnected')

    async def test_ble_missing_device_disconnects_without_connecting(self):
        state = Snapshot()

        class FakeScanner:
            @staticmethod
            async def find_device_by_name(name, timeout):
                return None

        api = SimpleNamespace(BleakScanner=FakeScanner)
        with self.assertRaisesRegex(OSError, 'BLE device not found'):
            await receive_ble('Akorn-missing', state, bleak_api=api)
        self.assertEqual(state.get()['state'], 'disconnected')


if __name__ == '__main__':
    unittest.main()
