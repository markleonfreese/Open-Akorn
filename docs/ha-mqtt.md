# Home Assistant MQTT bridge

`ha_mqtt.py` builds read-only discovery, state and availability publications. Home Assistant discovers six normalized Celsius current/target sensors, diagnostic reading-age and last-seen sensors, a fan entity populated when a fresh reading contains a valid APK-derived mode, and an alarm entity. The current decoder maps fan mode from APK-derived bytes but has not been validated against a physical device; it leaves alarm status unknown, so the alarm entity stays unavailable. Synthetic adapter values do not establish physical meanings. `ha_bridge.py` connects an optional Paho MQTT client to the operator-selected broker and publishes the same snapshot already owned by `monitor.py`; it does not open a second grill connection. The core monitor remains standard-library-only. Install the optional dependency with `python -m pip install -r requirements-ha.txt` only when using the broker bridge.

## Run it

Use a trusted broker on your private network. With an already-provisioned grill and its private IP, start the existing monitor and point it at your broker:

```sh
python3 -m pip install -r requirements-ha.txt
python3 monitor.py --ip 192.168.1.50 \
  --mqtt-host 192.168.1.20 --mqtt-port 1883 \
  --mqtt-device-id patio-akorn --mqtt-gateway-id kitchen-pi
```

Replace both example addresses with the private addresses on your own network. For a TLS-enabled broker, use its TLS port and add `--mqtt-tls`; the client validates the broker certificate using the system CA store. If the broker requires credentials, set both `OPEN_AKORN_MQTT_USERNAME` and `OPEN_AKORN_MQTT_PASSWORD` in the process environment before starting the monitor. Do not put a password in the command line, shell history, repository or Agent Vault. Avoid sending broker credentials across an untrusted network.

For a safe simulator preview, use `--demo` with the same `--mqtt-host` options. Home Assistant discovery entities are created, but simulated telemetry is published as unavailable and no measurement values are sent.

The bridge uses MQTT 3.1.1, a stable 20-character client ID derived from the two user-selected IDs, retained discovery and availability, one-second state checks, and a retained offline Last Will. It flushes graceful-shutdown availability messages for up to two seconds. If Paho immediately rejects a publish, the bridge retries discovery as a full retained batch or tries a fresh state snapshot on the next interval; it does not mark the broker disconnected solely because a publish returned an error. Actual connection loss is handled by Paho's disconnect/reconnect callbacks. No topic subscription is registered. No command, switch, fan, power, timer, alarm-silence or target-write topics are created. Broker hosts are restricted to loopback, private or link-local IP addresses and `.local` hostnames; public cloud broker hosts are rejected. The HTTP dashboard remains bound to loopback; MQTT is an outbound connection to the local broker selected on the command line.

## Message contract

- Temperature and alarm entities use three availability topics: gateway, physical device and that sensor. Home Assistant requires all three (`availability_mode: all`) before showing an entity as available. This distinguishes a stopped gateway from a disconnected grill and an unplugged probe. Fan mode is unavailable without a fresh valid reading. Reading age and last-seen use gateway and per-diagnostic availability, so the last sample age/time remain visible after the grill goes offline while the gateway remains up.
- Current pit/probe temperature entities declare `state_class: measurement` and one decimal display precision, so Home Assistant can treat them as numeric measurements for its statistics. Reported target entities remain observational setpoints and do not claim a measurement state class.
- Alarm active is a read-only MQTT binary sensor with `problem` device class and explicit `ON`/`OFF` payloads; the current decoder does not report an alarm value, so this entity remains unavailable for decoded AKORN readings. Fan mode is a diagnostic enum limited to the APK-derived `off`, `auto` and `manual` values when a fresh reading reports one. This mapping is not physical-device validation. Reading age is a diagnostic numeric seconds value; last-seen is a timezone-aware UTC timestamp from the monitor sample. Neither is retained.
- Discovery configuration and availability are retained. State values are never retained. When telemetry is stale, disconnected, simulated or malformed, the adapter publishes offline availability and no current measurement; it never publishes `0` as a fallback.
- Demo data cannot mark the grill or any probe online and publishes no entity states. There are no command topics, switches, writable entities or controller write calls.
- IDs are stable operator-chosen topic segments. Do not use IP addresses, MAC addresses, passwords or other private identifiers.
- The MQTT client ID is a short SHA-256-derived value, so the human-readable gateway and grill labels are not sent as the broker client ID.
- The adapter returns a retained gateway `offline` message for the Last Will. The MQTT bridge configures it before connection and only publishes `online` after a successful broker connection.
- One gateway must own the existing TCP reader. The message adapter does not open another TCP socket.
- The MQTT bridge reads only the monitor's in-memory snapshot. It does not independently connect to the grill or cache a last-known temperature.

Home Assistant documents retained discovery, multiple availability topics and `availability_mode` in the [MQTT integration reference](https://www.home-assistant.io/integrations/mqtt/). Its [MQTT sensor options](https://www.home-assistant.io/integrations/sensor.mqtt/) define `state_class`, and [long-term statistics](https://www.home-assistant.io/docs/configuration/long-term-statistics/) require a numeric sensor with a state class. Current temperature entities therefore use `measurement`; observed target setpoints do not. Paho's current Python client documentation describes the MQTT 3.1.1 client, callback API v2, asynchronous connection and network loop used here ([client API](https://eclipse.dev/paho/files/paho.mqtt.python/html/client.html), [usage guide](https://eclipse.dev/paho/files/paho.mqtt.python/html/)). The warning about retained state is why this adapter does not retain measurements.

## Verification boundary

Deterministic fake-client tests cover discovery/state publications, topic surface, retained flags, demo suppression, disconnection availability, shutdown, the broker Last Will, and recovery after one immediately rejected discovery publish. Paho documents a nonzero `publish()` result for a failed immediate queue request and exposes the result code on its message info ([client API](https://eclipse.dev/paho/files/paho.mqtt.python/html/client.html)). A 9 Dec 2026 smoke exercised the current bridge and retry implementation against a temporary loopback Mosquitto 2.1.4 broker using Paho 2.2.0 and synthetic readings. It observed 12 retained discovery configs, live non-retained measurement states, retained offline gateway availability after shutdown, and no command topics or command entities. A late subscriber received all 12 retained configs and no retained measurement states. This verifies the MQTT transport with synthetic data only; it does not establish that grill alarm/fan values are available. No real Home Assistant entity registry or grill was connected.

The smoke did not exercise a Home Assistant entity registry, the monitor CLI's grill transport, a physical grill, broker credentials/TLS or the owner's network. Those runtime checks remain unverified. CI packaging alone does not establish those behaviors. No broker address or credential is stored by Open-Akorn.
