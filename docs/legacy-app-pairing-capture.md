# Capturing the official app's BLE pairing

This procedure records one owner-initiated Char-Griller app pairing attempt with the owner's own Auto-Kamado. It is for protocol observation only. Keep the factory controller, firmware and interlocks unchanged. Do not issue target, fan, power, timer or alarm commands during this capture.

## What the capture can show

Android's Bluetooth HCI snoop log records Bluetooth packets handled by the phone. It may distinguish a system BLE pairing exchange from an app-level GATT write, and show which GATT service/characteristic is used. It does not prove what the controller does internally. If the link is encrypted, packet fields or application payloads may be unavailable or represented differently. It does not capture Wi-Fi traffic or prove whether a vendor service is contacted.

Open-Akorn cannot log another Android app's BLE traffic: Android isolates app processes. Use the phone's system HCI snoop for the official app's BLE exchange. The bug report also contains Android Logcat, which is useful here because the supplied Char-Griller APK logs its generated challenge. Do not copy that code into chat or shared notes. This procedure captures one short attempt; it is not a continuous or network-wide monitor.

Treat the full bug report and HCI log as secrets. They can contain pairing codes, BLE addresses, Wi-Fi SSIDs/passwords, device names, tokens, keys, and unrelated phone diagnostics. Static inspection of the supplied APK also found that its BLE screen logs the generated four-digit challenge to Android Logcat. A bug report can therefore contain the pairing code in addition to the HCI packets. Keep all raw files on the owner's computer outside this repository. Do not attach or publish the raw bug report or capture. Share only a reviewed, sanitized summary.

## Before the attempt

1. Keep the grill cold, empty of fuel, and unlit. Do not change controller settings for this capture.
2. Record the phone model, Android version/build, Char-Griller app version, controller model, and the local start time in a private note. Keep serial numbers, BLE addresses, IPs, network names, account details and the displayed code private.
3. Close Open-Akorn and any other grill client so the official app is the only phone client.
4. On the Samsung phone, open **Settings → About phone → Software information**, tap **Build number** seven times, then return to **Settings → Developer options**. Samsung may ask for the phone unlock code to enable developer options.
5. In Developer options, enable **Bluetooth HCI snoop log**. If the setting offers capture modes, choose the full/unfiltered option. Turn Bluetooth off and back on once so logging starts.
6. Keep other nearby Bluetooth apps/devices idle where practical. Do not start a router-wide packet capture or install a proxy/certificate.

Android's current debugging guidance describes enabling HCI snoop, restarting Bluetooth, and retrieving the log from a bug report. Samsung menu wording and log location can vary by software build: [Android Bluetooth debugging](https://source.android.com/docs/core/connect/bluetooth/verifying_debugging), [Android Developer options](https://developer.android.com/studio/debug/dev-options).

## One controlled pairing attempt

1. Open the official Char-Griller app and navigate only to the pairing screen already reached by the owner.
2. Note the local time immediately before tapping the action that starts pairing. When the app asks for the code shown on the controller, enter the displayed code once. Do not send the code in chat, put it in the timing note, or take a screenshot that you plan to share.
3. Let the attempt finish. Record whether it succeeds, fails, or asks for Wi-Fi credentials. If it asks for a Wi-Fi password, stop before entering it; credential provisioning is a separate step and is not part of this capture.
4. If pairing succeeds, record the time and stop. Do not change grill targets, fan, timer, power or alarm. Do not repeat pairing or explore control screens yet.
5. Leave HCI snoop logging enabled until you have generated and saved the bug report below.

## Save and review privately

1. Use **Developer options → Take bug report** and save the resulting archive to a private local folder outside the repository. The bug report contains much more than Bluetooth data; do not share it.
2. Extract the bug report's text file locally, obtain the AOSP [`btsnooz.py` utility](https://cs.android.com/android/platform/superproject/%2B/android-latest-release:packages/modules/Bluetooth/system/tools/scripts/btsnooz.py), then run it with a private output file, for example:

   ```sh
   python3 btsnooz.py "/private/path/to/bugreport.txt" > "/Users/markfreese/Library/Logs/Open-Akorn-Private/btsnoop_hci.log"
   chmod 600 "/Users/markfreese/Library/Logs/Open-Akorn-Private/btsnoop_hci.log"
   ```

   Follow the extraction steps in the [AOSP debugging guide](https://source.android.com/docs/core/connect/bluetooth/verifying_debugging#debugging-with-bug-reports). Keep both the original archive and extracted log private until review is complete.
3. Run the repository's dependency-free, payload-redacting metadata summarizer against the extracted HCI file, using its actual private path:

   ```sh
   python3 scripts/summarize_btsnoop.py "/private/path/to/btsnoop_hci.log"
   ```

   It prints relative timing, HCI/ACL counts, ATT operation names, direction, handles, value lengths, SMP pairing/security operation names, GATT service/characteristic UUID metadata, ACL-fragment and packet-loss indicators. It reassembles HCI ACL fragments by direction and connection handle before classifying ATT/SMP; incomplete messages and fragments after a recorded capture loss are not decoded. Characteristic UUIDs are decoded only when a matching request explicitly queries the standard Characteristic Declaration attribute. Opaque ATT values are never printed. This can distinguish standard Bluetooth SMP pairing traffic from app-level GATT exchanges and map discovered characteristic handles by metadata alone. It omits packet values, device addresses, and wall-clock timestamps. It supports Android btsnoop HCI UART/H4 captures (datalink 1002). If it rejects the file, keep it private and report the error; do not upload it to an online viewer.
4. Confirm that the extracted snoop contains ACL data packets, not only HCI commands/events. Three earlier owner-provided reports had HCI command/event summaries but no ACL payload records, so they could not establish the pairing write. If this attempt's snoop also has no ACL data, mark it inconclusive and do not repeat pairing just to improve the capture.
5. Before sharing any derived data, remove or replace pairing code/passkey (including the app's Logcat challenge line), BLE address, serial/device identifiers, SSID/password, IP, tokens, encryption keys and unrelated phone data. Never commit raw packets or captures.
6. A useful sanitized summary contains: timestamps relative to the attempt; connection and pairing status; advertised name with a placeholder; service and characteristic UUIDs if confirmed; operation types (read/write/notify); payload lengths; ACL-data presence; and only protocol fields whose secret-free meaning is confirmed. The tool reports UUID fields only from recognized GATT discovery structures, correlates characteristic declarations with their request, and intentionally does not display opaque payload values. Protocol semantics may still remain unknown until private review. Preserve unknown payload bytes only as synthetic placeholders in shared notes.
7. If a safe sanitized summary is not possible, keep the capture private and share only the visible outcome and error text with identifiers removed. To hand the capture to me for local review, tell me its private path on this Mac; do not attach the bug report or raw snoop to chat or Git.
8. After the bug report is saved, disable Bluetooth HCI snoop logging and restart Bluetooth.

This is an owner-operated pairing of the official application with the owner's grill, not a bypass or impersonation. No vendor server redirection, TLS interception, credential replay, firmware change, or Open-Akorn control write is included.

The script follows the btsnoop record structure and HCI H4 direction conventions implemented by [Wireshark's btsnoop reader](https://github.com/wireshark/wireshark/blob/master/wiretap/btsnoop.c), and the HCI ACL packet-boundary flag meanings in the [Bluetooth Core HCI specification](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Core-60/out/en/host-controller-interface/host-controller-interface-functional-specification.html). It is a metadata aid, not a replacement for private packet review, and an HCI trace cannot prove controller-side effects.
