"""Experimental read-only local monitor. No grill command path."""
import argparse
import asyncio
from datetime import datetime, timezone
import ipaddress
import json
import math
import os
import re
import socket
import struct
import threading
import time
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

from ha_mqtt import HomeAssistantMqttAdapter
from ha_bridge import HomeAssistantMqttBridge, local_broker_host, paho_publisher, stable_client_id

FRAME = bytes.fromhex('006900e110000045006003e81000100010321100')
BLE_STATUS_SERVICE_UUID = '0000aaaa-0000-1000-8000-00805f9b34fb'
BLE_STATUS_UUID = '0000bbb1-0000-1000-8000-00805f9b34fb'
BLE_STATUS_HEADER = bytes.fromhex('00191400')
BLE_PROFILE_NAME_RE = re.compile(r'Akorn-[A-Za-z0-9._-]{1,64}')
BLE_PROFILE_SCAN_SECONDS = 5


def demo_reading(*, pit_c=None, pit_target_c=None, probe1_c=None,
                 probe1_target_c=None, probe2_c=None, probe2_target_c=None,
                 disconnected_probes=(), alarm=None):
    """Return a configurable synthetic reading without touching a controller."""
    reading = decode(FRAME, 20)
    for name, current, target in (
        ('pit', pit_c, pit_target_c),
        ('probe1', probe1_c, probe1_target_c),
        ('probe2', probe2_c, probe2_target_c),
    ):
        probe = dict(reading[name])
        for field, value in (('current', current), ('target', target)):
            if value is None:
                continue
            if not math.isfinite(value) or not -17.8 <= value <= 398.9:
                raise ValueError(f'{name} {field} must be between -17.8 and 398.9 °C')
            fahrenheit = round(value * 9 / 5 + 32)
            probe[f'{field}_f'] = fahrenheit
            probe[f'{field}_c'] = round((fahrenheit - 32) * 5 / 9, 1)
        reading[name] = probe
    for number in disconnected_probes:
        if number not in (1, 2):
            raise ValueError('only probes 1 and 2 can be disconnected')
        reading[f'probe{number}'] = dict(
            current_f=None, current_c=None, target_f=None, target_c=None,
        )
    if alarm is not None:
        reading['alarm'] = bool(alarm)
    return reading


class AmbiguousStatusProfileError(ValueError):
    """Candidate bytes cannot be converted safely without verified unit semantics."""


