"""Guard Android layout, touch-target, and accessibility resource contracts."""

import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / 'android' / 'app' / 'src' / 'main' / 'res'
ANDROID = '{http://schemas.android.com/apk/res/android}'


def parse(path):
    return ET.parse(path).getroot()


def referenced_names(root, attribute, prefix):
    names = set()
    for node in root.iter():
        value = node.attrib.get(ANDROID + attribute, '')
        if value.startswith(prefix):
            names.add(value[len(prefix):])
    return names


def luminance(hex_color):
    values = [int(hex_color[index:index + 2], 16) / 255 for index in (1, 3, 5)]
    linear = [value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4 for value in values]
    return sum(weight * value for weight, value in zip((0.2126, 0.7152, 0.0722), linear))


def contrast_ratio(first, second):
    light, dark = sorted((luminance(first), luminance(second)), reverse=True)
    return (light + 0.05) / (dark + 0.05)


class AndroidLayoutContractTests(unittest.TestCase):
    def test_foldable_size_changes_do_not_recreate_live_monitor_activity(self):
        manifest = parse(ROOT / 'android/app/src/main/AndroidManifest.xml')
        activity = next(
            node for node in manifest.iter('activity')
            if node.attrib.get(ANDROID + 'name') == '.MainActivity'
        )
        changes = set(activity.attrib[ANDROID + 'configChanges'].split('|'))
        self.assertTrue({'screenLayout', 'screenSize', 'smallestScreenSize', 'orientation'} <= changes)

    def test_display_unit_choice_is_local_per_saved_grill_and_graphs_stay_celsius(self):
        layout = parse(RES / 'layout' / 'monitor_dashboard.xml')
        ids = {node.attrib.get(ANDROID + 'id', '') for node in layout.iter()}
        self.assertIn('@+id/displayUnitButton', ids)
        height = next(node for node in layout.iter() if node.attrib.get(ANDROID + 'id') == '@+id/displayUnitButton').attrib.get(ANDROID + 'layout_height')
        self.assertGreaterEqual(int(height.removesuffix('dp')), 48)
        source = (ROOT / 'android/app/src/main/java/com/openakorn/app/DisplayUnit.kt').read_text()
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        strings = (RES / 'values' / 'strings.xml').read_text()
        self.assertIn('per-grill display choices are local only', source.lower())
        self.assertIn('displayPreferenceKey(GrillProfileTransport.WIFI_TCP', activity)
        self.assertGreaterEqual(activity.count('displayPreferenceKey(GrillProfileTransport.BLUETOOTH'), 2)
        self.assertIn('DisplayUnitPreferences.profileKey(savedProfile.id)', activity)
        self.assertIn('DisplayUnitPreferences.savedProfileForConnection(', activity)
        self.assertIn('migrateConnectionPreference', activity)
        self.assertIn('graphs and exported history stay in Celsius', strings)

    @classmethod
    def setUpClass(cls):
        cls.panels = {
            name: parse(RES / 'layout' / f'{name}.xml')
            for name in ('monitor_dashboard', 'connection_setup')
        }
        cls.string_names = {
            node.attrib['name']
            for node in parse(RES / 'values' / 'strings.xml').findall('string')
        }
        cls.string_values = {
            node.attrib['name']: node.text
            for node in parse(RES / 'values' / 'strings.xml').findall('string')
        }

    def test_phone_and_tablet_layouts_share_the_same_dashboard_and_setup_panels(self):
        phone = parse(RES / 'layout' / 'activity_main.xml')
        tablet = parse(RES / 'layout-w600dp-land' / 'activity_main.xml')
        expected = ['monitor_dashboard', 'connection_setup']
        for layout in (phone, tablet):
            with self.subTest(orientation=layout.attrib.get(ANDROID + 'orientation', 'phone')):
                self.assertEqual(
                    [node.attrib['layout'].removeprefix('@layout/') for node in layout.iter('include')],
                    expected,
                )

        self.assertEqual(tablet.attrib[ANDROID + 'orientation'], 'horizontal')
        self.assertEqual(tablet.attrib[ANDROID + 'baselineAligned'], 'false')
        scroll_views = [node for node in tablet if node.tag.endswith('ScrollView')]
        self.assertEqual(len(scroll_views), 2)
        self.assertTrue(all(float(node.attrib[ANDROID + 'layout_weight']) > 0 for node in scroll_views))

    def test_activity_view_references_resolve_in_the_shared_panels(self):
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        used = set(re.findall(r'R\.id\.(\w+)', activity))
        declared = {
            node.attrib[ANDROID + 'id'].removeprefix('@+id/')
            for panel in self.panels.values()
            for node in panel.iter()
            if ANDROID + 'id' in node.attrib
        }
        self.assertTrue(used)
        self.assertLessEqual(used, declared)

    def test_actions_and_connection_inputs_keep_large_touch_targets(self):
        for panel in self.panels.values():
            for node in panel.iter():
                if node.tag.endswith(('Button', 'EditText')):
                    value = node.attrib.get(ANDROID + 'layout_height', '')
                    self.assertTrue(value.endswith('dp'), f'{node.tag} height must use dp')
                    self.assertGreaterEqual(float(value[:-2]), 48)

    def test_demo_and_disconnect_buttons_use_borderless_button_bar_styles(self):
        setup = self.panels['connection_setup']
        button_bar = next(
            node for node in setup.iter()
            if node.attrib.get(ANDROID + 'orientation') == 'horizontal'
            and {child.attrib.get(ANDROID + 'id') for child in node}.issuperset(
                {'@+id/demoButton', '@+id/disconnectButton'}
            )
        )
        self.assertEqual(button_bar.attrib['style'], '?android:attr/buttonBarStyle')
        for button_id in ('demoButton', 'disconnectButton'):
            with self.subTest(button=button_id):
                button = next(
                    node for node in button_bar
                    if node.attrib.get(ANDROID + 'id') == f'@+id/{button_id}'
                )
                self.assertEqual(button.attrib['style'], '?android:attr/buttonBarButtonStyle')
    def test_dashboard_has_a_manual_quick_reconnect_action(self):
        dashboard = self.panels['monitor_dashboard']
        reconnect = next(
            node for node in dashboard.iter('Button')
            if node.attrib.get(ANDROID + 'id') == '@+id/quickReconnectButton'
        )
        self.assertEqual(reconnect.attrib[ANDROID + 'text'], '@string/reconnect_selected_grill')
        self.assertEqual(reconnect.attrib[ANDROID + 'layout_height'], '48dp')
        dashboard_nodes = list(dashboard.iter())
        quick_reconnect_position = dashboard_nodes.index(reconnect)
        pit_card_position = next(
            index for index, node in enumerate(dashboard_nodes)
            if node.attrib.get(ANDROID + 'id') == '@+id/pitCurrent'
        )
        self.assertLess(quick_reconnect_position, pit_card_position)
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        self.assertIn('quickReconnectButton).setOnClickListener', activity)

    def test_android_reconnects_previous_read_only_transport_on_foreground(self):
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        on_start = re.search(r'override fun onStart\(\) \{(?P<body>.*?)\n    \}', activity, re.DOTALL)
        on_stop = re.search(r'override fun onStop\(\) \{(?P<body>.*?)\n    \}', activity, re.DOTALL)
        reconnect = re.search(r'private fun reconnectSelectedTransport\(\) \{(?P<body>.*?)\n    \}', activity, re.DOTALL)
        self.assertIsNotNone(on_start)
        self.assertIsNotNone(on_stop)
        self.assertIsNotNone(reconnect)
        self.assertIn('if (reconnectWhenForeground)', on_start.group('body'))
        self.assertIn('handler.post { reconnectSelectedTransport() }', on_start.group('body'))
        self.assertIn('activeSource == "tcp" || activeSource == "ble"', on_stop.group('body'))
        self.assertIn('startTcpFromInput()', reconnect.group('body'))
        self.assertIn('startBleFromInput()', reconnect.group('body'))
        self.assertNotIn('demo', on_stop.group('body'))

    def test_wifi_setup_explains_manual_ip_and_existing_network_requirement(self):
        setup_texts = [node.attrib.get(ANDROID + 'text') for node in self.panels['connection_setup'].iter()]
        self.assertIn('@string/wifi_connection_help', setup_texts)
        help_text = self.string_values['wifi_connection_help'].lower()
        self.assertIn('router', help_text)
        self.assertIn('already be connected', help_text)
        self.assertIn('does not set up wi-fi', help_text)

    def test_manual_ipv4_field_uses_uri_keyboard_and_shows_example(self):
        ip_field = next(
            node for node in self.panels['connection_setup'].iter()
            if node.attrib.get(ANDROID + 'id') == '@+id/ipInput'
        )
        self.assertEqual(ip_field.attrib[ANDROID + 'inputType'], 'textUri')
        self.assertEqual(ip_field.attrib[ANDROID + 'hint'], '@string/grill_ip_address')
        self.assertIn('192.168.1.50', self.string_values['grill_ip_address'])

    def test_saved_grill_profiles_stay_explicit_and_do_not_connect_when_loaded(self):
        setup = self.panels['connection_setup']
        ids = {
            node.attrib[ANDROID + 'id'].removeprefix('@+id/')
            for node in setup.iter()
            if ANDROID + 'id' in node.attrib
        }
        self.assertTrue({'savedGrillsButton', 'saveWifiProfileButton', 'saveBluetoothProfileButton'}.issubset(ids))
        self.assertIn('on this device only', self.string_values['saved_grills_help'].lower())
        self.assertIn('tap connect', self.string_values['saved_grills_help'].lower())

        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        load_profile = re.search(
            r'private fun loadGrillProfile\(profile: GrillProfile\) \{(?P<body>.*?)\n    \}',
            activity,
            re.DOTALL,
        )
        self.assertIsNotNone(load_profile)
        self.assertNotRegex(load_profile.group('body'), r'\b(startTcp|startBle|connectBle)\(')

        manifest = parse(ROOT / 'android/app/src/main/AndroidManifest.xml')
        application = manifest.find('application')
        self.assertEqual(application.attrib[ANDROID + 'allowBackup'], 'false')

    def test_android_resumes_only_a_previously_live_connection_after_process_restart(self):
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        policy = (ROOT / 'android/app/src/main/java/com/openakorn/app/ReadOnlyResumePolicy.kt').read_text()
        monitoring_detail = self.string_values['background_monitoring_detail'].lower()

        self.assertIn('ReadOnlyResumePolicy.shouldResume(', activity)
        self.assertIn('savedProcessId = savedInstanceState?.getString(PROCESS_INSTANCE_STATE_KEY)', activity)
        self.assertIn('outState.putString(PROCESS_INSTANCE_STATE_KEY, PROCESS_INSTANCE_ID)', activity)
        self.assertIn('markReadOnlyResumeIntent()', activity)
        self.assertIn('clearReadOnlyResumeIntent()', activity)
        self.assertIn('preserveReadOnlyResumeIntent = reconnectWhenForeground', activity)
        self.assertIn('connection?.isValid() == true &&', policy)
        self.assertIn('(savedProcessId != currentProcessId || savedActivitySession) &&', policy)
        self.assertIn('savedActivitySession = savedInstanceState?.getBoolean(ACTIVITY_SESSION_STATE_KEY) == true', activity)
        self.assertIn('savedBootCount == currentBootCount', policy)
        self.assertIn('last live session reconnects', monitoring_detail)
        self.assertIn('disconnect to stop and clear auto-resume', monitoring_detail)

    def test_android_activity_recreation_releases_old_transport_and_preserves_resume_intent(self):
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        destroy = re.search(r'override fun onDestroy\(\) \{(?P<body>.*?)\n    \}', activity, re.DOTALL)
        save_state = re.search(r'override fun onSaveInstanceState\(outState: Bundle\) \{(?P<body>.*?)\n    \}', activity, re.DOTALL)
        self.assertIsNotNone(destroy)
        self.assertIsNotNone(save_state)
        self.assertIn('releaseCurrentTransport(preserveReadOnlyResumeIntent = retainIntent)', destroy.group('body'))
        self.assertIn('ACTIVITY_SESSION_STATE_KEY', save_state.group('body'))
        self.assertIn('stopTransportOnly()', activity)

    def test_android_session_csv_export_uses_a_user_chosen_document(self):
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        csv_source = (ROOT / 'android/app/src/main/java/com/openakorn/app/CookSessionCsv.kt').read_text()
        self.assertIn('setPositiveButton(R.string.export_sessions)', activity)
        self.assertIn('Intent.ACTION_CREATE_DOCUMENT', activity)
        self.assertIn('Intent.CATEGORY_OPENABLE', activity)
        self.assertIn('CookSessionCsv.encode(sessions)', activity)
        self.assertIn('openOutputStream(destination)', activity)
        self.assertIn('session_started_at_utc', csv_source)
        self.assertIn('probe2_target_c', csv_source)

    def test_dynamic_connection_alarm_and_fan_status_are_accessible_live_regions(self):
        ids = {
            node.attrib[ANDROID + 'id'].removeprefix('@+id/'): node
            for panel in self.panels.values()
            for node in panel.iter()
            if ANDROID + 'id' in node.attrib
        }
        for name in ('statusText', 'detailText', 'fanStatusText', 'alarmStatusText', 'controllerTimerStatusText', 'controllerMessageStatusText', 'openLidSimulationStatus'):
            with self.subTest(view=name):
                self.assertEqual(ids[name].attrib[ANDROID + 'accessibilityLiveRegion'], 'polite')

    def test_primary_dashboard_and_connection_sections_are_accessible_headings(self):
        expected = {
            'monitor_dashboard': {
                '@string/app_name', '@string/grill_temperature',
                '@string/meat_probe_1', '@string/meat_probe_2',
            },
            'connection_setup': {
                '@string/connect_your_grill', '@string/connect_by_wifi',
                '@string/connect_by_bluetooth',
            },
        }
        for panel_name, labels in expected.items():
            with self.subTest(panel=panel_name):
                headings = {
                    node.attrib[ANDROID + 'text']
                    for node in self.panels[panel_name].iter()
                    if node.attrib.get(ANDROID + 'accessibilityHeading') == 'true'
                }
                self.assertTrue(labels.issubset(headings), f'missing headings: {labels - headings}')

    def test_graph_accessibility_exposes_the_values_plotted_by_android(self):
        graph_layout = (RES / 'layout' / 'monitor_dashboard.xml').read_text()
        graph_view = (ROOT / 'android/app/src/main/java/com/openakorn/app/TemperatureGraphView.kt').read_text()
        summary = (ROOT / 'android/app/src/main/java/com/openakorn/app/TemperatureGraphAccessibility.kt').read_text()

        self.assertIn('android:importantForAccessibility="yes"', graph_layout)
        self.assertIn('contentDescription = TemperatureGraphAccessibility.describe(value)', graph_view)
        self.assertIn('probe?.currentC?.asGraphTemperature()', summary)
        self.assertIn('probe?.targetC?.asGraphTemperature()', summary)

    def test_android_cook_sessions_are_local_bounded_and_exclude_demo(self):
        dashboard = self.panels['monitor_dashboard']
        button = next(
            node for node in dashboard.iter('Button')
            if node.attrib.get(ANDROID + 'id') == '@+id/cookSessionsButton'
        )
        self.assertGreaterEqual(int(button.attrib[ANDROID + 'layout_height'].removesuffix('dp')), 48)
        self.assertIn('session_storage_note', self.string_names)
        self.assertIn('clear_session_history', self.string_names)

        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        model = (ROOT / 'android/app/src/main/java/com/openakorn/app/CookSessionHistory.kt').read_text()
        self.assertIn('!snapshot.demo', activity)
        self.assertIn('cookSessions.record(snapshot.source', activity)
        self.assertIn('demo: Boolean', model)
        self.assertIn('if (demo)', model)
        self.assertIn('const val MAX_SESSIONS = 8', model)
        self.assertIn('const val MAX_SAMPLES_PER_SESSION = 720', model)
        self.assertIn('const val SAMPLE_INTERVAL_MILLIS = 60_000L', model)
        self.assertIn('preferences.edit().putString("history_v1", value).apply()', activity)

    def test_native_simulator_can_configure_probe_alarm_and_connection_states(self):
        setup = self.panels['connection_setup']
        button = next(
            node for node in setup.iter('Button')
            if node.attrib.get(ANDROID + 'id') == '@+id/demoSettingsButton'
        )
        self.assertGreaterEqual(int(button.attrib[ANDROID + 'layout_height'].removesuffix('dp')), 48)
        self.assertIn('demo_probe1_disconnected', self.string_names)
        self.assertIn('demo_probe2_disconnected', self.string_names)
        self.assertIn('demo_alarm_active', self.string_names)
        self.assertIn('demo_connection_failure', self.string_names)

        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        model = (ROOT / 'android/app/src/main/java/com/openakorn/app/DemoScenario.kt').read_text()
        self.assertIn('promptDemoScenario()', activity)
        self.assertIn('DemoScenario(', activity)
        self.assertIn('store.disconnect("demo", demo = true)', activity)
        self.assertIn('fun applyTo(base: TelemetryReading)', model)
        self.assertIn('probe2Disconnected', model)
        self.assertIn('alarm = alarmActive', model)

    def test_pit_target_alert_is_opt_in_and_uses_only_fresh_real_native_unit_readings(self):
        layout = self.panels['monitor_dashboard']
        button = next(
            node for node in layout.iter('Button')
            if node.attrib.get(ANDROID + 'id') == '@+id/pitTargetAlertsButton'
        )
        self.assertGreaterEqual(int(button.attrib[ANDROID + 'layout_height'].removesuffix('dp')), 48)
        self.assertIn('pit_target_alert_limit', self.string_names)
        self.assertIn('pit_target_notification_title', self.string_names)

        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        tracker = (ROOT / 'android/app/src/main/java/com/openakorn/app/PitTargetAlertTracker.kt').read_text()
        notifications = (ROOT / 'android/app/src/main/java/com/openakorn/app/ProbeTargetNotifications.kt').read_text()
        self.assertIn('getBoolean("pit_target_alerts_v1", false)', activity)
        self.assertIn('snapshot.state == LinkState.LIVE && !snapshot.demo', activity)
        self.assertIn('snapshot.source in setOf("tcp", "ble")', activity)
        self.assertIn('ProbeTargetNotifications.canPost(this)', activity)
        self.assertIn('"celsius" -> pit.currentC', tracker)
        self.assertIn('"fahrenheit" -> pit.currentF?.toDouble()', tracker)
        self.assertIn('temperatureForDisplay(event.targetC, event.targetF, event.nativeUnit, displayUnit)', notifications)
        self.assertIn('does not change the target', (ROOT / 'android/app/src/main/res/values/strings.xml').read_text().lower())

    def test_layout_strings_exist_and_primary_text_colors_meet_contrast_target(self):
        for panel in self.panels.values():
            self.assertLessEqual(referenced_names(panel, 'text', '@string/'), self.string_names)
            self.assertLessEqual(referenced_names(panel, 'hint', '@string/'), self.string_names)

        colors = {
            node.attrib['name']: node.text.strip()
            for node in parse(RES / 'values' / 'colors.xml').findall('color')
        }
        self.assertGreaterEqual(contrast_ratio(colors['akorn_muted'], colors['akorn_cream']), 4.5)
        self.assertGreaterEqual(contrast_ratio('#FFFFFF', colors['akorn_green']), 4.5)
        self.assertGreaterEqual(contrast_ratio(colors['akorn_alarm'], colors['akorn_card']), 4.5)

        css = (ROOT / 'pwa' / 'styles.css').read_text()
        variables = dict(re.findall(r'--([\w-]+):\s*(#[\da-fA-F]{6})\s*;', css))
        safety_note = re.search(r'^\.safety-note\s*\{(?P<rules>[^}]+)\}', css, re.MULTILINE)
        safety_background = re.search(r'background:\s*(#[\da-fA-F]{6})', safety_note.group('rules'))
        self.assertIsNotNone(safety_background)
        for background in ('cream', 'paper', safety_background.group(1)):
            with self.subTest(surface=background):
                self.assertGreaterEqual(contrast_ratio(variables['muted'], variables.get(background, background)), 4.5)

    def test_pwa_reported_pill_keeps_readable_vertical_padding(self):
        css = (ROOT / 'pwa' / 'styles.css').read_text()
        pill = re.search(r'^\.reported-pill\s*\{(?P<rules>[^}]+)\}', css, re.MULTILINE)
        self.assertIsNotNone(pill)
        padding = re.search(r'padding:\s*(\d+)px\s+(\d+)px', pill.group('rules'))
        self.assertIsNotNone(padding)
        self.assertGreaterEqual(int(padding.group(1)), 8)

    def test_controller_message_help_is_available_without_reclassifying_alarm(self):
        layout = parse(RES / 'layout' / 'monitor_dashboard.xml')
        ids = {node.attrib.get(ANDROID + 'id', '') for node in layout.iter()}
        self.assertIn('@+id/controllerMessageHelpText', ids)
        source = (ROOT / 'android/app/src/main/java/com/openakorn/app/ControllerMessageHelp.kt').read_text()
        self.assertIn('"ErH"', source)
        self.assertIn('"ErP"', source)
        self.assertIn('"ErF"', source)
        self.assertNotIn('"ErU" ->', source)
        protocol = (ROOT / 'monitor.py').read_text()
        self.assertIn('alarm=None', protocol)

    def test_open_lid_controls_are_simulator_only_and_fail_closed(self):
        layout = parse(RES / 'layout' / 'monitor_dashboard.xml')
        card = next(node for node in layout.iter() if node.attrib.get(ANDROID + 'id') == '@+id/openLidSimulationCard')
        self.assertEqual(card.attrib.get(ANDROID + 'visibility'), 'gone')
        activity = (ROOT / 'android/app/src/main/java/com/openakorn/app/MainActivity.kt').read_text()
        self.assertIn('openLidSimulationCard.visibility = if (snapshot.demo) View.VISIBLE else View.GONE', activity)
        self.assertIn('OpenLidSimulationSample(', activity)
        self.assertIn('openLidSimulation.reportSimulatedPause(openLidCycleAcknowledged)', activity)
        self.assertIn('openLidSimulation.loseConnection()', activity)
        model = (ROOT / 'android/app/src/main/java/com/openakorn/app/OpenLidModeSimulation.kt').read_text()
        self.assertIn('previousFanMode != "auto"', model)
        self.assertIn('OpenLidSimulationState.UNKNOWN', model)
        self.assertNotRegex(model, r'writeCharacteristic|writeDescriptor|connectGatt|TcpMonitor')

    def test_pwa_narrow_header_keeps_install_action_and_brand_on_one_line(self):
        css = (ROOT / 'pwa' / 'styles.css').read_text()
        html = (ROOT / 'pwa' / 'index.html').read_text()
        narrow = re.search(r'@media\s*\(max-width:\s*520px\)\s*\{(?P<rules>[^}]+(?:\}[^}]+)*)\}', css)
        self.assertIsNotNone(narrow)
        rules = narrow.group('rules')
        brand = re.search(r'<div class="brand">(?P<body>.*?)</div>\s*</div>', html, re.DOTALL)
        self.assertIsNotNone(brand)
        self.assertNotIn('eyebrow', brand.group('body'))
        self.assertIn('<h1>Open-Akorn</h1>', brand.group('body'))
        self.assertIn('h1 { font-size: 22px; white-space: nowrap; }', rules)
        self.assertIn('.install-button { flex: 0 0 auto; min-height: 48px;', rules)
        self.assertIn('white-space: nowrap;', rules)
        self.assertRegex(css, r'\.install-button\s*\{[^}]*min-height:\s*48px')

    def test_pwa_landscape_tablet_uses_two_column_dashboard(self):
        css = (ROOT / 'pwa' / 'styles.css').read_text()
        self.assertIn('@media (min-width: 900px) and (orientation: landscape)', css)
        self.assertIn('grid-template-columns: minmax(0, 1.2fr) minmax(360px, .8fr);', css)
        self.assertIn('.pit-panel { grid-column: 1; margin-top: 0; }', css)
        self.assertIn('.probe-grid { grid-column: 2; margin-top: 0; }', css)
        self.assertIn('.reported-status { grid-column: 1; margin-top: 0; }', css)
        self.assertIn('.safety-note { grid-column: 2;', css)


if __name__ == '__main__':
    unittest.main()
