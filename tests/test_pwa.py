"""PWA shell routes and cache policy are tested without an external service."""
import json
import re
import threading
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from monitor import FRAME, Snapshot, decode, server


class PwaTests(unittest.TestCase):
    def setUp(self):
        self.snapshot = Snapshot()
        self.httpd = server(self.snapshot, False, 0, source='tcp')
        self.worker = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self.worker.start()
        self.base = f'http://127.0.0.1:{self.httpd.server_port}'

    def tearDown(self):
        self.httpd.shutdown()
        self.httpd.server_close()
        self.worker.join(3)

    def test_manifest_has_install_icons_and_local_shell(self):
        with urlopen(self.base + '/manifest.webmanifest', timeout=3) as response:
            manifest = json.load(response)
            self.assertEqual(response.headers['Content-Type'], 'application/manifest+json')
            self.assertEqual(response.headers['Cache-Control'], 'no-cache')
        self.assertEqual(manifest['display'], 'standalone')
        self.assertEqual(manifest['start_url'], '/')
        sizes = {icon['sizes'] for icon in manifest['icons']}
        self.assertTrue({'192x192', '512x512'} <= sizes)

    def test_dashboard_hides_live_state_when_freshness_contract_is_missing_or_stale(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        app = (root / 'pwa' / 'app.js').read_text()
        history = (root / 'pwa' / 'session-history.js').read_text()
        self.assertLess(html.index('src="/session-history.js"'), html.index('src="/app.js"'))
        self.assertIn('window.OpenAkornSessionHistory.isFreshRealReading(payload)', app)
        self.assertIn("state === 'live' && !live", app)
        self.assertIn('Reading is stale or unverified', app)
        self.assertIn('No fresh reading is shown.', app)
        self.assertIn('payload.age_seconds >= 0', history)
        self.assertIn('payload.age_seconds <= MAX_FRESH_READING_AGE_SECONDS', history)

    def test_open_lid_exercise_is_simulator_only_and_never_changes_live_readings(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        app = (root / 'pwa' / 'app.js').read_text()
        worker = (root / 'pwa' / 'service-worker.js').read_text()
        self.assertIn('id="openLidSimulation"', html)
        self.assertIn('simulation only', html)
        self.assertIn('never controls a grill or changes the readings above', html)
        self.assertLess(html.index('src="/open-lid-mode.js"'), html.index('src="/app.js"'))
        self.assertIn("const isDemo = payload?.demo === true || payload?.source === 'demo'", app)
        self.assertIn('openLidSimulationSection.hidden = !isDemo', app)
        self.assertIn("'open-akorn-shell-v24'", worker)
        self.assertIn("'/open-lid-mode.js'", worker)

    def test_display_unit_preference_is_local_while_graph_history_and_ha_remain_celsius(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        worker = (root / 'pwa' / 'service-worker.js').read_text()
        self.assertIn('id="displayUnitPreference"', html)
        self.assertIn('Saved in this browser on this device', html)
        self.assertIn('Graphs, session history and Home Assistant use Celsius', html)
        self.assertIn("localStorage?.getItem(`open-akorn-display-unit-v1:${location.origin}`)", script)
        self.assertIn('window.OpenAkornTemperatureDisplay.format', script)
        self.assertIn('maxlength="70"', html)
        self.assertIn("'open-akorn-shell-v24'", worker)
        self.assertIn('src="/temperature-display.js"', html)
        self.assertIn("localStorage?.getItem('open-akorn-chamber-alerts-v1')", script)
        self.assertIn("const summary = ['pit', 'probe1', 'probe2']", script)
        self.assertIn('Unclassified raw setting 0x', script)
        self.assertIn("reading?.timer_raw?.toLowerCase() === '1000'", script)

    def test_pwa_profiles_are_local_explicit_and_reset_live_session_on_gateway_switch(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        profiles = (root / 'pwa' / 'grill-profiles.js').read_text()
        for field in ('savedGrillProfile', 'grillProfileName', 'grillProfileTransport', 'grillProfileEndpoint',
                      'saveGrillProfile', 'connectGrillProfile', 'forgetGrillProfile'):
            self.assertIn(f'id="{field}"', html)
        self.assertIn('Profiles stay in this browser', html)
        self.assertIn('open-akorn-grill-profiles-v1', profiles)
        self.assertIn('const MAX_PROFILES = 12', profiles)
        self.assertIn('payload?.profile_switching_available !== true', script)
        self.assertIn("fetch('/api/profile'", script)
        self.assertIn("method: 'POST'", script)
        self.assertIn('temperatureSamples = []', script)
        self.assertIn('grillProfileStatus', script)

    def test_app_shell_assets_are_served_but_status_is_not_cached(self):
        for path in ('/', '/app.js', '/grill-profiles.js', '/session-history.js', '/temperature-display.js', '/controller-message-help.js', '/probe-target-alerts.js', '/chamber-drift-alerts.js', '/open-lid-mode.js', '/styles.css', '/service-worker.js',
                     '/icon.svg', '/icon-192.png', '/icon-512.png'):
            with self.subTest(path=path), urlopen(self.base + path, timeout=3) as response:
                self.assertEqual(response.status, 200)
                self.assertEqual(response.headers['Cache-Control'], 'no-cache')
                self.assertGreater(int(response.headers['Content-Length']), 0)

        with urlopen(self.base + '/api/status', timeout=3) as response:
            payload = json.load(response)
            self.assertEqual(response.headers['Cache-Control'], 'no-store')
        self.assertEqual(payload['schema_version'], 2)
        self.assertEqual(payload['model'], 'akorn-auto')
        self.assertEqual(payload['source'], 'tcp')
        self.assertFalse(payload['demo'])
        self.assertIsNone(payload['reading'])
        self.assertEqual(payload['sample_sequence'], 0)
        self.assertEqual(payload['valid_frame_count'], 0)
        self.assertEqual(payload['rejected_frame_count'], 0)
        self.assertEqual(payload['reconnect_count'], 0)
        self.assertEqual(payload['protocol_profile'], 'apk-2.0.8-20-byte-status')
        self.assertEqual(payload['protocol_validation'], 'static-only')
        self.assertFalse(payload['profile_switching_available'])
        self.assertEqual(payload['connection_generation'], 0)

    def test_profile_switch_api_requires_same_origin_and_accepts_only_profile_metadata(self):
        class FakeManager:
            def __init__(self, state):
                self.target = ('tcp', 0)
                self.requests = []
                self.state = state

            def current_snapshot(self):
                return (*self.target, self.state.get())

            def switch(self, transport, endpoint):
                self.requests.append((transport, endpoint))
                self.target = (transport, self.target[1] + 1)
                return self.target

        manager = FakeManager(self.snapshot)
        httpd = server(self.snapshot, False, 0, source='tcp', transport_manager=manager)
        worker = threading.Thread(target=httpd.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{httpd.server_port}'
        try:
            with urlopen(base + '/api/status', timeout=3) as response:
                status = json.load(response)
            self.assertTrue(status['profile_switching_available'])
            self.assertEqual(status['connection_generation'], 0)

            blocked = Request(
                base + '/api/profile',
                data=b'{"transport":"tcp","endpoint":"192.168.1.50"}',
                headers={'Origin': 'http://attacker.invalid', 'Content-Type': 'application/json'},
                method='POST',
            )
            with self.assertRaises(HTTPError) as error:
                urlopen(blocked, timeout=3)
            self.assertEqual(error.exception.code, 403)
            error.exception.read()
            error.exception.close()
            self.assertEqual(manager.requests, [])

            allowed = Request(
                base + '/api/profile',
                data=b'{"transport":"ble","endpoint":"Akorn-ABC"}',
                headers={'Origin': base, 'Content-Type': 'application/json', 'Sec-Fetch-Site': 'same-origin'},
                method='POST',
            )
            with urlopen(allowed, timeout=3) as response:
                result = json.load(response)
            self.assertEqual(result, {'transport': 'ble', 'connection_generation': 1})
            self.assertEqual(manager.requests, [('ble', 'Akorn-ABC')])
            with urlopen(base + '/api/status', timeout=3) as response:
                switched_status = json.load(response)
            self.assertEqual(switched_status['source'], 'ble')
            self.assertEqual(switched_status['connection_generation'], 1)
            self.assertNotIn('Akorn-ABC', json.dumps(switched_status))
        finally:
            httpd.shutdown()
            httpd.server_close()
            worker.join(3)

    def test_ble_scan_api_is_same_origin_bounded_and_returns_names_without_connecting(self):
        class FakeManager:
            def current_snapshot(self):
                return 'tcp', 0, self.state.get()

            def __init__(self, state):
                self.state = state

            def switch(self, *_args):
                raise AssertionError('discovery must not connect or switch profiles')

        scan_calls = []

        async def discover():
            scan_calls.append(True)
            return ['Akorn-ABC']

        httpd = server(self.snapshot, False, 0, source='ble', transport_manager=FakeManager(self.snapshot), ble_discover=discover)
        worker = threading.Thread(target=httpd.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{httpd.server_port}'
        try:
            denied = Request(
                base + '/api/ble/scan', data=b'{}',
                headers={'Origin': 'http://attacker.invalid', 'Content-Type': 'application/json'}, method='POST',
            )
            with self.assertRaises(HTTPError) as error:
                urlopen(denied, timeout=3)
            self.assertEqual(error.exception.code, 403)
            error.exception.read()
            error.exception.close()
            self.assertEqual(scan_calls, [])

            allowed = Request(
                base + '/api/ble/scan', data=b'{}',
                headers={'Origin': base, 'Content-Type': 'application/json', 'Sec-Fetch-Site': 'same-origin'}, method='POST',
            )
            with urlopen(allowed, timeout=3) as response:
                payload = json.load(response)
                self.assertEqual(response.headers['Cache-Control'], 'no-store')
            self.assertEqual(payload, {'devices': ['Akorn-ABC'], 'scan_seconds': 5, 'connected': False})
            self.assertEqual(scan_calls, [True])
        finally:
            httpd.shutdown()
            httpd.server_close()
            worker.join(3)

    def test_ble_scan_is_rejected_during_ble_monitoring(self):
        scan_calls = []

        class FakeManager:
            def current_snapshot(self):
                return 'ble', 0, self.state.get()

            def __init__(self, state):
                self.state = state

        async def discover():
            scan_calls.append(True)
            return ['Akorn-ABC']

        httpd = server(self.snapshot, False, 0, transport_manager=FakeManager(self.snapshot), ble_discover=discover)
        worker = threading.Thread(target=httpd.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{httpd.server_port}'
        try:
            request = Request(
                base + '/api/ble/scan', data=b'{}',
                headers={'Origin': base, 'Content-Type': 'application/json', 'Sec-Fetch-Site': 'same-origin'}, method='POST',
            )
            with self.assertRaises(HTTPError) as error:
                urlopen(request, timeout=3)
            self.assertEqual(error.exception.code, 409)
            self.assertIn('Switch to Wi-Fi monitoring', error.exception.read().decode())
            error.exception.close()
            self.assertEqual(scan_calls, [])
        finally:
            httpd.shutdown()
            httpd.server_close()
            worker.join(3)

    def test_profile_switch_waits_for_no_ble_scan_in_progress(self):
        scan_started = threading.Event()
        release_scan = threading.Event()

        class FakeManager:
            def __init__(self, state):
                self.state = state
                self.switch_calls = []

            def current_snapshot(self):
                return 'tcp', 0, self.state.get()

            def switch(self, transport, endpoint):
                self.switch_calls.append((transport, endpoint))
                return transport, 1

        manager = FakeManager(self.snapshot)

        async def discover():
            scan_started.set()
            if not release_scan.wait(3):
                raise OSError('synthetic scan timeout')
            return ['Akorn-ABC']

        httpd = server(self.snapshot, False, 0, transport_manager=manager, ble_discover=discover)
        worker = threading.Thread(target=httpd.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{httpd.server_port}'
        scan_result = []
        scan_error = []

        def run_scan():
            request = Request(
                base + '/api/ble/scan', data=b'{}',
                headers={'Origin': base, 'Content-Type': 'application/json', 'Sec-Fetch-Site': 'same-origin'}, method='POST',
            )
            try:
                with urlopen(request, timeout=4) as response:
                    scan_result.append(json.load(response))
            except Exception as exc:
                scan_error.append(exc)

        scan_worker = threading.Thread(target=run_scan, daemon=True)
        scan_worker.start()
        try:
            self.assertTrue(scan_started.wait(2), 'synthetic scan did not start')
            request = Request(
                base + '/api/profile', data=b'{"transport":"tcp","endpoint":"192.168.1.50"}',
                headers={'Origin': base, 'Content-Type': 'application/json', 'Sec-Fetch-Site': 'same-origin'}, method='POST',
            )
            with self.assertRaises(HTTPError) as error:
                urlopen(request, timeout=3)
            self.assertEqual(error.exception.code, 409)
            error.exception.read()
            error.exception.close()
            self.assertEqual(manager.switch_calls, [])
        finally:
            release_scan.set()
            scan_worker.join(4)
            httpd.shutdown()
            httpd.server_close()
            worker.join(3)
        self.assertFalse(scan_worker.is_alive())
        self.assertEqual(scan_error, [])
        self.assertEqual(scan_result, [{'devices': ['Akorn-ABC'], 'scan_seconds': 5, 'connected': False}])

    def test_ble_scanner_ui_only_fills_name_and_never_auto_connects(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        self.assertIn('id="bleScanner"', html)
        self.assertIn('id="scanBleGrills"', html)
        self.assertIn("fetch('/api/ble/scan'", script)
        self.assertIn('grillProfileEndpoint.value = name', script)
        self.assertIn('Save or connect explicitly when ready', script)
        self.assertIn("grillProfileTransport.value = profile.transport", script)
        self.assertIn('updateBleScannerVisibility();', script)
        self.assertIn("latestStatusPayload?.source !== 'tcp'", script)
        self.assertIn('Bluetooth monitoring is active. Switch to Wi-Fi', script)
        self.assertNotIn("connectGrillProfile.click()", script)

    def test_profile_switch_api_rejects_malformed_body_and_mqtt_or_demo_gateway_has_no_switcher(self):
        class FakeManager:
            def current_snapshot(self):
                return 'tcp', 0, self.state.get()

            def __init__(self, state):
                self.state = state

            def switch(self, transport, endpoint):
                raise AssertionError('invalid profile must not switch')

        manager = FakeManager(self.snapshot)
        httpd = server(self.snapshot, False, 0, source='tcp', transport_manager=manager)
        worker = threading.Thread(target=httpd.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{httpd.server_port}'
        try:
            invalid = Request(
                base + '/api/profile', data=b'{"transport":"tcp","endpoint":"8.8.8.8"}',
                headers={'Origin': base, 'Content-Type': 'application/json'}, method='POST',
            )
            with self.assertRaises(HTTPError) as error:
                urlopen(invalid, timeout=3)
            self.assertEqual(error.exception.code, 400)
            error.exception.read()
            error.exception.close()
        finally:
            httpd.shutdown()
            httpd.server_close()
            worker.join(3)

        unavailable = server(self.snapshot, True, 0, source='demo')
        worker = threading.Thread(target=unavailable.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{unavailable.server_port}'
        try:
            with urlopen(base + '/api/status', timeout=3) as response:
                status = json.load(response)
            self.assertFalse(status['profile_switching_available'])
            blocked = Request(
                base + '/api/profile', data=b'{"transport":"tcp","endpoint":"192.168.1.50"}',
                headers={'Origin': base, 'Content-Type': 'application/json'}, method='POST',
            )
            with self.assertRaises(HTTPError) as error:
                urlopen(blocked, timeout=3)
            self.assertEqual(error.exception.code, 405)
            error.exception.read()
            error.exception.close()
        finally:
            unavailable.shutdown()
            unavailable.server_close()
            worker.join(3)

    def test_status_api_preserves_raw_fan_value_and_timer_unset_marker(self):
        self.snapshot.publish(decode(FRAME, 20))
        with urlopen(self.base + '/api/status', timeout=3) as response:
            payload = json.load(response)
        self.assertEqual(payload['reading']['fan_raw'], 4146)
        self.assertEqual(payload['reading']['timer_raw'], '1000')
        self.assertIsNone(payload['reading']['controller_timer_minutes'])

    def test_chamber_alert_controls_require_real_fresh_samples_and_are_non_controlling(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        freshness = (root / 'pwa' / 'session-history.js').read_text()
        tracker = (root / 'pwa' / 'chamber-drift-alerts.js').read_text()
        for field in ('chamberAlertForm', 'chamberHighC', 'chamberLowC', 'chamberDwellSeconds', 'chamberHysteresisC', 'testChamberAlert'):
            self.assertIn(f'id="{field}"', html)
        self.assertIn('window.OpenAkornSessionHistory.isFreshRealReading(payload)', script)
        self.assertIn('payload.age_seconds >= 0', freshness)
        self.assertIn('payload.age_seconds <= MAX_FRESH_READING_AGE_SECONDS', freshness)
        self.assertIn("localStorage?.getItem('open-akorn-chamber-alerts-v1')", script)
        self.assertIn('LIVE_ALERTS_PROTOCOL_VALIDATED = false', tracker)
        self.assertIn('Live chamber notices are locked until physical protocol validation', script)
        self.assertIn('sampleAt - highStartedAt >= config.dwellSeconds * 1000', tracker)
        self.assertIsNone(re.search(r'fetch\([^)]*(command|setTemp|fan|timer)', script, re.IGNORECASE))

    def test_rendered_readout_units_alert_defaults_and_unknown_alarm_are_consistent(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        help_script = (root / 'pwa' / 'controller-message-help.js').read_text()
        styles = (root / 'pwa' / 'styles.css').read_text()
        self.assertIn('id="pitTarget">—</strong> <span class="temperature-unit">', html)
        self.assertIn('id="probe1Target">—</strong> <span class="temperature-unit">', html)
        self.assertIn('id="probe2Target">—</strong> <span class="temperature-unit">', html)
        self.assertIn('step="0.1" required></label>', html)
        self.assertIn('return window.OpenAkornTemperatureDisplay.format(', script)
        self.assertIn("reading?.alarm === false ? 'Inactive' : 'Unknown'", script)
        self.assertIn("reading?.controller_error_code", script)
        self.assertIn('controllerMessageHelp', script)
        self.assertIn('Auto-Kamado manual', help_script)
        self.assertIn('@media (max-width: 520px)', styles)
        self.assertIn('flex: 0 0 20px; width: 20px;', styles)

    def test_sanitised_diagnostic_export_omits_private_endpoints_and_device_names(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        self.assertIn('id="copyDiagnostics"', html)
        self.assertIn('navigator.clipboard.writeText(sanitisedDiagnostics(latestStatusPayload))', script)
        self.assertIn('grill addresses and Bluetooth names are excluded', script)
        self.assertIn('Valid frames: ${count(payload?.valid_frame_count)}', script)
        self.assertIn('Rejected frames: ${count(payload?.rejected_frame_count)}', script)
        self.assertIn("Last rejected frame: ${rejectedFrameCodes.includes(payload?.last_rejected_frame_code)", script)
        self.assertIn('Reconnects: ${count(payload?.reconnect_count)}', script)
        self.assertIn('Connection: ${sources.includes(payload?.source)', script)
        self.assertNotRegex(script, r'\b(?:ipInput|bleNameInput|BluetoothDevice\.address)\b.*diagnostic')

    def test_live_region_excludes_connection_age_that_changes_each_poll(self):
        html = (Path(__file__).resolve().parents[1] / 'pwa' / 'index.html').read_text()
        connection = re.search(
            r'<section class="connection"(?P<attributes>[^>]*)>(?P<body>.*?)</section>',
            html,
            re.DOTALL,
        )
        self.assertIsNotNone(connection)
        self.assertNotIn('aria-live', connection.group('attributes'))
        self.assertEqual(connection.group('body').count('aria-live="polite"'), 1)
        status = re.search(r'<strong id="statusText"(?P<attributes>[^>]*)>', connection.group('body'))
        self.assertIsNotNone(status)
        self.assertIn('role="status"', status.group('attributes'))
        self.assertIn('aria-live="polite"', status.group('attributes'))
        self.assertIn('aria-atomic="true"', status.group('attributes'))
        self.assertNotRegex(status.group(0), r'id="ageText"')

    def test_pit_heading_carries_cooking_chamber_context_without_eyebrow(self):
        html = (Path(__file__).resolve().parents[1] / 'pwa' / 'index.html').read_text()
        panel = re.search(r'<section class="pit-panel"(?P<body>.*?)</section>', html, re.DOTALL)
        self.assertIsNotNone(panel)
        self.assertIn('<h2 id="pitLabel">Cooking chamber temperature</h2>', panel.group('body'))
        self.assertNotIn('eyebrow', panel.group('body'))

    def test_meat_probe_labels_are_semantic_headings_not_kickers(self):
        html = (Path(__file__).resolve().parents[1] / 'pwa' / 'index.html').read_text()
        cards = re.findall(r'<article class="probe-card">(?P<body>.*?)</article>', html, re.DOTALL)
        self.assertEqual(len(cards), 2)
        for index, body in enumerate(cards, start=1):
            with self.subTest(probe=index):
                self.assertIn(f'<h2 class="probe-title">Meat probe {index}</h2>', body)
                self.assertNotIn('eyebrow', body)

    def test_local_timer_is_explicitly_local_and_has_bounded_minutes(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        self.assertIn('id="cookTimerForm"', html)
        self.assertIn('id="cookTimerMinutes" type="number" min="1" max="1440"', html)
        self.assertIn('Local reminder only.', html)
        self.assertIn('does not set or read the grill’s built-in timer or receive its pause alert', html)
        self.assertIn('Browser alerts need permission', html)
        self.assertIn('if (!Number.isInteger(minutes) || minutes < 1 || minutes > 1440)', script)
        self.assertIn('cookTimerDeadline = Date.now() + minutes * 60_000', script)
        self.assertIn("cookTimerFinishedAnnounced ? 'Timer finished'", script)
        self.assertIn('Notification.requestPermission()', script)
        self.assertIn('registration.showNotification', script)
        self.assertIsNone(re.search(r'fetch\([^)]*(command|setTemp|fan|timer)', script, re.IGNORECASE))

    def test_graph_is_bounded_and_preserves_gaps(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        self.assertIn('id="temperatureChart"', html)
        self.assertIn('°C · vertical axis scales to recorded temperatures. Gaps stay visible.', html)
        self.assertIn('if (graphSource !== null && source !== graphSource) temperatureSamples = []', script)
        self.assertIn('if (temperatureSamples.length > 720) temperatureSamples.shift()', script)
        self.assertIn('const maximumGapMs = archivedSamples ? 120_000 : 15_000', script)
        self.assertIn('sample.time - previousTime > maximumGapMs', script)
        self.assertIn('Number.isFinite(item?.current_c)', script)

    def test_pwa_archives_bounded_real_sessions_only_in_browser_storage(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa' / 'index.html').read_text()
        script = (root / 'pwa' / 'app.js').read_text()
        history = (root / 'pwa' / 'session-history.js').read_text()
        self.assertLess(html.index('/session-history.js'), html.index('/app.js'))
        self.assertLess(html.index('/temperature-display.js'), html.index('/app.js'))
        self.assertIn('id="sessionList"', html)
        self.assertIn('id="exportSessionHistory"', html)
        self.assertIn('id="clearSessionHistory"', html)
        self.assertIn("'open-akorn-cook-sessions-v1'", history)
        self.assertIn('const MAX_SESSIONS = 8', history)
        self.assertIn('const MAX_SAMPLES = 720', history)
        self.assertIn('const SAMPLE_INTERVAL_MS = 60_000', history)
        self.assertIn('if (!isFreshRealReading(payload))', history)
        self.assertIn('payload.age_seconds >= 0', history)
        self.assertIn("!['tcp', 'ble'].includes(session.source)", history)
        self.assertIn('cookSessions.record(payload)', script)
        self.assertIn('window.OpenAkornSessionHistory.toCsv(sessions)', script)
        self.assertIn('URL.createObjectURL(new Blob([csv]', script)
        self.assertIn('link.download =', script)
        self.assertIn('exportSessionHistory.disabled = sessions.length === 0', script)
        self.assertIn('.session-history button:disabled', (root / 'pwa' / 'styles.css').read_text())
        self.assertIn('window.confirm(', script)
        self.assertIsNone(re.search(r'fetch\([^)]*(session|history)', script, re.IGNORECASE))

    def test_android_timer_and_graph_are_local_and_accessible(self):
        root = Path(__file__).resolve().parents[1]
        layout = (root / 'android' / 'app' / 'src' / 'main' / 'res' / 'layout' / 'monitor_dashboard.xml').read_text()
        timer = (root / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'openakorn' / 'app' / 'LocalCookTimer.kt').read_text()
        history = (root / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'openakorn' / 'app' / 'TemperatureHistory.kt').read_text()
        strings = (root / 'android' / 'app' / 'src' / 'main' / 'res' / 'values' / 'strings.xml').read_text()
        self.assertIn('android:id="@+id/startCookTimerButton"', layout)
        self.assertIn('android:id="@+id/temperatureGraph"', layout)
        self.assertIn('android:accessibilityHeading="true"', layout)
        self.assertIn('no controller or alarm-command integration', timer.lower())
        self.assertIn('local reminder only.', strings.lower())
        self.assertIn('does not set or read the grill’s built-in timer or receive its pause alert', strings)
        self.assertIn('class TemperatureHistory', history)
        self.assertIn('private val capacity: Int = 720', history)

    def test_android_timer_notification_is_opt_in_local_and_inexact(self):
        root = Path(__file__).resolve().parents[1]
        manifest = ET.parse(root / 'android/app/src/main/AndroidManifest.xml').getroot()
        permissions = {node.attrib.get('{http://schemas.android.com/apk/res/android}name') for node in manifest.findall('uses-permission')}
        self.assertIn('android.permission.POST_NOTIFICATIONS', permissions)
        self.assertNotIn('android.permission.SCHEDULE_EXACT_ALARM', permissions)
        app = manifest.find('application')
        receiver = app.find('receiver')
        self.assertEqual(receiver.attrib.get('{http://schemas.android.com/apk/res/android}exported'), 'false')

        notifications = (root / 'android/app/src/main/java/com/openakorn/app/CookTimerNotifications.kt').read_text()
        activity = (root / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        strings = (root / 'android/app/src/main/res/values/strings.xml').read_text().lower()
        self.assertIn('setAndAllowWhileIdle', notifications)
        self.assertNotIn('setExact', notifications)
        self.assertIn('requestPermissions(', activity)
        self.assertIn('post_notifications', activity.lower())
        self.assertIn('reboot or force-stop can cancel', strings)
        self.assertIn('does not indicate that food is safe', strings)

    def test_pwa_timer_alert_control_has_large_touch_target_and_browser_only_copy(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa/index.html').read_text()
        css = (root / 'pwa/styles.css').read_text()
        self.assertIn('id="enableTimerNotifications"', html)
        self.assertRegex(css, r'\.timer-notification-button\s*\{[^}]*min-height:\s*48px')
        self.assertIn('missed if suspended or closed', html.lower())

    def test_probe_target_alerts_are_opt_in_and_require_fresh_visible_real_readings(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa/index.html').read_text()
        script = (root / 'pwa/app.js').read_text()
        freshness = (root / 'pwa/session-history.js').read_text()
        tracker = (root / 'pwa/probe-target-alerts.js').read_text()
        self.assertIn('id="enableProbeTargetAlerts"', html)
        self.assertIn('Not a food-safety alert.', html)
        self.assertIn("document.visibilityState === 'visible'", script)
        self.assertIn('window.OpenAkornSessionHistory.isFreshRealReading(payload)', script)
        self.assertIn("['tcp', 'ble'].includes(payload?.source)", freshness)
        self.assertIn('payload.age_seconds <= MAX_FRESH_READING_AGE_SECONDS', freshness)
        self.assertIn('probeTargetAlertTracker.breakContinuity()', script)
        self.assertIn('before.current < target && current >= target', tracker)
        self.assertIn('displayTemperatureWithUnit(event.targetC, event.targetF, event.nativeUnit)', script)
        self.assertIsNone(re.search(r'fetch\([^)]*(command|setTemp|fan|timer)', script, re.IGNORECASE))

    def test_pit_target_alert_is_opt_in_fresh_real_only_and_uses_native_unit(self):
        root = Path(__file__).resolve().parents[1]
        html = (root / 'pwa/index.html').read_text()
        script = (root / 'pwa/app.js').read_text()
        freshness = (root / 'pwa/session-history.js').read_text()
        tracker = (root / 'pwa/probe-target-alerts.js').read_text()
        service_worker = (root / 'pwa/service-worker.js').read_text()
        self.assertIn('id="enablePitTargetAlert"', html)
        self.assertIn('id="pitTargetAlertNote"', html)
        self.assertIn('updatePitTargetAlerts(payload)', script)
        self.assertIn('window.OpenAkornSessionHistory.isFreshRealReading(payload)', script)
        self.assertIn("document.visibilityState === 'visible'", script)
        self.assertIn("['tcp', 'ble'].includes(payload?.source)", freshness)
        self.assertIn('payload.age_seconds <= MAX_FRESH_READING_AGE_SECONDS', freshness)
        self.assertIn('pitTargetAlertTracker.breakContinuity()', script)
        self.assertIn("nativeUnit === 'celsius' ? pit?.current_c", tracker)
        self.assertIn("nativeUnit === 'fahrenheit' ? pit?.current_f", tracker)
        self.assertIn("localStorage?.setItem('open-akorn-pit-target-alerts-v1'", script)
        self.assertIn("Notification.permission !== 'granted'", script)
        self.assertIn("open-akorn-shell-v24", service_worker)
        self.assertIsNone(re.search(r'fetch\([^)]*(command|setTemp|fan|timer)', script, re.IGNORECASE))


if __name__ == '__main__':
    unittest.main()
