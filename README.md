# Open-Akorn

Experimental, local-first companion for the Char-Griller AKORN Auto-Kamado. Preserve the original controller, sensors and safety mechanisms. No account, cloud service or hardware modification is required by this POC.

## Run the simulator (Python 3.11+; standard library only)
```sh
python3 monitor.py --demo
```
Open http://127.0.0.1:8080 on the same computer. The demo uses a shared synthetic fixture, not a physical grill. The responsive page is an installable PWA on supported browsers. Its service worker caches only the app shell; current telemetry always comes from the local gateway and disappears when the gateway is offline.

To explore other PWA states, pass simulated Celsius values and conditions on the command line. For example:

```sh
python3 monitor.py --demo --demo-pit-c 110 --demo-pit-target-c 121.1 \
  --demo-probe1-c 21 --demo-probe1-target-c 35.6 \
  --demo-disconnect-probe 2 --demo-alarm
```

Use `--demo-connection-failure` to start with no telemetry, or `--demo-disconnect-after 20` to simulate a connection loss after about 20 seconds. These options only alter synthetic local data; they never connect to or command a grill. Omit them to use the shared default fixture.

## Android phone and tablet preview

The native Kotlin app supports Android 10/API 29 and newer. It has a shared-fixture demo with a local configuration dialog for temperatures, native unit, disconnected probes, alarm and connection failure, plus simulated fan, controller timer and status values. It also supports explicit read-only TCP and Bluetooth connections. Android can save up to 12 locally named connection profiles; selecting a profile loads its details but never connects automatically, and connecting replaces the current session. Profiles are not backed up and do not store Bluetooth addresses. The app does not embed Python, use a WebView, scan Wi-Fi networks, or send controller commands. After an owner explicitly connects over TCP or BLE, a connected-device foreground service keeps that read-only session active while the app is backgrounded and shows an ongoing notification. If Android ends the app process, Open-Akorn attempts to resume the last live read-only session when opened again; tapping **Disconnect** clears that resume intent. This does not resume after a device restart. TCP accepts a manually entered private IPv4 address. BLE requires the exact observed `Akorn-*` name and subscribes only to status notifications or indications.

Install a JDK 17 or newer and Android SDK Platform 36, and accept the SDK license in the SDK Manager. Build and run the Android unit tests with:

```sh
cd android
./gradlew testDebugUnitTest assembleDebug
```

The debug-signed APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. It is intended for local testing, not release distribution. Background retention relies on Android's foreground-service policy and may still be affected by process termination, force-stop, reboot, notification settings or device-specific battery management. It has not been validated on the Samsung Flip 7 or a physical grill. Its local cook-timer notification is separate from grill monitoring and can be delayed or cancelled by Android; it is not a safety alarm.

The PWA runs on loopback and is available only on the computer running the gateway. Phone/tablet access to a gateway on another device requires a separately approved authenticated HTTPS setup; it is not enabled.

The dashboard also has a local cook timer, a bounded current-session temperature graph, local cook-session history and Android saved grill profiles. Both apps retain up to 8 sessions with at most 720 samples per session, recorded about once per minute; simulation data is excluded and history can be cleared in the UI. Android stores history in app-private preferences; the PWA stores it in browser local storage on that device. Neither stores a grill address or name in session history. Profiles store a name plus the selected private IPv4 address or advertised Bluetooth name on that device only; loading a profile never connects automatically, and connecting closes the current session first. The PWA can store up to 12 browser-local profiles and explicitly switch its loopback gateway between private IPv4 or named BLE targets, one at a time. With the optional `bleak` dependency and a live Wi-Fi monitoring session, the PWA can scan for matching nearby `Akorn-*` names for five seconds; it returns names only and selecting one fills the form without connecting. Scanning and profile switches are serialized, and discovery pauses while the active monitoring transport is Bluetooth. Switching is unavailable in demo and MQTT modes; the browser profile API is same-origin only and never exposes target endpoints through status diagnostics. Timers and graphs do not send grill commands. Android can request permission for an inexact device-local timer notification; Android may delay it, and reboot or force-stop can cancel it. The PWA can request browser notification permission, but its page timer can be delayed or missed when the page is suspended or closed. Neither alert is a safety alarm. Open-Akorn does not change pit/probe targets; target changes remain behind the physical acceptance and separate authorization gate.

Dashboard readings, reported targets and alerts can display Celsius or Fahrenheit. Android remembers this choice by stable saved-grill profile ID, migrating older endpoint preferences when a profile is loaded or connected; unsaved connections remain keyed locally by transport and endpoint. The PWA persists it per local gateway origin on that browser. Graphs, archived history, CSV and Home Assistant remain Celsius. The controller's currently reported native unit stays visible, so a return to Fahrenheit is apparent even when the dashboard is set to Celsius. This is a display preference only and never changes the controller. High/low chamber thresholds, dwell and hysteresis can be configured, but live notices are locked until physical protocol validation; the test notification works independently. These notices are not safety alarms.

