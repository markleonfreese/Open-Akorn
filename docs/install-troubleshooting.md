# Install and troubleshoot Open-Akorn

Open-Akorn's local monitor runs on macOS, Windows, Linux and Raspberry Pi OS with Python 3.11 or newer. The core monitor and simulator use only the Python standard library. The optional BLE and Home Assistant MQTT paths need extra packages. The dashboard binds to loopback; it is only reachable from the computer running the monitor.

## Get the source

Install Git and Python 3.11 or newer for your operating system. Clone the current draft branch so the files match this guide:

```text
git clone --branch poc/local-monitor --single-branch https://github.com/markleonfreese/Open-Akorn.git
cd Open-Akorn
```

Create a virtual environment in the repository. No dependency installation is required for the simulator or local web dashboard.
Before creating it, check that the interpreter is Python 3.11 or newer (`python3 --version`; on Windows, `py -3 --version`). If the command reports an older version, install a current Python from the operating-system vendor or python.org and select that interpreter explicitly. Do not replace the operating system's Python.

### macOS

```sh
python3 -m venv .venv
source .venv/bin/activate
python3 monitor.py --demo
```

If `python3` is missing or older than 3.11, install a current Python 3 from python.org or Homebrew, then open a new Terminal window and check `python3 --version` again. For BLE, see the optional BLE section below; macOS may ask you to allow Bluetooth access for Terminal or the Python app.

### Windows

Open PowerShell in the cloned folder:

```powershell
py -3 -m venv .venv
.\.venv\Scripts\Activate.ps1
python monitor.py --demo
```

If PowerShell blocks virtual-environment activation, use the environment's interpreter directly without changing the system execution policy:

```powershell
.\.venv\Scripts\python.exe monitor.py --demo
```

If `py` is missing, install Python 3.11+ from python.org and enable the Python launcher during setup. Confirm `py -3 --version` reports 3.11 or newer before creating the environment. Windows Firewall does not need an inbound exception for the loopback dashboard.

### Linux

On a supported Debian or Ubuntu release, install Python, venv support and Git if they are not already present:

```sh
sudo apt update
sudo apt install python3 python3-venv git
python3 -m venv .venv
source .venv/bin/activate
python3 monitor.py --demo
```

Other distributions may use their package manager to install Python 3.11+ and its venv module. Do not run the monitor as root.
Some older Debian/Ubuntu releases provide a `python3` older than 3.11. Check `python3 --version` after installation; if it is too old, use a supported OS release or install a separate Python 3.11+ interpreter from a trusted vendor source. Keep the system Python unchanged.

### Raspberry Pi OS

Use [Raspberry Pi OS Bookworm or newer](https://www.raspberrypi.com/documentation/computers/os.html) with Python 3.11+. Check `python3 --version` before setup; older Raspberry Pi OS releases may ship Python below the supported minimum. If so, install a current Raspberry Pi OS release or a separate Python 3.11+ interpreter without replacing the system Python. Then follow the Linux steps. The monitor can run on the Pi while the browser opens on that same Pi. The dashboard remains loopback-only; reaching it from a phone or another computer requires a separately reviewed and authenticated gateway design, which is not part of this preview.

## Connect to an already-provisioned grill

First close other Char-Griller app clients and start with the simulator. For a physical grill, continue only with the no-fuel/no-ignition cold procedure in [owner-quickstart.md](owner-quickstart.md) and [bench.md](bench.md). The current monitor accepts the APK-derived 20-byte profile only; do not use it with another frame layout:

```sh
python3 monitor.py --ip 192.168.1.50
```

Open the printed `http://127.0.0.1:8080` address on the same computer. Replace the example IP; do not use it literally. The app does not discover IP addresses or provision Wi-Fi. The user selects one connection at a time. Do not port-forward the grill or dashboard, and do not change the monitor to listen on all network interfaces.

## Optional Bluetooth LE

Inside the virtual environment, install Bleak:

```sh
python -m pip install bleak
```

Then provide the exact advertised `Akorn-*` name observed on your own controller:

```sh
python monitor.py --ble-name 'Akorn-EXACT-NAME'
```

On Linux/Raspberry Pi, Bluetooth must be enabled through BlueZ and the user must have local Bluetooth access. On macOS, approve the OS Bluetooth permission prompt. BLE only subscribes to status; it does not pair by PIN, provision Wi-Fi or send commands. No MAC address is needed in support reports.

## Optional Home Assistant MQTT

Install the optional client and follow [ha-mqtt.md](ha-mqtt.md). The bridge connects outward to a broker you specify; it does not expose an inbound service. Use a trusted private broker, keep credentials out of command-line history, and do not use simulated temperatures for live entities. This integration has not been verified against a real Home Assistant instance or grill.

## Troubleshooting

| Symptom | Check |
| --- | --- |
| `python3` or `py` is not found | Install Python 3.11+ and open a new terminal. On Windows use the Python launcher `py -3`. |
| Python is found but reports a version below 3.11 | Install/select Python 3.11+ from a trusted OS or python.org source; do not replace the OS Python. On Windows use `py -3.11` if multiple versions are installed. |
| Browser says “Waiting for local gateway” | Start `monitor.py` and open the URL it prints on the same computer. The PWA does not connect to a different computer's loopback address. |
| Grill is disconnected over TCP | Confirm the private IP in your router, ensure the controller is already on Wi-Fi, close other app clients, use only one connection, and confirm the controller matches the supported Auto-Kamado 20-byte profile. |
| BLE scan finds no AKORN | Confirm the grill is powered and nearby, check OS Bluetooth permissions and BlueZ, install Bleak, and use the exact advertised name. Do not bypass device pairing or publish local identifiers. |
| Values disappear after a disconnect | This is expected stale-data protection. Reconnect explicitly; the dashboard does not keep showing last-known temperatures as live. |
| Android session ends after switching apps | A successful TCP/BLE connection runs in an ongoing Android foreground service. Check its notification or the system Active apps panel. If Android killed the app process, reopen Open-Akorn and it will attempt to resume the last session that received a live status sample, unless you tapped **Disconnect**. After a phone restart, reconnect manually. |
| MQTT entities are unavailable | Check the chosen broker host/port, credentials and TLS settings. Discovery and measurements require broker connectivity; simulation intentionally publishes no temperatures, and stale/disconnected probes are marked offline. |
| Android preview will not install or update | Use the current debug APK from [owner-quickstart.md](owner-quickstart.md). Uninstall an older preview first because each CI build uses a different temporary signing key. |

For support, report operating system/version, Open-Akorn commit, selected transport, the supported 20-byte profile and sanitized error text. A community 16-byte frame is currently rejected as ambiguous rather than assigned a guessed unit. Do not include Wi-Fi passwords, PINs, BLE MACs, private captures or grill IP addresses.
