# Normalised telemetry contract

Version 2 is the shared meaning of a status sample across the Python gateway, Android app, PWA and optional MQTT adapter. The PWA consumes `/api/status`; it does not decode grill frames. Android uses the same normalized Celsius readings while it owns a direct connection.

```json
{
  "schema_version": 2,
  "model": "akorn-auto",
  "source": "tcp",
  "demo": false,
  "state": "live",
  "age_seconds": 0.2,
  "last_seen_at": "2026-12-01T07:00:00Z",
  "reading": {
    "pit": {"current_f": 105, "current_c": 40.6, "target_f": 225, "target_c": 107.2},
    "probe1": {"current_f": 69, "current_c": 20.6, "target_f": 96, "target_c": 35.6},
    "probe2": {"current_f": null, "current_c": null, "target_f": null, "target_c": null},
    "native_unit": "fahrenheit",
    "controller_state": "on",
    "controller_error_code": null,
    "timer_raw": "1000",
    "controller_timer_minutes": null,
    "fan_raw": 4146,
    "alarm": null,
    "fan_mode": "auto",
    "fan_percent": null
  }
}
```

- `source` is `demo`, `tcp`, or `ble`; demo is always explicit and never means a grill is connected. `state` is `waiting`, `connecting`, `live`, `stale`, `disconnected`, or `unavailable`. `reading` is null unless the latest valid sample is fresh.
- `last_seen_at` is the UTC time of the latest valid sample; it remains present when stale/disconnected. `age_seconds` uses a monotonic clock and continues growing after disconnect.
- Transport diagnostics include `valid_frame_count`, `rejected_frame_count`, `reconnect_count`, `last_error_code`, and `last_rejected_frame_code`. `last_error_code` describes the current/recent transport condition and clears after a valid reading resumes. `last_rejected_frame_code` retains the latest sanitized frame-validation reason across recovery, so a later good frame does not hide why an earlier frame was rejected. It resets with a new PWA gateway profile; Android retains the field for the lifetime of its in-memory telemetry store. These are diagnostics, not controller state.
- The 20-byte AKORN layout follows static inspection of the user-supplied Char-Griller 2.0.8 APK parser and its TCP/BLE callers. The packed decimal status at bytes 14–15 reports native unit, controller state and the APK-rendered message code. Bytes 16–17 report fan setting: 0=Off, 1–149=manual percentage, and the APK's leading-`1` encoding maps to Auto (150). Bytes 4–5 are a timer minute count, with `0x1000` meaning unset; the UI does not establish running/paused semantics. These fields are APK-static-derived, not yet verified against this owner's physical Auto-Kamado. The APK was not installed or executed, its signer/backend authenticity was not established, and no physical grill sample has verified this interpretation. Fan values describe the controller's reported setting, not actual fan motion or airflow.
- Temperatures in the 20-byte profile are native Celsius or Fahrenheit according to the packed status unit flag. Both `_c` and `_f` fields are normalized equivalents, derived exactly once. Dashboard readings and alerts can be displayed in locally selected Celsius or Fahrenheit; Android stores the choice by saved-grill profile ID (migrating prior endpoint preferences), with hashed endpoint keys for unsaved grills. The PWA stores it in the current browser per gateway origin. Unknown/malformed source units fail closed. Graphs, archived session values, CSV and MQTT remain canonical Celsius. Display-unit selection never writes the controller's unit.
- Current sentinel 1000 and target sentinel 4096 map to JSON null; a measured zero remains zero. A disconnected probe is unavailable, not zero.
- The APK's alarm semantics are not established by the evidence reviewed here. `alarm` stays null and must be shown as unknown/unavailable. The fan setting and timer are exposed as reported read-only values using the static APK parser's offsets and encoding; the community interpretation remains separate evidence and is not auto-detected. The older 16-byte frame is a separate community-reported candidate whose native unit and status semantics are unresolved; Python and Android reject it with `ambiguous-status-profile` instead of interpreting the temperatures as Fahrenheit. It is not an enabled live profile.
- `fan_raw` preserves the big-endian word at bytes 16–17 even when the static APK-derived mode/percentage mapping does not recognize it. Android and PWA show an unclassified raw value with its meaning explicitly unverified instead of discarding it as plain “Unknown.” This diagnostic is not evidence of fan motion or a command value. Timer raw `0x1000` is displayed as “not set (APK-derived),” matching the static decoder's unset sentinel; timer running/paused behavior remains unknown.
- The legacy APK UI maps the status word's tens digit 1/2/3 to the literal labels `ErH`/`ErP`/`ErF`. The official [Auto-Kamado manual](https://chargrilleraustralia.com.au/wp-content/uploads/2026/03/E6480_Auto-Kamado_E_A.2_11-15-22.pdf#page=41) lists possible causes and checks for those labels: `ErH` dirty heat sensor or temperature above 750°F, `ErP` heat-sensor connection/pins/cleanliness, and `ErF` fan connection/wiring. The dashboards show this manual context alongside the reported code and state that the code alone does not diagnose its cause. The normalized code remains separate from `alarm`, which is still unknown. APK label parsing and manual applicability to the owner's exact firmware remain unverified.
- `controller_state` is reported as `on`/`off` only for understood status digit values; other values are null. It is observational only. It does not trigger any command.
- The Python API sends `Cache-Control: no-store`. The PWA service worker may cache only versioned application assets and always fetches `/api/status` from the network. It clears readings on timeout or gateway loss.
- Shared byte examples are in [`protocol-fixtures/status.csv`](../protocol-fixtures/status.csv), with per-row provenance. Every valid payload is synthetic and exists to exercise the status layout inferred from static APK inspection; none is a captured controller frame. The 16-byte candidate is community-reported and rejected, while malformed cases are synthetic-invalid. No fixture is physical-device evidence.
