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
    "timer_raw": "1000",
    "alarm": null,
    "fan_mode": null,
    "fan_percent": null
  }
}
```

- `source` is `demo`, `tcp`, or `ble`; demo is always explicit and never means a grill is connected. `state` is `waiting`, `connecting`, `live`, `stale`, `disconnected`, or `unavailable`. `reading` is null unless the latest valid sample is fresh.
- `last_seen_at` is the UTC time of the latest valid sample; it remains present when stale/disconnected. `age_seconds` uses a monotonic clock and continues growing after disconnect.
- The 20-byte AKORN layout follows static inspection of the user-supplied Char-Griller 2.0.8 APK parser and its TCP caller. Its status word reports a native unit flag and controller state; the timer bytes are exposed as raw hex only because their encoding and running/paused semantics remain unresolved. The APK was not installed or executed, its signer/backend authenticity was not established, and no physical grill sample has verified this interpretation.
- Temperatures in the 20-byte profile are native Celsius or Fahrenheit according to the packed status unit flag. Both `_c` and `_f` fields are normalized equivalents, derived exactly once. Dashboard readings and alerts can be displayed in locally selected Celsius or Fahrenheit; Android stores the choice by saved-grill profile ID (migrating prior endpoint preferences), with hashed endpoint keys for unsaved grills. The PWA stores it in the current browser per gateway origin. Unknown/malformed source units fail closed. Graphs, archived session values, CSV and MQTT remain canonical Celsius. Display-unit selection never writes the controller's unit.
- Current sentinel 1000 and target sentinel 4096 map to JSON null; a measured zero remains zero. A disconnected probe is unavailable, not zero.
- The APK's alarm and fan semantics are not established by the evidence reviewed here. `alarm`, `fan_mode` and `fan_percent` are null and must be shown as unknown/unavailable. Do not infer them from bytes previously labelled alarm/fan by community ports. The older 16-byte frame is a separate community-reported candidate whose native unit and status semantics are unresolved; Python and Android reject it with `ambiguous-status-profile` instead of interpreting the temperatures as Fahrenheit. It is not an enabled live profile.
- `controller_state` is reported as `on`/`off` only for understood status digit values; other values are null. It is observational only. It does not trigger any command.
- The Python API sends `Cache-Control: no-store`. The PWA service worker may cache only versioned application assets and always fetches `/api/status` from the network. It clears readings on timeout or gateway loss.
- Shared byte examples are in [`protocol-fixtures/status.csv`](../protocol-fixtures/status.csv), with per-row provenance. Every valid payload is synthetic and exists to exercise the status layout inferred from static APK inspection; none is a captured controller frame. The 16-byte candidate is community-reported and rejected, while malformed cases are synthetic-invalid. No fixture is physical-device evidence.
