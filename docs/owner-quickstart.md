# Owner quick start: cold AKORN test

**No charcoal, no ignition, no heat.** The prototype is monitoring only, not a safety device. Keep the factory controller and wiring intact. Use the demo before going near the grill; do not test during a cook.

For owners in Australia and New Zealand, Char-Griller currently says the official app remains supported in those regions “for the time being.” Keep it available for OEM features Open-Akorn does not provide, including grill target/power commands, controller timer setting and controller-pause push alerts. Open-Akorn is an independent local monitor; it does not replace the official account/app or impersonate its servers. Store listings can vary by device and region, and an Australian IP address alone does not verify that vendor services are reachable.

Use one app connection at a time. Before monitoring with Open-Akorn, disconnect and close the official app; when you want to use an OEM control, disconnect Open-Akorn first, then reopen the official app. This avoids competing local connections. Connection exclusivity is community-reported and has not been tested on the owner’s controller.

## 1. Install and check the simulator

On macOS, Windows, Linux or Raspberry Pi OS, install Git and Python 3.11 or newer. Python's standard library is enough for the demo. In Terminal (macOS/Linux/Raspberry Pi) or PowerShell (Windows):

```sh
git clone --branch poc/local-monitor --single-branch https://github.com/markleonfreese/Open-Akorn.git
cd Open-Akorn
python3 --version
python3 -m unittest discover -s tests -v
python3 monitor.py --demo
```

On Windows, use `py -3` in place of `python3` for each Python command. Open http://127.0.0.1:8080 in a browser on the same computer. On Raspberry Pi, use a browser running on the Pi; this gateway is loopback-only, so another phone/tablet cannot reach it. Expect SIMULATION, pit 40.6°C, target 107.2°C, meat 1 at 20.6°C and meat 2 disconnected. Press Ctrl+C to stop. If tests fail, record the output and `git rev-parse HEAD` before stopping.

The PWA simulator can also exercise chosen readings, disconnected probes, alarm state and connection loss. Replace the basic `--demo` command with this example to try those states:

```sh
python3 monitor.py --demo --demo-pit-c 110 --demo-pit-target-c 121.1 \
  --demo-probe1-c 21 --demo-probe1-target-c 35.6 \
  --demo-disconnect-probe 2 --demo-alarm
```

With the default demo fixture, the PWA dashboard also shows **Open Lid Mode · simulation only** because the fixture reports Auto fan mode, a target and no alarm. Choose **Run simulated opening and recovery** to see a possible-opening state followed by the simulated handback heuristic, or **Run with unknown pause acknowledgement** to confirm handback stays blocked. This separate exercise leaves the displayed readings and history unchanged and never sends a grill command. The card is hidden outside demo mode.

Use `--demo-connection-failure` to show startup without telemetry, or `--demo-disconnect-after 20` to show readings disappear after about 20 seconds. Temperatures accept -17.8 to 398.9°C. On Windows replace `python3` with `py -3`. These scenarios are synthetic and apply to the Python/PWA gateway. On Android, tap **Configure simulation** to set Celsius inputs, simulated native unit, reported fan state/percent, controller timer, controller message/state, probe disconnection, alarm and connection failure, then tap **Run simulation**. The timer and status options are display data only; they do not define or send controller protocol commands. **Try demo** still opens the shared default fixture. No simulation option connects to or changes a grill.

The Android simulator also has an **Open Lid Mode · simulation only** card. Set the simulated fan report to **Auto** and leave the simulated alarm off, then run **Run simulated opening and recovery**. It feeds synthetic readings through a candidate rule (three consecutive falling intervals totalling a 3°C decline, then three distinct rises), displays the suspected opening, mock pause acknowledgement and simulated return to the previous fan report. **Run with unknown pause acknowledgement**, **Simulate operator fan change** and **Simulate connection loss** exercise fail-closed cases. Reset returns to the configured demo readings. These candidate trends are not validated for cooking, and no controller command or real fan operation occurs.

## 2. Install the Android preview

