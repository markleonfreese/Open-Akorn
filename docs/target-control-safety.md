# Future temperature-target control requirements

## Controller Celsius actions (not implemented)

Open-Akorn's current Celsius/Fahrenheit control is a display preference only. It does not send a controller unit command. Community reports say the native controller may return to Fahrenheit after an ordinary power cycle; this remains unverified on the owner's exact firmware.

- **Restore controller to Celsius** would be a one-shot, foreground action initiated by the owner after the exact firmware command and readback are verified. Before sending anything, show the currently reported native unit, the relevant physical target values and their Celsius/Fahrenheit equivalents. Require the owner to confirm that equivalent targets will be preserved. Never run while the controller is off, stale, disconnected, in an unknown profile, or reporting malformed telemetry. Read back the unit and targets and show success or failure. Do not retry a failed write automatically.
- **Keep controller in Celsius** would be a separate opt-in policy, disabled by default and requiring separate action-specific authorization. It must never power on the controller or alter its temperature targets, fan, timer, Wi-Fi or safety settings. Any future policy must be bounded to one unit-setting attempt per confirmed running session, preserve equivalent targets, verify readback, and stop without retry when state or readback is unknown. It must not promise that the controller will retain Celsius through power loss.
- Both actions require exact model/firmware protocol semantics, supervised cold-grill tests across unit change, reconnect and normal off/on, an independent safety review, and renewed explicit owner authorization before implementation. They are outside the current monitoring-only build.

Status: **requirements only; no target command path is implemented and no command has been transmitted.** On 5 Dec 2026 the owner explicitly requested supervised command testing and reported that the grill is powered on but will remain empty, with no fuel or fire. This authorization and stated condition are recorded; they do not supply the missing exact firmware identification, physical cold-grill telemetry acceptance, verified command acknowledgement/range semantics, or independent protocol review below. The current app is monitoring-only. The original controller remains responsible for regulation, alarms and every hardware interlock.

The manufacturer's [Auto-Kamado manual](https://chargrilleraustralia.com.au/wp-content/uploads/2026/03/E6480_Auto-Kamado_E_A.2_11-15-22.pdf#page=36) states that manual fan speed (0–100) overrides temperature automation and that more fan power produces more flame and heat. This makes fan writes control-loop changes, not passive accessory tests. The owner's stated no-fuel test condition is useful context, but it does not validate packet semantics or authorize a write path for later fuel-loaded use.

## Scope

This note defines conditions for a possible future, explicitly approved pit-temperature and food-probe target interface. It does not authorize implementation or operation. Any scope involving fan mode/speed, power, controller reset, timer commands, alarm silencing, Wi-Fi provisioning, OTA, bypassing interlocks or remote/cloud control requires a separate safety and approval review; these functions remain excluded.

## Non-negotiable invariants

- Never replace, disable, bypass or compete with the OEM control loop, interlocks, alarms or panel controls.
- Never add autonomous temperature regulation, recipes that issue commands, schedules, automatic retry, command queue, background writes, remote fan override, power-off or smart-plug control.
- MQTT/Home Assistant, PWA, network API, notifications and future assistant/AI modules remain telemetry-only. No command entity, writable topic, HTTP POST or model/tool route may reach the grill.
- Missing, stale, malformed, conflicting or unknown telemetry fails closed: do not issue a write and never substitute zero, a cached value or a guess.
- Simulation is isolated from hardware. It must never emit a packet or publish a live-looking entity.

## Required gates before implementation

1. Complete the documented owner-supervised, cold-grill, no-fuel/no-ignition read-only acceptance on the exact model/controller/firmware. Record sanitized evidence for TCP/BLE identity, frame format, units, probe sentinels, freshness, disconnect behavior and agreement with the panel. A PR, simulator or CI run cannot satisfy this gate.
2. Establish authoritative, model/firmware-specific command semantics and valid setpoint ranges from manufacturer documentation or independently verified evidence. Community packet reports alone are not sufficient. Resolve protocol acknowledgements, observed-value echo, rate limits and behavior on disconnect; do not guess or try alternate packet formats against the grill.
3. Perform a documented hazard analysis and independent code/protocol review. Assess wrong model, stale status, unit conversion, malformed frames, duplicate client, partial write, timeout, reconnect and Android/PWA lifecycle cases.
4. Obtain separate, explicit user authorization for the exact bounded target-write feature and test plan. Authorization for monitoring, MQTT, provisioning research, tests or this draft does not authorize actuation.
5. Define an owner-supervised physical test with the manufacturer’s safe operating instructions, clear abort procedure and factory controls available. The read-only cold-grill gate is not itself approval to transmit commands or proof that a target-write test is safe.

## Required interaction behavior if separately approved

- Identify the exact connected controller/model/firmware and active transport; show connection freshness and unit before enabling a target action.
- Accept only explicitly configured pit or food-probe targets within verified model-specific limits. Reject non-numeric, out-of-range, unit-ambiguous and stale inputs.
- Require a user-initiated, foreground, one-shot confirmation that names the target channel, current reported value, requested value and units. No command on profile load, app startup, notification action, reconnect, timer expiry or background task.
- Permit one in-flight target write. Never retry automatically after timeout, disconnect, process death or uncertain acknowledgement. Do not queue or replay a command after reconnect.
- Report `sent`, `confirmed`, `rejected` or `unknown` distinctly. A local socket write is not proof the controller applied the target; only a protocol-level acknowledgement or fresh observed-value match can confirm it. On uncertainty, stop and ask the operator to check the OEM panel.
- Preserve independent manual operation and clearly tell the operator to use the grill’s own controls if the app is disconnected or unclear.
- Do not store, export or log raw command payloads or unnecessary device/network identifiers. Do not publish writable Home Assistant entities or expose a control API.

## Required verification before release

- Deterministic tests prove that no write occurs for simulator data, stale/disconnected state, unsupported model/firmware, invalid range/unit, missing confirmation, duplicate action, background lifecycle or reconnect.
- Golden protocol fixtures and mock transports test only verified packets. Tests must not connect to a physical controller or infer hardware safety from synthetic responses.
- Independent review verifies allowlisted command IDs, byte order, framing, target conversion, UI confirmation and failure handling.
- Release evidence separates source/CI and simulator results from owner-device runtime and physical-device acceptance. No claim of safe control without the exact approved hardware test and its recorded outcome.

Until every gate is satisfied and separately approved, keep target values read-only and leave all outbound grill command code absent.