Use **Share connection diagnostics** on Android or **Copy sanitised diagnostics** in the PWA to share only the Android app version or PWA schema, transport, freshness and reported unit. Grill IP addresses, Bluetooth names and raw telemetry are excluded.

## Optional BLE status monitor
The separately sourced BLE path needs the optional [Bleak](https://bleak.readthedocs.io/) package. On the same computer, install it with `python -m pip install bleak`, then select the exact advertised name observed on your own already-provisioned controller:
```sh
python monitor.py --ble-name 'Akorn-EXACT-NAME'
```
Before subscribing, the monitor requires the expected `0xAAAA` service to contain the `0xBBB1` status characteristic with a notify/indicate capability. It passes that exact characteristic to Bleak, avoiding an ambiguous characteristic-only lookup. The fixed 24-byte wrapper is reassembled across callback chunks; readings are published only after a complete wrapper and strict payload decode. A bad header or disputed/unknown unit clears pending bytes, with no byte-scanning or guessed resynchronisation. This UUID relationship comes from the cited protocol research; physical firmware compatibility and panel-correlated payload interpretation remain unverified. The path does not provision, pair by PIN, or send controller commands. If the service, characteristic, or status payload differs, the dashboard stays disconnected. The Python Bleak client is mock-tested; the owner has reported a live Android BLE status session, but that does not validate the Python client or the decoded values against the controller panel.

## Cold-grill hardware experiment

Start with the [owner quick-start guide](docs/owner-quickstart.md) for installation, demo, Wi-Fi/BLE and a private acceptance checklist. See the [Deep Research report and pinned upstream comparison](docs/deep-research-report-2026-11-26.md).
Follow [the bench procedure](docs/bench.md). For your own already-provisioned device, close the original app, use the known private LAN IP, and run:
```sh
python monitor.py --ip 192.168.1.50
```
Replace the example address with the grill's real address. The live decoder currently accepts only the APK-derived 20-byte profile. The 16-byte community candidate is rejected because its native unit and status meanings are unresolved. Stop if readings disagree with the panel. Never port-forward the grill or dashboard.

The Python TCP and BLE adapters retry the selected read-only connection after a disconnect. Android TCP retries after a missing/stale frame or disconnect. Android BLE makes up to five read-only reconnect attempts with 1/2/4/8/16-second delays after a disconnect or status timeout while foreground monitoring remains active; explicit disconnects, permission/protocol failures and process death do not start retries. The owner must manually reconnect after retry exhaustion; after process death, reopening the app resumes only a previously live session unless **Disconnect** was tapped. Reconnects never replay commands because V1 exposes no controller writes. Loopback simulator tests exercise fragmented/coalesced frames and reconnection; this remains synthetic transport evidence, and Android reconnect behavior still needs on-phone validation.

```sh
python3 -m unittest discover -s tests -v
node --test tests/pwa-sw.test.mjs
(cd android && ./gradlew testDebugUnitTest assembleDebug)
```

See [legacy feature parity and local-server feasibility](docs/legacy-app-parity.md), [local gateway options](docs/gateway-options.md), [future target-control safety requirements](docs/target-control-safety.md), [Wi-Fi provisioning research](docs/wifi-provisioning-research.md), [research and source provenance](docs/research.md), [roadmap](docs/roadmap.md) and [agent instructions](AGENTS.md). A surviving community implementation, [chargrillerd](https://github.com/grzbiet/cg980app/tree/2236faf93f3d2b0663764a0379131d97aef77c2e), already reports Auto AKORN support; use its documented protocol as evidence rather than reinventing it.

For operating-system setup and common connection problems, see [install and troubleshooting](docs/install-troubleshooting.md).

## Optional Home Assistant MQTT bridge

[`ha_mqtt.py`](docs/ha-mqtt.md) builds read-only Home Assistant discovery and availability messages for normalized Celsius current/target temperatures, reading age and last-seen time. Fresh readings can also report the APK-derived fan-mode mapping, which has not been validated on physical hardware. The alarm entity stays unavailable because the current decoder leaves alarm status unknown. `monitor.py --mqtt-host ...` publishes to an operator-selected local MQTT broker using the optional `requirements-ha.txt` dependency. It has no subscriptions or command topics. State messages are non-retained; retained availability clears stale/disconnected values. Simulation publishes no entity states. Broker smoke used synthetic telemetry; no real Home Assistant entity registry or grill test has occurred. See [setup and evidence limits](docs/ha-mqtt.md).

**Not a safety controller.** No command API, remote fan control, provisioning, unattended fire operation or automatic deployment in this POC. Physical compatibility is unverified. No APK or decompiled source is included.