def decode(frame, size):
    if size == 16:
        raise AmbiguousStatusProfileError(
            'legacy 16-byte community profile has unresolved native unit and status semantics'
        )
    if size != 20 or len(frame) != size:
        raise ValueError('unexpected frame size')

    # The 20-byte Auto-Akorn layout is derived from the supplied 2.0.8 APK
    # parser: packed decimal status at bytes 14..15, fan setting at 16..17.
    native_unit = 'fahrenheit'
    controller_state = None
    controller_error_code = None
    timer_raw = None
    controller_timer_minutes = None
    fan_raw = None
    fan_mode = None
    fan_percent = None
    if size == 20:
        status_digits = frame[14:16].hex()
        try:
            status = int(status_digits, 10)
        except ValueError as exc:
            raise ValueError('unknown packed controller status') from exc
        unit_flag = (status // 100) % 10
        if unit_flag == 1:
            native_unit = 'celsius'
        elif unit_flag != 0:
            raise ValueError('unknown native temperature unit')
        state_flag = status // 1000
        controller_state = {0: 'off', 1: 'on'}.get(state_flag)
        # The legacy APK renders these packed status digits as labels. Keep the
        # normalized field as the reported code; clients add manual context.
        controller_error_code = {1: 'ErH', 2: 'ErP', 3: 'ErF'}.get((status // 10) % 10)
        timer_value = struct.unpack_from('>H', frame, 4)[0]
        timer_raw = f'{timer_value:04x}'
        if timer_value != 0x1000:
            controller_timer_minutes = timer_value
        fan_value = struct.unpack_from('>H', frame, 16)[0]
        fan_raw = fan_value
        if f'{fan_value:x}'.startswith('1'):
            fan_mode = 'auto'
        elif fan_value == 0:
            fan_mode = 'off'
        elif 1 <= fan_value <= 149:
            fan_mode = 'manual'
            fan_percent = fan_value
    elif frame[4] not in (0, 16) or frame[5] != 0:
        raise ValueError('unexpected legacy status header')

    def temperature(offset, sentinel):
        value = struct.unpack_from('>H', frame, offset)[0]
        if value == sentinel:
            return None, None
        maximum = 400 if native_unit == 'celsius' else 750
        if not 0 <= value <= maximum:
            raise ValueError('unexpected temperature')
        if native_unit == 'celsius':
            celsius = float(value)
            fahrenheit = round(value * 9 / 5 + 32)
            return fahrenheit, round(celsius, 1)
        return value, round((value - 32) * 5 / 9, 1)

    def probe(offset):
        current_f, current_c = temperature(offset, 1000)
        target_f, target_c = temperature(offset + 2, 4096)
        return dict(current_f=current_f, current_c=current_c,
                    target_f=target_f, target_c=target_c)

    return dict(pit=probe(0), probe1=probe(6), probe2=probe(10),
                alarm=None, fan_mode=fan_mode, fan_percent=fan_percent,
                native_unit=native_unit, controller_state=controller_state,
                controller_error_code=controller_error_code,
                timer_raw=timer_raw, controller_timer_minutes=controller_timer_minutes,
                fan_raw=fan_raw,
                raw_hex=frame.hex(), frame_size=size)


def decode_ble_status_notification(payload):
    """Decode the documented 20-byte Auto-Akorn status notification only."""
    if len(payload) != 24 or payload[:4] != BLE_STATUS_HEADER:
        raise ValueError('unexpected BLE status notification')
    return decode(payload[4:], 20)


class BleStatusFrameAssembler:
    """Reassemble fixed BLE envelopes without scanning or guessing boundaries."""

    def __init__(self):
        self._pending = bytearray()

    def accept(self, chunk):
        if not chunk:
            return []
        incoming = bytes(self._pending) + bytes(chunk)
        self._pending.clear()
        readings = []
        offset = 0
        try:
            while offset < len(incoming):
                available = len(incoming) - offset
                prefix_length = min(available, len(BLE_STATUS_HEADER))
                if incoming[offset:offset + prefix_length] != BLE_STATUS_HEADER[:prefix_length]:
                    raise ValueError('unexpected BLE status header')
                if available < 24:
                    self._pending.extend(incoming[offset:])
                    break
                readings.append(decode_ble_status_notification(incoming[offset:offset + 24]))
                offset += 24
        except ValueError:
            # Fail closed and discard partial bytes; never search for a guessed
            # header inside an invalid chunk.
            self._pending.clear()
            raise
        return readings

    def reset(self):
        self._pending.clear()


def read_frames(stream, size):
    if size == 16:
        raise AmbiguousStatusProfileError(
            'legacy 16-byte community profile has unresolved native unit and status semantics'
        )
    if size != 20:
        raise ValueError('unsupported frame size')
    while True:
        frame = b''
        while len(frame) < size:
            chunk = stream.read(size - len(frame))
            if not chunk:
                if frame:
                    raise EOFError('truncated status frame')
                return
            frame += chunk
        yield frame


class Snapshot:
    def __init__(self):
        self.lock = threading.Lock()
        self.value = None
        self.timestamp = None
        self.last_seen_at = None
        self.sample_sequence = 0
        self.valid_frame_count = 0
        self.rejected_frame_count = 0
        self.reconnect_count = 0
        self.last_error_code = None
        self.last_rejected_frame_code = None
        self.state = 'waiting'

    def publish(self, value, now=None, wall_now=None, count_valid=True):
        wall_time = datetime.now(timezone.utc) if wall_now is None else wall_now
        if wall_time.tzinfo is None or wall_time.utcoffset() is None:
            raise ValueError('wall_now must include a timezone')
        last_seen_at = wall_time.astimezone(timezone.utc).isoformat(timespec='seconds').replace('+00:00', 'Z')
        with self.lock:
            self.value = value
            self.timestamp = time.monotonic() if now is None else now
            self.last_seen_at = last_seen_at
            self.sample_sequence += 1
            self.valid_frame_count += bool(count_valid)
            self.last_error_code = None
            self.state = 'live'

    def reject(self, error_code='invalid-status-frame'):
        if error_code not in ('ambiguous-status-profile', 'invalid-status-frame', 'truncated-status-frame', 'tcp-unavailable', 'tcp-stream-closed', 'ble-unavailable', 'ble-status-stale'):
            error_code = 'unknown-transport-error'
        with self.lock:
            is_rejected_frame = error_code in ('ambiguous-status-profile', 'invalid-status-frame', 'truncated-status-frame')
            self.rejected_frame_count += is_rejected_frame
            if is_rejected_frame:
                self.last_rejected_frame_code = error_code
            self.last_error_code = error_code
            self.value = None
            self.state = 'unavailable'

    def note_reconnect(self):
        with self.lock:
            self.reconnect_count += 1

    def disconnect(self):
        with self.lock:
            self.state = 'disconnected'

    def reset_for_profile(self):
        """Drop every reading and counter before a different grill is selected."""
        with self.lock:
            self.value = None
            self.timestamp = None
            self.last_seen_at = None
            self.sample_sequence = 0
            self.valid_frame_count = 0
            self.rejected_frame_count = 0
            self.reconnect_count = 0
            self.last_error_code = None
            self.last_rejected_frame_code = None
            self.state = 'waiting'

    def get(self, now=None):
        with self.lock:
            age = None if self.timestamp is None else max(0, (time.monotonic() if now is None else now) - self.timestamp)
            state = 'stale' if self.state == 'live' and age > 5 else self.state
            return dict(
                state=state,
                age_seconds=age,
                last_seen_at=self.last_seen_at,
                sample_sequence=self.sample_sequence,
                valid_frame_count=self.valid_frame_count,
                rejected_frame_count=self.rejected_frame_count,
                reconnect_count=self.reconnect_count,
                last_error_code=self.last_error_code,
                last_rejected_frame_code=self.last_rejected_frame_code,
                reading=self.value if state == 'live' else None,
            )


def receive(ip, size, state, stop_event=None, retry_delay=5, port=3333):
    if size == 16:
        state.reject('ambiguous-status-profile')
        print('Telemetry unavailable: legacy status profile has unresolved units.', flush=True)
        return
    if size != 20:
        state.reject('invalid-status-frame')
        print('Telemetry unavailable: unsupported status frame size.', flush=True)
        return
    attempts = 0
    while stop_event is None or not stop_event.is_set():
        if attempts:
            state.note_reconnect()
        attempts += 1
        try:
            with socket.create_connection((ip, port), timeout=5) as sock:
                sock.settimeout(0.5 if stop_event is not None else None)
                for frame in read_socket_frames(sock, size, stop_event):
                    state.publish(decode(frame, size))
        except EOFError as exc:
            state.reject('truncated-status-frame' if 'truncated' in str(exc).lower() else 'tcp-stream-closed')
            print('Telemetry unavailable: TCP status stream closed.', flush=True)
        except AmbiguousStatusProfileError:
            state.reject('ambiguous-status-profile')
            print('Telemetry unavailable: legacy status profile has unresolved units.', flush=True)
        except ValueError:
            state.reject('invalid-status-frame')
            print('Telemetry unavailable: invalid status frame.', flush=True)
        except OSError:
            state.reject('tcp-unavailable')
            print('Telemetry unavailable: TCP connection failed.', flush=True)
        finally:
            state.disconnect()
        if stop_event is None:
            time.sleep(retry_delay)
        elif stop_event.wait(retry_delay):
            return


def read_socket_frames(sock, size, stop_event=None):
    """Read complete frames from a socket while allowing an explicit stop."""
    if size != 20:
        raise ValueError('unsupported frame size')
    while stop_event is None or not stop_event.is_set():
        frame = bytearray()
        while len(frame) < size:
            if stop_event is not None and stop_event.is_set():
                return
            try:
                chunk = sock.recv(size - len(frame))
            except socket.timeout:
                continue
            if not chunk:
                if frame:
                    raise EOFError('truncated status frame')
                return
            frame.extend(chunk)
        yield bytes(frame)


async def receive_ble(device_name, state, bleak_api=None, scan_timeout=10, status_timeout=5, stop_event=None):
    """Subscribe to one explicitly named Auto-Akorn status characteristic."""
    if bleak_api is None:
        try:
            import bleak as bleak_api
        except ImportError as exc:
            raise RuntimeError("BLE monitoring requires the optional 'bleak' package") from exc

    try:
        device = await bleak_api.BleakScanner.find_device_by_name(
            device_name, timeout=scan_timeout,
        )
        if device is None:
            raise OSError('BLE device not found')

        disconnected = asyncio.Event()
        async with bleak_api.BleakClient(
            device, disconnected_callback=lambda _: disconnected.set(),
        ) as client:
            service = client.services.get_service(BLE_STATUS_SERVICE_UUID)
            if service is None:
                raise OSError('expected BLE status service not found')
            characteristic = service.get_characteristic(BLE_STATUS_UUID)
            if characteristic is None:
                raise OSError('expected notifiable BLE status characteristic not found')
            properties = set(getattr(characteristic, 'properties', ()) or ())
            if not properties.intersection({'notify', 'indicate'}):
                raise OSError('expected notifiable BLE status characteristic not found')

            assembler = BleStatusFrameAssembler()

            def on_notification(_sender, data):
                try:
                    values = assembler.accept(bytes(data))
                except ValueError as exc:
                    print('Ignoring invalid BLE status:', exc, flush=True)
                    state.reject('invalid-status-frame')
                    return
                for value in values:
                    state.publish(value)
                if values:
                    received.set()

            received = asyncio.Event()
            await client.start_notify(characteristic, on_notification)
            last_received = asyncio.get_running_loop().time()
            while not disconnected.is_set():
                if stop_event is not None and stop_event.is_set():
                    return
                try:
                    await asyncio.wait_for(received.wait(), timeout=min(0.25, status_timeout))
                except asyncio.TimeoutError as exc:
                    if stop_event is not None and stop_event.is_set():
                        return
                    if asyncio.get_running_loop().time() - last_received >= status_timeout:
                        state.reject('ble-status-stale')
                        raise OSError('BLE status notifications became stale') from exc
                    continue
                last_received = asyncio.get_running_loop().time()
                received.clear()
    finally:
        state.disconnect()


def receive_ble_worker(device_name, state, stop_event=None, retry_delay=5, run_once=None):
    """Reconnect to the explicitly named BLE status service; never pair or write."""
    once = run_once or (lambda: asyncio.run(receive_ble(device_name, state, scan_timeout=5, stop_event=stop_event)))
    attempts = 0
    while stop_event is None or not stop_event.is_set():
        if attempts:
            state.note_reconnect()
        attempts += 1
        try:
            once()
            print('BLE status connection ended; retrying the read-only connection.', flush=True)
        except Exception as exc:
            # Avoid printing BLE library errors that can contain local device IDs.
            print('BLE telemetry unavailable; retrying after checking device visibility and Bluetooth permissions.', flush=True)
            state.reject('ble-status-stale' if str(exc) == 'BLE status notifications became stale' else 'ble-unavailable')
        if stop_event is None:
            time.sleep(retry_delay)
        elif stop_event.wait(retry_delay):
            break


def validate_profile_target(transport, endpoint):
    """Validate an explicit, user-selected read-only grill target."""
    if not isinstance(transport, str) or not isinstance(endpoint, str):
        raise ValueError('transport and endpoint are required')
    endpoint = endpoint.strip()
    if transport == 'tcp':
        try:
            address = ipaddress.IPv4Address(endpoint)
        except ipaddress.AddressValueError as exc:
            raise ValueError('Wi-Fi profiles require an IPv4 address') from exc
        if not any(address in ipaddress.ip_network(network) for network in
                   ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16')):
            raise ValueError('use an explicit private LAN address')
        return transport, str(address)
    if transport == 'ble' and BLE_PROFILE_NAME_RE.fullmatch(endpoint):
        return transport, endpoint
    raise ValueError('choose a private Wi-Fi IP or exact Akorn-* Bluetooth name')


async def discover_ble_profile_names(bleak_api=None):
    """Find nearby AKORN advertisements without retaining or returning addresses."""
    if bleak_api is None:
        try:
            import bleak as bleak_api
        except ImportError as exc:
            raise RuntimeError('BLE discovery requires the optional bleak package') from exc
    try:
        advertisements = await bleak_api.BleakScanner.discover(
            timeout=BLE_PROFILE_SCAN_SECONDS,
            return_adv=True,
        )
    except Exception as exc:
        raise OSError('Bluetooth scan failed; check the adapter, permissions, and nearby app connections') from exc
    names = set()
    for device, advertisement in advertisements.values():
        name = getattr(advertisement, 'local_name', None) or getattr(device, 'name', None)
        if isinstance(name, str) and BLE_PROFILE_NAME_RE.fullmatch(name):
            names.add(name)
    return sorted(names)[:12]


class ReadOnlyTransportManager:
    """Own exactly one explicit read-only controller connection at a time."""

    def __init__(self, state, transport, endpoint, worker_factory=None):
        self.state = state
        self.lock = threading.RLock()
        self.generation = 0
        self.stop_event = threading.Event()
        self.thread = None
        self.worker_factory = worker_factory
        self.transport, self.endpoint = validate_profile_target(transport, endpoint)
        self._start_worker()

    def _start_worker(self):
        if self.worker_factory is not None:
            target, args = self.worker_factory(self.transport, self.endpoint, self.state, self.stop_event), ()
        else:
            target, args = ((receive, (self.endpoint, 20, self.state, self.stop_event))
                            if self.transport == 'tcp'
                            else (receive_ble_worker, (self.endpoint, self.state, self.stop_event)))
        self.thread = threading.Thread(target=target, args=args, daemon=True)
        self.thread.start()

    def current(self):
        with self.lock:
            return self.transport, self.generation

    def current_snapshot(self):
        """Read target identity and telemetry as one profile-switch snapshot."""
        with self.lock:
            return self.transport, self.generation, self.state.get()

    def switch(self, transport, endpoint):
        target = validate_profile_target(transport, endpoint)
        with self.lock:
            same_target = target == (self.transport, self.endpoint)
            if same_target and self.thread.is_alive() and not self.stop_event.is_set():
                return self.transport, self.generation
            self.stop_event.set()
            self.thread.join(timeout=12)
            if self.thread.is_alive():
                raise TimeoutError('previous read-only connection did not stop')
            self.state.reset_for_profile()
            self.transport, self.endpoint = target
            self.generation += 1
            self.stop_event = threading.Event()
            self._start_worker()
            return self.transport, self.generation

    def close(self):
        with self.lock:
            self.stop_event.set()
            if self.thread is not None:
                self.thread.join(timeout=12)


PWA_ROOT = Path(__file__).resolve().parent / 'pwa'
PWA_ASSETS = {
    '/': ('index.html', 'text/html; charset=utf-8'),
    '/app.js': ('app.js', 'text/javascript; charset=utf-8'),
    '/grill-profiles.js': ('grill-profiles.js', 'text/javascript; charset=utf-8'),
    '/temperature-display.js': ('temperature-display.js', 'text/javascript; charset=utf-8'),
    '/controller-message-help.js': ('controller-message-help.js', 'text/javascript; charset=utf-8'),
    '/session-history.js': ('session-history.js', 'text/javascript; charset=utf-8'),
    '/probe-target-alerts.js': ('probe-target-alerts.js', 'text/javascript; charset=utf-8'),
    '/chamber-drift-alerts.js': ('chamber-drift-alerts.js', 'text/javascript; charset=utf-8'),
    '/open-lid-mode.js': ('open-lid-mode.js', 'text/javascript; charset=utf-8'),
    '/styles.css': ('styles.css', 'text/css; charset=utf-8'),
    '/manifest.webmanifest': ('manifest.webmanifest', 'application/manifest+json'),
    '/service-worker.js': ('service-worker.js', 'text/javascript; charset=utf-8'),
    '/icon.svg': ('icon.svg', 'image/svg+xml'),
    '/icon-192.png': ('icon-192.png', 'image/png'),
    '/icon-512.png': ('icon-512.png', 'image/png'),
}


def api_status(state, demo, source=None, connection_generation=0,
               profile_switching_available=False, snapshot=None):
    """Return the stable, unit-explicit status contract; never expose raw frames."""
    if snapshot is None:
        snapshot = state.get()
    reading = snapshot.get('reading')
    if reading is not None:
        reading = {key: reading.get(key) for key in
                   ('pit', 'probe1', 'probe2', 'alarm', 'fan_mode', 'fan_percent',
                    'native_unit', 'controller_state', 'controller_error_code', 'timer_raw',
                    'controller_timer_minutes', 'fan_raw')}
    return {
        'schema_version': 2,
        'model': 'akorn-auto',
        'source': source or ('demo' if demo else 'tcp'),
        'demo': bool(demo),
        'connection_generation': connection_generation,
        'profile_switching_available': profile_switching_available,
        'protocol_profile': 'apk-2.0.8-20-byte-status',
        'protocol_validation': 'static-only',
        'apk_status_word_offset': 14,
        'apk_fan_setting_offset': 16,
        'community_candidate_status_word_offset': 14,
        **snapshot,
        'reading': reading,
    }


def server(state, demo, port, source=None, transport_manager=None, ble_discover=None):
    profile_action_lock = threading.Lock()

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            path = urlsplit(self.path).path
            if path == '/api/status':
                if transport_manager:
                    active_source, generation, snapshot = transport_manager.current_snapshot()
                else:
                    active_source, generation, snapshot = source, 0, state.get()
                body = json.dumps(api_status(
                    state, demo, active_source, generation,
                    profile_switching_available=transport_manager is not None,
                    snapshot=snapshot,
                )).encode()
                kind = 'application/json'
                cache = 'no-store'
            elif path in PWA_ASSETS:
                file_name, kind = PWA_ASSETS[path]
                try:
                    body = (PWA_ROOT / file_name).read_bytes()
                except OSError:
                    self.send_error(404)
                    return
                cache = 'no-cache'
            else:
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header('Content-Type', kind)
            self.send_header('Cache-Control', cache)
            self.send_header('X-Content-Type-Options', 'nosniff')
            self.send_header('Content-Security-Policy', "default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; connect-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'")
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_POST(self):
            path = urlsplit(self.path).path
            if path not in ('/api/profile', '/api/ble/scan') or transport_manager is None:
                self.send_error(405, 'Read-only monitor')
                return
            expected_host = f'127.0.0.1:{self.server.server_port}'
            origin = urlsplit(self.headers.get('Origin', ''))
            fetch_site = self.headers.get('Sec-Fetch-Site')
            if (self.headers.get('Host') != expected_host or origin.scheme != 'http' or
                    origin.netloc != expected_host or fetch_site not in (None, 'same-origin')):
                self.send_error(403, 'Same-origin local profile selection required')
                return
            if self.headers.get_content_type() != 'application/json':
                self.send_error(415, 'JSON required')
                return
            try:
                length = int(self.headers.get('Content-Length', '0'))
                if not 0 < length <= 1024:
                    raise ValueError('invalid request size')
                payload = json.loads(self.rfile.read(length))
                if path == '/api/ble/scan':
                    if payload != {}:
                        raise ValueError('empty JSON object required')
                    if not profile_action_lock.acquire(blocking=False):
                        self.send_error(409, 'Another local profile action is in progress')
                        return
                    try:
                        active_source, _, _ = transport_manager.current_snapshot()
                        if active_source != 'tcp':
                            self.send_error(409, 'Switch to Wi-Fi monitoring before scanning for Bluetooth grills')
                            return
                        devices = asyncio.run(
                            ble_discover() if ble_discover is not None else discover_ble_profile_names(),
                        )
                    except RuntimeError:
                        self.send_error(501, 'Install optional Bleak to scan for Bluetooth grills')
                        return
                    except OSError:
                        self.send_error(503, 'Bluetooth scan failed; check the adapter and permissions')
                        return
                    finally:
                        profile_action_lock.release()
                    body = json.dumps({
                        'devices': devices,
                        'scan_seconds': BLE_PROFILE_SCAN_SECONDS,
                        'connected': False,
                    }).encode()
                    self.send_response(200)
                    self.send_header('Content-Type', 'application/json')
                    self.send_header('Cache-Control', 'no-store')
                    self.send_header('X-Content-Type-Options', 'nosniff')
                    self.send_header('Content-Length', str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)
                    return
                if not isinstance(payload, dict) or set(payload) != {'transport', 'endpoint'}:
                    raise ValueError('transport and endpoint are required')
                if not profile_action_lock.acquire(blocking=False):
                    self.send_error(409, 'Another local profile action is in progress')
                    return
                try:
                    transport, endpoint = validate_profile_target(payload['transport'], payload['endpoint'])
                    active_source, generation = transport_manager.switch(transport, endpoint)
                finally:
                    profile_action_lock.release()
            except (ValueError, json.JSONDecodeError, TimeoutError) as exc:
                self.send_error(400, str(exc))
                return
            body = json.dumps({'transport': active_source, 'connection_generation': generation}).encode()
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Cache-Control', 'no-store')
            self.send_header('X-Content-Type-Options', 'nosniff')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    return ThreadingHTTPServer(('127.0.0.1', port), Handler)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument('--demo', action='store_true')
    modes.add_argument('--ip', type=ipaddress.IPv4Address)
    modes.add_argument('--ble-name', help='exact advertised Auto-Akorn name (Akorn-...)')
    parser.add_argument('--port', type=int, default=8080)
    parser.add_argument('--demo-pit-c', type=float, help='simulated pit reading in Celsius')
    parser.add_argument('--demo-pit-target-c', type=float, help='simulated pit target in Celsius')
    parser.add_argument('--demo-probe1-c', type=float, help='simulated probe 1 reading in Celsius')
    parser.add_argument('--demo-probe1-target-c', type=float, help='simulated probe 1 target in Celsius')
    parser.add_argument('--demo-probe2-c', type=float, help='simulated probe 2 reading in Celsius')
    parser.add_argument('--demo-probe2-target-c', type=float, help='simulated probe 2 target in Celsius')
    parser.add_argument('--demo-disconnect-probe', type=int, choices=(1, 2), action='append', default=[],
                        help='mark a simulated meat probe disconnected; repeat for both probes')
    parser.add_argument('--demo-alarm', action='store_true', help='show an active simulated alarm')
    parser.add_argument('--demo-connection-failure', action='store_true',
                        help='start the gateway with simulated telemetry disconnected')
    parser.add_argument('--demo-disconnect-after', type=float,
                        help='simulate telemetry loss after this many seconds')
    parser.add_argument('--mqtt-host', help='optional local Home Assistant MQTT broker host')
    parser.add_argument('--mqtt-port', type=int, default=1883,
                        help='MQTT broker port (default: 1883; use 8883 with --mqtt-tls)')
    parser.add_argument('--mqtt-device-id', default='akorn',
                        help='stable non-secret MQTT device ID (default: akorn)')
    parser.add_argument('--mqtt-gateway-id', default='open-akorn',
                        help='stable non-secret MQTT gateway ID (default: open-akorn)')
    parser.add_argument('--mqtt-tls', action='store_true',
                        help='verify broker TLS using the system CA store')
    args = parser.parse_args()
    demo_values = (args.demo_pit_c, args.demo_pit_target_c, args.demo_probe1_c,
                   args.demo_probe1_target_c, args.demo_probe2_c,
                   args.demo_probe2_target_c)
    if not args.demo and (any(value is not None for value in demo_values) or
                          args.demo_disconnect_probe or args.demo_alarm or
                          args.demo_connection_failure or args.demo_disconnect_after is not None):
        parser.error('all --demo-* options require --demo')
    if (args.demo_disconnect_after is not None and
            (not math.isfinite(args.demo_disconnect_after) or args.demo_disconnect_after < 0)):
        parser.error('--demo-disconnect-after must be a finite number zero or greater')
    if args.ip and not any(args.ip in ipaddress.ip_network(n) for n in ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16')):
        parser.error('use an explicit private LAN address for your own grill')
    if args.ble_name and not args.ble_name.startswith('Akorn-'):
        parser.error('BLE status monitoring requires an exact Akorn-* name')
    mqtt_username = os.environ.get('OPEN_AKORN_MQTT_USERNAME')
    mqtt_password = os.environ.get('OPEN_AKORN_MQTT_PASSWORD')
    if args.mqtt_host and not 1 <= args.mqtt_port <= 65535:
        parser.error('--mqtt-port must be between 1 and 65535')
    mqtt_host = None
    if args.mqtt_host:
        try:
            mqtt_host = local_broker_host(args.mqtt_host)
        except ValueError as exc:
            parser.error(str(exc))
    if not args.mqtt_host and args.mqtt_tls:
        parser.error('--mqtt-tls requires --mqtt-host')
    if args.mqtt_host and bool(mqtt_username) != bool(mqtt_password):
        parser.error('set both OPEN_AKORN_MQTT_USERNAME and OPEN_AKORN_MQTT_PASSWORD, or neither')
    configured_demo = None
    if args.demo:
        try:
            configured_demo = demo_reading(
                pit_c=args.demo_pit_c,
                pit_target_c=args.demo_pit_target_c,
                probe1_c=args.demo_probe1_c,
                probe1_target_c=args.demo_probe1_target_c,
                probe2_c=args.demo_probe2_c,
                probe2_target_c=args.demo_probe2_target_c,
                disconnected_probes=args.demo_disconnect_probe,
                alarm=args.demo_alarm,
            )
        except ValueError as exc:
            parser.error(f'invalid demo configuration: {exc}')
    state = Snapshot()
    source = 'demo' if args.demo else 'ble' if args.ble_name else 'tcp'
    httpd = None
    mqtt_bridge = None
    if args.mqtt_host:
        try:
            adapter = HomeAssistantMqttAdapter(
                device_id=args.mqtt_device_id,
                gateway_id=args.mqtt_gateway_id,
            )
        except ValueError as exc:
            parser.error(str(exc))
        try:
            import paho.mqtt.client as mqtt
        except ImportError:
            parser.error("MQTT publishing requires the optional dependency: python -m pip install -r requirements-ha.txt")
        client = mqtt.Client(
            callback_api_version=mqtt.CallbackAPIVersion.VERSION2,
            client_id=stable_client_id(args.mqtt_gateway_id, args.mqtt_device_id),
            protocol=mqtt.MQTTv311,
        )
        if mqtt_username:
            client.username_pw_set(mqtt_username, mqtt_password)
        if args.mqtt_tls:
            client.tls_set()
        mqtt_bridge = HomeAssistantMqttBridge(
            client=client,
            adapter=adapter,
            snapshot=state.get,
            demo=args.demo,
            publisher=paho_publisher(client),
        )
        try:
            mqtt_bridge.start(mqtt_host, args.mqtt_port)
        except (OSError, ValueError) as exc:
            parser.error(f'could not start the MQTT client: {exc}')
    def simulate():
        if args.demo_connection_failure:
            state.disconnect()
            return
        started = time.monotonic()
        while True:
            if (args.demo_disconnect_after is not None and
                    time.monotonic() - started >= args.demo_disconnect_after):
                state.disconnect()
                return
            state.publish(configured_demo, count_valid=False)
            time.sleep(1)
    worker_stop = threading.Event()
    transport_manager = None
    thread = None
    if args.demo:
        thread = threading.Thread(target=simulate, daemon=True)
        thread.start()
    elif args.mqtt_host:
        target, worker_args = ((receive_ble_worker, (args.ble_name, state, worker_stop))
                               if args.ble_name else (receive, (str(args.ip), 20, state, worker_stop)))
        thread = threading.Thread(target=target, args=worker_args, daemon=True)
        thread.start()
    else:
        transport, endpoint = ('ble', args.ble_name) if args.ble_name else ('tcp', str(args.ip))
        transport_manager = ReadOnlyTransportManager(state, transport, endpoint)
    httpd = server(state, args.demo, args.port, source=source, transport_manager=transport_manager)
    print(f'Open http://127.0.0.1:{httpd.server_port}', flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        worker_stop.set()
        if transport_manager is not None:
            transport_manager.close()
        httpd.server_close()
        if mqtt_bridge is not None:
            mqtt_bridge.stop()


if __name__ == '__main__':
    main()
