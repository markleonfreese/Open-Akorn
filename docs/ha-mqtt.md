# Home Assistant MQTT bridge

`ha_mqtt.py` builds read-only discovery, state and availability publications. Home Assistant discovers six Celsius current/target sensors, an alarm binary sensor, a reported fan-mode sensor, and diagnostic reading-age and last-seen sensors. `ha_bridge.py` connects an optional Paho MQTT client to the operator-selected broker and publishes the same snapshot already owned by `monitor.py`; it does not open a second grill connection. The core monitor remains standard-library-only. Install the optional dependency with `python -m pip install -r requirements-ha.txt` only when using the broker bridge.

## Run it

Use a trusted broker on your private network. With an already-provisioned grill and its private IP, start the existing monitor and point it at your broker:

```sh
python3 -m pip install -r requirements-ha.txt
python3 monitor.py --ip 192.168.1.50 --frame-size 20 \
  --mqtt-host 192.168.1.20 --mqtt-port 1883 \
  --mqtt-device-id patio-akorn --mqtt-gateway-id kitchen-pi
```

Replace both example addresses with the private addresses on your own network. For a TLS-enabled broker, use its TLS port and add `--mqtt-tls`; the client validates the broker certificate using the system CA store. If the broker requires credentials, set both `OPEN_AKORN_MQTT_USERNAME` and `OPEN_AKORN_MQTT_PASSWORD` in the process environment before starting the monitor. Do not put a password in the command line, shell history, repository or Agent Vault. Avoid sending broker credentials across an untrusted network.

For a safe simulator preview, use `--demo` with the same `--mqtt-host` options. Home Assistant discovery entities are created, but simulated telemetry is published as unavailable and no measurement values are sent.

The bridge uses MQTT 3.1.1, a stable 20-character client ID derived from the two user-selected IDs, retained discovery and availability, one-second state checks, and a retained offline Last Will. It flushes graceful-shutdown availability messages for up to two seconds. Reconnect is limited to the broker client; it never retries or sends a grill command. No topic subscription is registered. No command, switch, fan, power, timer, alarm-silence or target-write topics are created. Broker hosts are restricted to loopback, private or link-local IP addresses and `.local` hostnames; public cloud broker hosts are rejected. The HTTP dashboard remains bound to loopback; MQTT is an outbound connection to the local broker selected on the command line.

## Message contract

- Temperature and alarm entities use three availability topics: gateway, physical device and that sensor. Home Assistant requires all three (`availability_mode: all`) before showing an entity as available. This distinguishes a stopped gateway from a disconnected grill and an unplugged probe. Fan mode is unavailable without a fresh valid reading. Reading age and last-seen use gateway and per-diagnostic availability, so the last sample age/time remain visible after the grill goes offline while the gateway remains up.
- Current pit/probe temperature entities declare `state_class: measurement` and one decimal display precision, so Home Assistant can treat them as numeric measurements for its statistics. Reported target entities remain observational setpoints and do not claim a measurement state class.
- Alarm active is a read-only MQTT binary sensor with `problem` device class and explicit `ON`/`OFF` payloads. Fan mode is a diagnostic enum limited to reported `auto` and `manual` values. Reading age is a diagnostic numeric seconds value; last-seen is a timezone-aware UTC timestamp from the monitor sample. Neither is retained.
- Discovery configuration and availability are retained. State values are never retained. When telemetry is stale, disconnected, simulated or malformed, the adapter publishes offline availability and no current measurement; it never publishes `0` as a fallback.
- Demo data cannot mark the grill or any probe online and publishes no entity states. There are no command topics, switches, writable entities or controller write calls.
- IDs are stable operator-chosen topic segments. Do not use IP addresses, MAC addresses, passwords or other private identifiers.
- The MQTT client ID is a short SHA-256-derived value, so the human-readable gateway and grill labels are not sent as the broker client ID.
- The adapter returns a retained gateway `offline` message for the Last Will. The MQTT bridge configures it before connection and only publishes `online` after a successful broker connection.
- One gateway must own the existing TCP reader. The message adapter does not open another TCP socket.
- The MQTT bridge reads only the monitor's in-memory snapshot. It does not independently connect to the grill or cache a last-known temperature.

Home Assistant documents retained discovery, multiple availability topics and `availability_mode` in the [MQTT integration reference](https://www.home-assistant.io/integrations/mqtt/). Its [MQTT sensor options](https://www.home-assistant.io/integrations/sensor.mqtt/) define `state_class`, and [long-term statistics](https://www.home-assistant.io/docs/configuration/long-term-statistics/) require a numeric sensor with a state class. Current temperature entities therefore use `measurement`; observed target setpoints do not. Paho's current Python client documentation describes the MQTT 3.1.1 client, callback API v2, asynchronous connection and network loop used here ([client API](https://eclipse.dev/paho/files/paho.mqtt.python/html/client.html), [usage guide](https://eclipse.dev/paho/files/paho.mqtt.python/html/)). The warning about retained state is why this adapter does not retain measurements.

## Verification boundary

Deterministic fake-client tests cover discovery/state publications, topic surface, retained flags, demo suppression, disconnection availability, shutdown and the broker Last Will. A fresh 1 Dec 2026 smoke exercised the current bridge and adapter against a temporary Mosquitto 2.1.4 broker bound only to `127.0.0.1:18884`, Paho 2.2.0 and a synthetic decoded snapshot. It verified all 10 retained discovery configs; live alarm, fan-mode, reading-age and last-seen states; unavailable status with no value for a disconnected probe; retained offline gateway availability after graceful shutdown; no retained state values; and no command topics. The temporary broker, Homebrew packages and Python virtual environment were removed. An earlier broker smoke covered only the six then-existing temperature/target configs; the newer smoke supersedes it for broker-level topic coverage.

The smoke did not exercise a Home Assistant entity registry, the monitor CLI's grill transport, a physical grill, broker credentials/TLS or the owner's network. Those runtime checks remain unverified. CI packaging alone does not establish those behaviors. No broker address or credential is stored by Open-Akorn.
