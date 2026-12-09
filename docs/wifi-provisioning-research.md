# Wi-Fi provisioning feasibility (research only)

Updated 9 December 2026. This note prepares a bounded provisioning design; it does not add or invoke a Wi-Fi credential write. Open-Akorn remains monitoring-only and does not request a grill PIN or home Wi-Fi password in its current build.

## Evidence and confidence

- The official [AKORN manual](https://images.thdstatic.com/catalog/pdfImages/37/37ff12aa-ec9d-4090-aa46-d19b13479e88.pdf#page=38) says app pairing is optional for basic grill operation, supports Bluetooth and Bluetooth + Wi-Fi setup, and calls out 2.4 GHz-only Wi-Fi (Bluetooth may be the only option on a mixed-band network). The [Australian app support page](https://chargrilleraustralia.com.au/how-to-use-char-griller-app/) documents choosing Wi-Fi or Bluetooth and troubleshooting between them. This confirms intended product flows, not the current owner unit's firmware behavior.
- The pinned [community protocol reference](https://github.com/grzbiet/cg980app/blob/2236faf93f3d2b0663764a0379131d97aef77c2e/protocol.md) reports a BLE GATT service `0xAAAA`, command characteristic `0xBBB0` and response/notify characteristic `0xBBB1`. It describes a PIN/authentication attempt, activation of stored Wi-Fi, scan, credential storage by access-point BSSID/password, confirmation, activation and Wi-Fi/IP status. That repository reports live hardware testing and static official-client analysis; Open-Akorn has not independently verified these messages on an AKORN.
- The [Opulinks QuickDev provisioning guide](https://opulinks-tech.github.io/QuickDev-Framework-User-Guide/application-guide/wifi_provision_via_ble.html) documents a generic BLE-central-to-device provisioning flow, OPL service UUID `0xAAAA`, data-in `0xBBB0`, data-out `0xBBB1`, and application/network-manager callbacks. It requires device firmware to register the service, pass BLE writes into its application parser, and return network-manager results through notifications. Its public [QuickDev Framework](https://github.com/Opulinks-Tech/QuickDev-Framework) describes support for OPL1000 A3 and OPL2500 A0 and later and includes Wi-Fi scan/connect examples. Matching UUIDs do not prove that AKORN firmware uses the generic message encoding or SDK version.
- Partial private JADX inspection of the owner-supplied Char-Griller 2.0.8 APK now traces a separate Wi-Fi UI path: it requests a scan, displays/selects an access point, then passes the selected network and entered password to the app's local transport writer; its GATT callback parses scan responses and a provisioning-success event. A separate BLE association screen generates a four-digit verification challenge. These are static call-path findings, not the actual transmitted payload, a successful credential store, or proof of behavior on the owner's firmware. The decompilation had errors and source/signing authenticity remains unverified.
- Owner-provided phone reports show the Wi-Fi setup screen was opened, but no password was submitted. Their snoop summaries had HCI commands/events and no ACL data, so they do not contain the setup request/response payload. No provisioning attempt or credential write was made. The supplied APK has not been launched in an emulator; the owner reports using the app on a Samsung phone.

## Reported provisioning sequence (not executable)

The community reference describes this order for first-time setup. The APK static UI/callback trace is consistent with selected-network submission and a success callback but does not independently establish these protocol steps:

1. Connect to the selected grill over BLE and confirm service `0xAAAA` plus the expected characteristics/capabilities. Do not rely on advertised name alone.
2. Subscribe to response notifications before sending a request. Its example performs an authentication/PIN attempt; some flows reportedly use a skip value. The meaning and correct policy for the owner's unit are unknown.
3. Ask the controller to activate its already stored Wi-Fi profile. If a valid IP is returned, stop provisioning and use the existing read-only connection workflow.
4. Only when the owner explicitly starts setup and stored credentials do not work, request a Wi-Fi scan. Present networks for the owner to choose; never choose an SSID/BSSID automatically.
5. Send the chosen access point identity and credentials using the exact model/firmware framing. Await an explicit credential-store result, request Wi-Fi activation, and wait for a success response containing network details. Do not infer success from a timeout or a remembered IP.
6. End BLE and only then offer the owner a manual TCP connection to the returned private IP. The monitor remains read-only.

The community document reports specific packet IDs and byte layouts, including password-bearing writes. Those are intentionally not duplicated into an executable implementation in this research note: they need physical model/firmware verification and a separately approved provisioning feature before coding.

## Safe future implementation boundary

If the owner later asks to implement setup, keep it a foreground, one-device-at-a-time wizard with a separate explicit **Start Wi-Fi setup** action after normal monitoring cannot reach the controller. Display the selected network and obtain a final confirmation before sending credentials. Never run at startup, retry credential writes, reset Wi-Fi, re-pair, or silently fall back from monitoring into provisioning. Keep target/fan/power/timer commands absent. Never log, persist, export, include in crash reports, or put SSID/password/PIN/BSSID/IP in the public repository or Agent Vault. Use password masking, in-memory lifetime only, and clear input buffers where platform APIs permit. Do not retain a BSSID or private IP as a device identifier. Sanitize screenshots and diagnostic output.

The optional setup UI must explain 2.4 GHz requirements, that the OEM controller stays in charge, that provisioning changes controller network configuration, and that BLE-only monitoring remains available. Failure should leave the last known controller state untouched and return the user to manual read-only connection. Do not expose an unauthenticated LAN service or use vendor DNS/TLS interception.

## Acceptance needed before any implementation

1. Owner confirms the exact AKORN model, controller hardware/firmware identity, and that the original controller/safety system is intact. Capture identifiers privately; publish only sanitized labels.
2. On a cold, no-fuel grill, owner explicitly initiates setup and confirms the target SSID. Use a disposable or owner-approved 2.4 GHz network. No factory reset, firmware update, OTA, power cycle or control command.
3. Validate service/characteristics and notification sequence, stored-network activation, scan results, one credential write, explicit result, reconnect/IP details, failure behavior and re-entry behavior against the owner unit. Stop after one attempt if responses differ from the pinned reference.
4. Verify credentials never appear in logs, local history, analytics, exported support bundles, screenshots, Agent Vault, CI or repository. Remove temporary test credentials/profile afterward.
5. Independently verify read-only monitoring and stale clearing after setup; one active grill client at a time. Record the result as physically verified only if actually observed on that hardware.

Until those owner-only prerequisites and separate implementation approval are satisfied, keep provisioning research-only. Current Open-Akorn Wi-Fi connection setup requires an already-configured grill and manual private IP; BLE status monitoring remains a separate read-only option.
