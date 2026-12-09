# Roadmap

## POC
- Recovered community fork and pinned protocol; independent APK reference analysis.
- Read-only explicit-IP TCP adapter, synthetic sample, Celsius web dashboard and JSON telemetry. Standard library only; local browser only.
- Shared byte fixtures and unit-explicit normalized status contract consumed by Python, Kotlin and the PWA; tests cover valid/invalid frames, sentinels, partial/coalesced TCP frames and freshness.
- Lightweight native Android demo/read-only TCP/BLE preview and localhost installable PWA. Both are simulator-tested; physical grill and target phone/tablet acceptance remain pending.

## Next gate
1. Owner verifies the current APK on phone/tablet, including demo, save/load/forget profiles, app switching, notification behavior, process-resume, font sizing and performance. Profiles are sequential only; loading one does not connect, and concurrent grill sessions are unsupported.
2. Owner performs the cold-grill acceptance in `docs/bench.md` and `docs/owner-quickstart.md`; verify exact model/firmware, live readings, probes, stale clearing, offline behavior, BLE/TCP reconnect and panel agreement. Compare the Android preview on the actual phone/tablet. Any mismatch blocks live use.
3. Verify the optional MQTT entities in a real local Home Assistant registry if one is available. Keep the monitor as the single controller transport owner; do not add simultaneous direct clients.
4. Reassess target-write parity only after completed physical acceptance and separate explicit authorization. Keep provisioning, fan override, reset, OTA, cloud emulation and unattended fire automation out of this prototype. Preserve the factory controller.

## Prototype status
The parity implementation is code-complete for currently safe local features, pending owner-device and physical acceptance. Python gateway, shared fixtures, Android APK and PWA have local/CI checks. Physical device compatibility, owner usability, actual Android 10/11/12+ permissions, profile switching, Lenovo performance and phone-over-network access are still unverified. Simulated success is not hardware acceptance.

The optional MQTT integration now includes read-only Home Assistant alarm, fan-mode, reading-age and last-seen entities alongside the existing current/target sensors. See `docs/ha-mqtt.md` and `docs/gateway-options.md`; a real Home Assistant registry check remains pending.
