# Research and protocol evidence — 2026-11-26 AWST

## Wi-Fi provisioning follow-up

Current provisioning research and the gated future flow are documented in [wifi-provisioning-research.md](wifi-provisioning-research.md). Partial static inspection now traces the supplied APK's scan/select/password UI through its local transport writer and GATT result callbacks; this does not reveal a validated frame contract or prove owner-firmware acceptance. The community packet sequence and Opulinks QuickDev guide remain reported references, not AKORN hardware validation; no credential-write path is implemented or invoked.

## Android APK static follow-up — 2026-12-01

The owner re-supplied the private Char-Griller 2.0.8 APK. Its SHA-256 matches the earlier static-review record. Android metadata reports package `com.jdkj.grill`, version 2.0.8/code 208, min SDK 24 and target SDK 34. A full-DEX API-reference scan confirms app-owned TCP `Socket`, UDP `DatagramSocket`, and BLE GATT call sites. It also identifies activity references for Wi-Fi/BLE connection, target, timer, power, session graph/list and settings. Partial JADX inspection further traces BLE challenge and Wi-Fi scan/select/password UI flows into local transport helpers, but does not establish accepted firmware behavior or validated payload semantics. No app-owned HTTP/HTTPS call site or Char-Griller API hostname literal was identified. The APK does bundle Tencent Bugly HTTP/trace code and Bugly endpoint literals; static inspection found no application call to `CrashReport.initCrashReport` and no Bugly initialization provider in the merged manifest. This suggests packaged third-party reporting code but does not establish whether it runs or transmits data. Thus the finding is specifically “no app-owned vendor API client found,” not “the APK contains no HTTP code or has no network activity.” Codex did not install or launch the APK in an emulator; the owner reports using the app on a Samsung phone and supplied sanitized diagnostics reviewed privately. The JADX pass was partial and had errors; reflection/data-flow coverage, authenticity, server dependence and live service reachability remain unresolved. No APK, decoded output, secrets or raw private traffic are stored in this repository.

## Repeat printable endpoint-string scan — 2026-12-09

The two owner-supplied 2.0.8 APK copies were re-hashed and matched at SHA-256 `bc5983764a8802927a3d7f13b9b2c2c821b4ddb72e4df38babccd93fd1bdb4d`. A dependency-free scan of printable HTTP(S)-URL-like byte strings in both DEX files found eight literals: three with Bugly hostnames and five with other hostnames; none explicitly named Char-Griller. This heuristic does not associate a string with a call site or prove any hostname is contacted. It cannot rule out split/obfuscated strings, runtime configuration, native code or third-party telemetry. The owner reports reaching the official app's controller matching-code prompt, but has not yet made a logged attempt. No evidence-backed vendor endpoint schema or server emulator is established.

## Third-party OEM-cloud lead — 2026-12-09