The current owner-preview APK is version `0.1.4` (`versionCode=5`, app id `com.openakorn.app`), debug-signed. Download artifact `open-akorn-debug-08a703ba48e6a0594562d263fd22460f5c6b0615` from [exact-head PR run 48319398030](https://github.com/markleonfreese/Open-Akorn/actions/runs/48319398030). The APK is 3,016,314 bytes with SHA-256 `aa83c5382753ae4b43ae49caeb39367783e310e8b6ab26f992a96c734b450e4f`; ZIP integrity passed. Verified local copy: [app-debug.apk](/Users/markfreese/Downloads/open-akorn-ci-48319398030/app-debug.apk). Android source is unchanged from the previous 0.1.4 preview; this refresh provides an artifact from the current PR head. It includes foreground monitoring, bounded BLE retries, same-boot read-only resume, diagnostics and simulator-only Open Lid Mode, plus exact native-unit display precision: matching controller/display units preserve whole-degree values (for example `200 °F`), while alternate-unit conversion remains one decimal. The latest phone retest is still outstanding. CI signing is ephemeral, so this artifact may not install over an APK signed with another key. Export session CSV before uninstalling, because uninstalling erases app data. This debug preview is for supervised testing, not a release build.

For the focused Samsung retest, first confirm the preview opens in **Try demo**. Then, only with the grill cold and empty, compare the dashboard's native-unit pit and probe readings/targets against the controller while readings change. Note whether the reported `200 °F` target now stays at `200 °F` and record any remaining one-tenth discrepancy; do not change controller settings from Open-Akorn. While connected over BLE, switch to another app for at least 10 seconds and return. Record whether the ongoing notification remains and whether the app resumes live readings automatically; if it does not, tap the top **Reconnect to selected grill** action and share the sanitized **Share connection diagnostics** output. Stop on a physical/controller discrepancy. This checks app behavior only and does not validate any temperature, alarm, fan or timer semantics for cooking.

The new fan/timer/message fields follow static inspection of the supplied Char-Griller 2.0.8 APK: status bytes 14–15, fan setting bytes 16–17, timer minutes bytes 4–5, with `0x1000` meaning unset. If the fan word has an unrecognized encoding, the dashboard shows its raw hexadecimal value as unverified; it does not imply fan rotation or airflow. The APK renders status tens digits 1/2/3 as `ErH`/`ErP`/`ErF`; the official Auto-Kamado manual lists possible causes and checks for those codes, which Open-Akorn shows as guidance rather than a diagnosis. Confirm any report against the physical controller and your exact firmware. Fan reports do not confirm fan rotation, alarm remains unknown, and timer running/pause behavior is not established. All controller writes remain disabled.

CI uses an ephemeral debug key. Android can update an installed copy only when both APKs have the same signing certificate; if it reports a signature conflict, installing this CI preview requires uninstalling the old copy, which deletes app-private sessions and preferences. Export any session CSV first. To preserve data across future updates, build and install with the same owner-managed key described below; the CI artifact is not signed with that key. Copy the APK to the owner-controlled phone/tablet (for example by USB), open it in Files, review Android's install prompt and install the package. This is a debug preview, not a Play Store release. Start with **Try demo**. Do not use older `27d9e56` or `d7e2a8f` APK copies for connection testing; they predate the BLE permission-revocation fix.

The APK supports Android 10/API 29 and newer. The Wi-Fi option uses the controller's existing local network connection: find its IP in the router device list; Open-Akorn does not provision Wi-Fi or request a password. TCP asks for a manually entered private IPv4 address (for example, `192.168.1.50`) and has no runtime permission prompt. If status frames stop for five seconds or the connection closes, Android retries this read-only TCP session with a backoff capped at 30 seconds; tap **Disconnect** to stop. For Bluetooth, tap **Find nearby AKORN devices** to scan for up to eight seconds; choose the advertised `Akorn-*` name in the list to connect. The scan does not connect automatically or show device addresses. If discovery is unavailable, enter the exact advertised name in the manual field and tap **Connect Bluetooth**. BLE requests Nearby devices when first used on Android 12+, or Location permission for BLE scanning on Android 10–11. Denying permission leaves BLE disconnected. After you tap Connect for TCP or BLE, Android keeps the read-only session running when you switch apps and shows an ongoing monitoring notification. If BLE disconnects or its status stream goes stale for five seconds, Android retries the selected advertised name up to five times with increasing delays, then leaves **Reconnect to selected grill** available at the top of the dashboard. Tap that action to reconnect. If notification permission is denied on Android 13+, Android still lists the foreground service in its Active apps/Task Manager panel, but not in the notification drawer. If Android recreates the Activity in the same boot, Open-Akorn closes the old Activity-owned link and reconnects the previously live read-only session. If Android ends the app process, reopening Open-Akorn also attempts to restore that session after a live reading had been received. Tap **Disconnect** to clear auto-resume; rebooting the phone requires an explicit reconnect. No MAC is saved. Use one grill connection at a time. Live cook sessions are retained locally on this device, up to 8 sessions with samples about once per minute; **View local sessions** opens their graphs, **Export CSV** writes only after you choose a document destination, and **Clear history** deletes the archive. Simulation is excluded. The timer is a local reminder only: it does not set or read the grill's built-in timer or receive the controller's pause alert. Starting a local timer may request notification permission on Android 13+. If allowed, an inexact local alert may fire; Android may delay it, and reboot or force-stop can cancel it. It is only a convenience reminder, not a safety alarm.

Choose the displayed unit with **Dashboard unit**. Android saves the choice against each saved grill's stable local profile ID; existing endpoint-keyed choices migrate when a profile is loaded or connected. Unsaved grills use a hashed transport/endpoint key. The PWA selector saves persistently for this gateway origin in browser storage. This only changes how readings, reported targets and alerts are displayed. When the selected unit matches the controller's native unit, live values retain the reported integer; alternate-unit display converts from Celsius. Graphs, session records, CSV and Home Assistant remain Celsius. The current controller-reported native unit remains visible; if it changes to Fahrenheit, the label changes even when the dashboard stays in Celsius. This setting does not change the grill.

**Probe target alerts** are optional; enable them on the dashboard and allow Android notifications. An alert happens once per probe per connection when fresh readings cross the target currently reported by the controller. Android's read-only foreground monitoring service must remain active; simulation, stale data and a first reading already above target do not trigger. The PWA still requires its page to remain visible. These are convenience notices, not food-safety guidance; check food with an independent thermometer.

**Chamber drift notices** are staged but live alerts remain disabled until physical protocol validation. You can prepare high/low thresholds in Celsius, a dwell (30–3600 seconds) and rearm hysteresis. Once the cold-grill gate validates telemetry, the app will require distinct live samples no more than five seconds apart and alert once until readings return through the hysteresis band. Simulation and stale/disconnected readings are ignored. Use **Send test notification** to check OS/browser notification delivery independently of grill data.

For support, Android's **Share connection diagnostics** or the PWA's **Copy sanitised diagnostics** reports version/schema, transport/profile category, last-seen age/time, native unit, valid/rejected frame and reconnect counts, last error code, protocol profile and its uncertainty. It excludes grill IPs, Bluetooth names and raw frames. Review the text before choosing an external share target.

## Capture one official-app pairing attempt

Open-Akorn cannot read another Android app's Bluetooth traffic. Before entering the controller's one-time code in Char-Griller, follow [the private HCI snoop capture procedure](legacy-app-pairing-capture.md). Android's bug report can include both the code (the supplied APK logs it) and unrelated phone data: keep the raw report and extracted HCI log on this computer outside the repository. The guide's `scripts/summarize_btsnoop.py` command reports packet and GATT operation metadata while omitting payload values and device addresses. Perform one attempt, stop if the app asks for a Wi-Fi password, and share only a reviewed sanitized summary. Do not send the code or raw report here.

To save a grill on this device, enter its private Wi-Fi IP or Bluetooth advertised name, tap **Save this Wi-Fi setup** or **Save this Bluetooth setup**, and give it a label. **Saved grills** loads the selected details into the connection form; tap the matching **Connect** button to switch. Selecting a profile never connects by itself, and connecting closes the current session first. Up to 12 profiles are stored locally; they do not transfer to another device or survive uninstall. The app does not store Bluetooth addresses. Phone/tablet profile UI, discovery, install flow, permissions and performance have not yet been checked on target devices.

To build the latest PR source locally, install JDK 17+ and Android SDK Platform 36, accept that platform's SDK licence in the SDK Manager, then build and run fixture tests. If Gradle reports a missing SDK, set `ANDROID_HOME` or `ANDROID_SDK_ROOT` to the SDK installation and install the platform/build-tools versions required by the Android Gradle Plugin. Until the local SDK is installed, use hosted PR CI for Android build validation.

For repeat installs that preserve app data, use the same owner-managed signing keystore for every owner build. Create it once outside the repository (macOS/Linux example; `keytool` prompts for the passwords and certificate identity):

```sh
mkdir -p "$HOME/.config/open-akorn"
chmod 700 "$HOME/.config/open-akorn"
keytool -genkeypair -v \
  -keystore "$HOME/.config/open-akorn/owner-debug.jks" -storetype JKS \
  -alias open-akorn-debug -keyalg RSA -keysize 2048 -validity 10000
chmod 600 "$HOME/.config/open-akorn/owner-debug.jks"
```

Back up the keystore securely; losing it prevents future in-place updates. To build locally, install JDK 17+ and Android SDK Platform 36, then run `scripts/build-owner-debug.sh`. It asks for the keystore path, alias and passwords interactively, hides password input, and passes them to Gradle only for that build. Do not put passwords in shell history or commit them. The equivalent Gradle inputs are `OPEN_AKORN_DEBUG_STORE_FILE`, `OPEN_AKORN_DEBUG_STORE_PASSWORD`, `OPEN_AKORN_DEBUG_KEY_ALIAS` and `OPEN_AKORN_DEBUG_KEY_PASSWORD`; Gradle requires all four or none.

When no owner key is configured, Gradle and GitHub CI use per-machine or ephemeral debug keys. No stable key is configured in this project or GitHub. Moving from the current CI preview to the owner-signed build may require one uninstall, which erases app-private sessions and preferences. After that one-time migration, use the same keystore for future builds to permit in-place updates. CI artifacts remain ephemeral unless an owner deliberately configures protected CI secrets.

```sh
cd android
./gradlew testDebugUnitTest assembleDebug
```

The debug-signed APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Use **Try demo** first after installing on an owner-controlled phone or tablet. The app keeps the selected TCP or BLE read-only session active in the background when its foreground notification service starts successfully. If BLE drops, it makes up to five read-only reconnect attempts; if they fail, tap **Reconnect to selected grill**. After Android process death, reopening resumes only a previously live session; tap **Disconnect** to clear that resume intent. It permits one direct TCP or BLE session at a time. TCP retries a lost/stale read-only session while the app remains foregrounded. For actual grill testing, continue only with the cold-grill procedure below and the factory controller unchanged.

## 3. Try the existing Wi-Fi connection first

Power the cold controller on. Record model and firmware if visible. If already connected to home Wi-Fi, find its address in your own router's connected devices list. Close the original app; only one TCP client is reportedly supported. Do not scan the subnet or change router settings.

```sh
python3 monitor.py --ip 192.168.1.50
```

Replace the example IP with the actual private address. Open the same browser URL. The monitor accepts the APK-derived 20-byte profile only; the community 16-byte candidate is rejected while its native unit and status meanings are unknown. If connection fails or values differ from the controller, stop and record what happened. Do not guess alternate frame sizes or issue commands.

For a live gateway without MQTT, the PWA shows **Saved grills** after it receives status from the gateway. Profiles (up to 12) are kept only in this browser's local storage; they contain a label and either a private IPv4 address or exact `Akorn-*` advertised name. Saving or selecting only fills the form. Tap **Connect to selected grill** to switch the single read-only gateway session; the old transport stops and its readings clear before the new selection starts. This is same-origin localhost only and does not add an inbound network listener. It is hidden in demo and MQTT modes. Forgetting a profile removes the browser bookmark but does not disconnect an already-active gateway target. Do not use the PWA switcher while an MQTT device entity is attached; restart the gateway with the intended target instead.

When BLE is selected during a live Wi-Fi monitoring session, **Find nearby Bluetooth grills** performs a five-second scan through the local gateway and returns matching `Akorn-*` advertised names only. Scanning is paused while monitoring over Bluetooth; switch back to Wi-Fi before discovering names. Scan and profile-switch requests are serialized so the active read-only session cannot change during discovery. Scanning does not connect, pair, save a profile or retain device addresses. Selecting a result only fills the endpoint field; saving or connecting remains a separate explicit action. Install the optional `bleak` package in the gateway's Python environment first (`python3 -m pip install bleak`; on Windows use `py -3 -m pip install bleak`). Discovery requires a live gateway with profile switching enabled and a working Bluetooth adapter.

## 4. Bluetooth fallback

If Wi-Fi is unavailable, use Bluetooth on the laptop. Install the optional dependency into a virtual environment:

```sh
python3 -m venv .venv
```

Activate it (macOS/Linux: run `source .venv/bin/activate`; Windows PowerShell: run `.\.venv\Scripts\Activate.ps1`, or use `.\.venv\Scripts\python.exe` directly). Then:

```sh
python3 -m pip install bleak
python3 -c "import asyncio; from bleak import BleakScanner; print(asyncio.run(BleakScanner.discover(timeout=8)))"
```

On Windows, use `py -3` in place of `python3`. This calls Bleak's documented async scanner API ([Bleak scanner documentation](https://bleak.readthedocs.io/en/stable/api/scanner.html)). BLE support depends on the computer's adapter and OS; current Tier 1 support is Linux with BlueZ 5.55+, macOS 10.15+, and Windows 11 ([Bleak platform support](https://bleak.readthedocs.io/en/stable/)). Find the exact `Akorn-*` advertisement name in the output; keep device addresses private. If scanning fails, stop and use the OS Bluetooth settings or a BLE scanner. Do not pair with unknown devices or enter network credentials. Grant normal Bluetooth permissions if prompted.

```sh
python3 monitor.py --ble-name 'Akorn-EXACT-NAME'
```

Replace the example with the exact name observed. This subscribes to status notifications or indications only; it does not provision or send grill commands. The Python monitor retries the exact named read-only subscription after disconnection; stop the process with Ctrl+C to cancel retries. No physical Python BLE session has been verified.

## 5. Cold-grill checklist and results

Use this checklist with the full procedure in [bench.md](bench.md). Keep the grill cold and the factory controller unchanged. Stop at any mismatch; do not add fuel or ignite.

- [ ] On the owner phone/tablet, install the current APK and run **Try demo**; check portrait/landscape, larger text and navigation on the target Android version. Open the temperature graph and confirm the Celsius axis fits the visible pit/probe readings and targets, disconnected probes stay absent, and narrow screens do not clip it. Record any crash, overflow or unusable control.
- [ ] Use **Send test notification** and verify OS delivery after granting permission. This tests notification delivery only; live chamber alerts remain gated on validated telemetry.
- [ ] Save two local grill profiles if available. Set a different dashboard unit for each; switch profiles, close/reopen the app and verify each choice persists. Check that native-unit reporting is labelled separately and that display-unit changes do not alter controller settings.
- [ ] On the owner phone, connect over BLE, switch to another app for at least five minutes, then return and confirm readings/last-seen continue updating and the ongoing notification is present. Force-stop Open-Akorn, relaunch it on the same boot, and confirm a previously live session attempts to resume automatically. If the connection is still disconnected after its retry attempts, use **Reconnect to selected grill** near the top of the dashboard; you should not need to scroll to the setup panel. Verify **Disconnect** prevents automatic resume; after a phone reboot, reconnect manually. Record notification permission and any Samsung battery-management behavior. These checks require the actual phone; emulator/CI cannot replace them.
- [ ] Optional Activity-recreation check: temporarily enable Android Developer options → **Don't keep activities**, connect over BLE, switch to Settings, then return to Open-Akorn. Confirm the old link closes and the screen reconnects without manually tapping **Reconnect**. Turn **Don't keep activities** off afterward. This verifies same-process Activity restoration on the target phone.
- [ ] On a foldable phone, keep a read-only session connected while folding/unfolding and rotating the device. Confirm the app stays open, the ongoing notification remains, readings/age continue updating and the layout remains usable. This checks real device behavior; the manifest/source regression alone does not prove it.
- [ ] On an Android 10 / 2 GB device if available, repeat the demo and reconnect flow; note cold-start time, memory pressure, disconnect/reconnect behavior and any app termination. Do not infer this from emulator or CI results.
- [ ] Record model, firmware, Android version, phone/tablet model, and test commit; keep identifiers private.
- [ ] Start with **Try demo**, confirm SIMULATION is clear, and verify both Celsius and disconnected-probe display.
- [ ] Choose one transport (TCP or BLE); close the official app and other monitor clients first.
- [ ] Compare 30+ consecutive pit/probe readings and targets with the panel. Change a target on the physical controller only and check the reported value follows.
- [ ] Compare the controller's displayed native unit with Open-Akorn's reported native-unit label and Celsius dashboard. Without changing any unit via software, observe whether ordinary controller off/on or cold reconnect changes native units; record only cold observations and do not reset firmware.
- [ ] Unplug a probe only while cold; confirm its reading becomes unavailable. Check natural alarm/fan status only; do not provoke a fault.
- [ ] Stop the monitor or disconnect the link; confirm readings clear. Reconnect manually and record startup/reconnect behavior.
- [ ] Confirm the factory controller remains usable and unchanged. Do not proceed past any disagreement.
- [ ] For PWA checks, stop the local gateway and confirm temperatures disappear. Test offline app-shell startup separately; the PWA on a laptop only serves that laptop.

Copy the table into a private note and share only sanitised observations. Keep MAC/serial/IP, SSID, passwords and raw private captures out of public reports.

| Check | Observed / pass / fail |
|---|---|
| Owner phone/tablet model, Android version and available RAM | |
| Demo, graph scale, orientation, larger text and notification test | |
| Saved-profile unit persistence across switch/reopen | |
| Android cold start, memory and reconnect observations | |
| Exact model and firmware if visible | |
| Test commit and Python version | |
| TCP or BLE | |
| 30+ consecutive samples match panel | |
| Controller native unit vs app label | |
| Probe 1 and 2 current/target match | |
| Unplugged probes reported unavailable | |
| Physical target change follows telemetry | |
| Network loss hides readings | |
| Cold power cycle/reconnect | |
| Offline LAN operation | |
| Original controller unchanged | |
| Errors / discrepancies | |

For a single current reading, open http://127.0.0.1:8080/api/status. The raw_hex field is status telemetry; share only sanitised status samples after reviewing them. No raw HCI or network captures in Git. Do not treat the dashboard as safety guidance. No controls are enabled.

The dashboard is an installable PWA on supported browsers. On the same computer, start a demo monitor with `python3 monitor.py --demo --port 18080` (on Windows use `py -3 monitor.py --demo --port 18080`), then open `http://127.0.0.1:18080/` and choose **Install app** in the page or Chrome's install icon. Launch **Open-Akorn Local Monitor** from the installed-app list. Chrome associates the installed app with its origin and port, so use the same port when reopening it. Verify the demo appears, stop the monitor and confirm readings clear to blank/unknown, then restart it on the same port and confirm fresh demo readings return. The service worker caches the app shell only. If the local gateway is unreachable, current temperatures disappear rather than showing old values. The monitor binds to `127.0.0.1`, so the PWA works on the same computer only; private-network phone/tablet access requires a separately approved authenticated HTTPS design.

## 6. Stop

Ctrl+C closes the monitor. Confirm the original controller remains usable. If the controller is not provisioned and BLE-only fails, stop and report the result; provisioning is a separate owner-approved operation, not part of this test.