A separate [Home Assistant Prime Polaris integration research note](https://github.com/kingchddg901/ha-prime-polaris/blob/main/docs/api.md) reports decompilation and live testing for a Pit Boss `pb1000d3` / A10 controller, then speculates that some other grill brands may share that cloud. It is not evidence that the Char-Griller Auto-Kamado or the supplied `com.jdkj.grill` APK uses that service. A targeted byte search of both DEX members in the supplied APK (SHA-256 above) found no `prime-polaris` or `grillirG` string. This negative literal check does not rule out dynamic/obfuscated endpoints or third-party telemetry; it does not justify calling or emulating the service. No vendor endpoint request, DNS/TLS redirection, token use, or server impersonation was performed. Current evidence still supports direct local monitoring; any server dependency remains unverified.

## Emulator readiness recheck — 2026-12-09

OpenJDK 21 and the Homebrew Android SDK command-line manager are installed, but the default `/usr/bin/java` remains the macOS runtime stub. The configured Android SDK root has no installed packages; no `adb`, emulator executable, AVD or system image was found. A read-only package-catalog query confirms available Android Emulator and Platform-Tools packages and ARM64 Google APIs images for Android 34–36. No SDK package was installed and no Android SDK license was accepted.

An isolated AVD could add evidence about APK startup, visible navigation/settings, permission prompts, Logcat messages and whether the app attempts Internet connections without a grill. It cannot verify Auto-Kamado GATT pairing, Wi-Fi provisioning acceptance, controller acknowledgements, physical display agreement or actuator safety. Runtime network observations must not involve DNS redirection, TLS interception, trust-store changes, credential replay or APK modification. The existing DEX scan still finds no app-owned Char-Griller HTTP client/call site or named Char-Griller host, but this static result does not prove that the app has no server dependency.

Dynamic emulator review remains pending owner-specific authorization to download/install SDK packages and accept the Android SDK license. No emulator execution is claimed.

## Recovered implementation

- Original community announcement: https://www.reddit.com/r/smoking/comments/1tbh4jz/chargriller_gravity_980_app/ — author reports local BLE bootstrap, telemetry, web graphs, logging and alarms. Another contributor asked to adapt for AKORN; author agreed. Original https://github.com/cg980app/cg980app returned HTTP 404.
- Surviving copy: https://github.com/grzbiet/cg980app/tree/2236faf93f3d2b0663764a0379131d97aef77c2e (GitHub repository search and pinned commit retrieved directly). Upstream README, protocol, config, app, BLE, monitor and web modules inspected. LICENSE is MIT, copyright 2026 Kennedy Projects. This POC uses protocol facts and independently authored code; no upstream code or proprietary app content is redistributed.
- Upstream protocol: https://github.com/grzbiet/cg980app/blob/2236faf93f3d2b0663764a0379131d97aef77c2e/protocol.md — reports live testing of both models, BLE-only operation, Wi-Fi onboarding, direct TCP monitoring, chamber/food target changes, AKORN fan mode/speed, alarm silencing and distinct model behaviour. Not independently hardware-verified.
- Upstream implementation review: config defaults to all network interfaces, web.py accepts command POSTs, no authentication check observed in the inspected command handler. Do not expose it to internet or use controls without supervision. Its protocol docs and __init__/constants disagree about 16 vs 20 bytes; monitor.py uses stream boundary heuristics. Open-Akorn starts with explicit frame length and stops/reconnects on malformed data.
- Older Home Assistant thread https://www.reddit.com/r/homeassistant/comments/qm7s7i/ was cited earlier but could not be re-fetched in this investigation; do not rely on it as independent evidence. Public searches for the original project/forks were unsuccessful until GitHub repository search with fork:true.

## APK: independent static evidence

User-provided Char-Griller_2.0.8_APKPure.apk, SHA-256 bc5983764a8802927a3d7f13b9b2c2c821b4ddb72e4df38babccd93fd1bdb4d. Origin/signing authenticity not independently verified. ZIP inspection found classes.dex and classes2.dex. No installation or execution. No APK or decompiled source published. JADX/APKTool and Java were unavailable during the initial inspection. The 9 Dec emulator-readiness recheck found OpenJDK 21 and `sdkmanager`, but no installed SDK packages, platform-tools, emulator or system image. The initial lightweight DEX string-table/method scanner located these facts and a later isolated Androguard pass is recorded below:

- classes.dex defines application classes under com.jdkj.grill.
- com.jdkj.grill.impl.b static initialiser references UUIDs 0000aaaa-0000-1000-8000-00805f9b34fb, 0000bbb0-0000-1000-8000-00805f9b34fb, 0000bbb1-0000-1000-8000-00805f9b34fb; upstream independently assigns service, write and notify roles respectively.
- com.jdkj.grill.c.a.c.j references Socket.connect, getOutputStream and getInputStream. Nested c$b.run reads and c$c.run writes; c$d.run references sendUrgentData. This confirms a TCP client, but not its target port directly.
- com.jdkj.grill.c.b.b.m references DatagramSocket constructor and literal 3333; nested b$c.run references literal 3333 and DatagramSocket.send. b.g receives datagrams and inspects source address and port. UDP 3333 is therefore also an APK-evidenced lead (likely discovery; payload and purpose still need verification). TCP 3333 is community-evidenced.
- com.jdkj.grill.netstrap contains Wi-Fi MAC, scan, connect and data framing references including com.netlinkc.opl1000.WiFiMac. Strong lead for Opulinks OPL-series chipset; actual board revision not confirmed.
- com.jdkj.grill.ui.ConnectBleActivity, ConnectWifiActivity, SetTempActivity, SetTempWZDActivity and SettingWZDFragment are analysis targets. Local DeviceBeanDao includes Wi-Fi metadata and a password field: do not export that database.
- This is reference-level static analysis, not a complete decompilation or proof of control flow.

## Wire facts / hypotheses

The older community offset interpretation below conflicts with the user-supplied Char-Griller 2.0.8 parser for the 20-byte AKORN profile. A deeper parser-to-UI static trace now places packed native-unit/controller status at bytes 14–15, fan setting at 16–17, and the timer at 4–5. The APK UI maps the status word's tens digit to `ErH`, `ErP`, or `ErF`; Open-Akorn exposes that label only as a reported controller message code. Its meaning and physical/model applicability are unknown. Alarm stays unknown. Preserve the community interpretation below as reported evidence only; it is not auto-detected or used by the 20-byte decoder. Physical Auto-Kamado comparison is still required. See [status-contract.md](status-contract.md) and [comparative-repository-audit-2026-12-01.md](comparative-repository-audit-2026-12-01.md).

Community specification reports BLE advertisements Akorn-*, Gravity980-* or BLEWIFI APP. Status notification has 4-byte framing followed by 16 or 20 bytes of telemetry. TCP port 3333 streams raw telemetry without client payload, generally one client at a time. Frame length 20 is the reported AKORN variant; old Gravity firmware may use 16. Confirm against physical unit. Each temperature field is unsigned big-endian Fahrenheit. Offset map (zero-based):
- 0 current pit, 2 pit target, 6 current meat 1, 8 meat 1 target, 10 current meat 2, 12 meat 2 target (each two bytes).
- Current sentinel 1000 = disconnected; target sentinel 4096 = unset. Bytes 4 and 5 are alarm (0 active, 16 silent) and reserved zero. 
- Community-reported AKORN bytes 16 and 17: mode (16 auto, 0 manual) and speed (0–100 meaningful in manual); bytes 18–19 unknown. This conflicts with the APK-derived fan/status offsets above and remains unverified. Byte 14 is not reliable actual fan state on AKORN, byte 15 does not imply a door sensor.
- Reported control: device-specific target changes, fan and silence. Timer/power have different framing; upstream reports incorrectly formed messages causing error and loss of Wi-Fi. Keep ALL command generation absent from current POC. Do not infer fan auto means fan physically spinning.
- Explicit validation rejects unexpected lengths, header, fan mode and implausible raw temperatures. Range is a conservative research assumption, NOT a certified safety limit. No checksum established; misalignment may still yield plausible bytes. Hardware tests must compare against panel; no automatic resynchronisation/fallback or control.

## Additional references

- Official US shutdown, AU/NZ support described as temporary: https://www.chargriller.com/blogs/tips-and-care/how-to-install-the-char-griller-app . Current AU backend health not tested.
- Official AKORN error guide (probe, overheat, fan, supply errors): https://www.chargriller.com/blogs/tips-and-care/guide-to-akorn-auto-kamado-error-codes .
- AU product: https://chargrilleraustralia.com.au/products/akorn-auto-kamado-charcoal-grill/ ; AU app instructions: https://chargrilleraustralia.com.au/how-to-use-char-griller-app/ .
- Gravity FCC documentation (not necessarily AKORN): https://fccid.io/2AYE4CGG9800102021A/Test-Report/WIFI-report-5049012 .
- Candidate chipset SDK and BLE provisioning docs: https://github.com/Opulinks-Tech/QuickDev-Framework and https://opulinks-tech.github.io/QuickDev-Framework-User-Guide/application-guide/wifi_provision_via_ble.html . Compare firmware framing, do not assume compatibility.
- Replacement hardware fallback: https://github.com/mantellian/chargriller-980-controller (Gravity 980 ESP32 WIP; does not prove AKORN sensor compatibility).
- Similar local-first projects, architecture references only: https://github.com/kalub92/OpenSpark , https://github.com/dipseth/masterbuilt_smoker_connect , https://github.com/rellerton/kamado-joe-ha .
- Android APK extraction: https://developer.android.com/tools/adb ; JADX: https://github.com/skylot/jadx ; Bleak: https://github.com/hbldh/bleak ; Android Bluetooth HCI snoop and Wireshark can corroborate static findings on owner-controlled hardware. Use actual device PIN if required, not bypassing device authentication. No need to patch vendor cloud login.

## Exact controller revision identification — 2026-12-09

The owner reports that the controller's rear label shows only an alphanumeric identifier, with no visible firmware/build field. Keep that identifier private and do not treat it as a model or firmware version. Char-Griller's [900839 replacement controller assembly listing](https://www.chargriller.com/products/900839-controller-assembly-auto-kamado) says the part is for AKORN Auto-Kamado grills, but does not identify the board revision installed in this owner's grill. Exact firmware/build identification therefore remains an open physical-validation prerequisite.
