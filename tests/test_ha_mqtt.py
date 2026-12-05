import json
import unittest
from datetime import datetime, timezone

from ha_mqtt import HomeAssistantMqttAdapter
from monitor import FRAME, Snapshot, decode


def live_snapshot(now=10):
    snapshot = Snapshot()
    snapshot.publish(
        decode(FRAME, 20), now=now,
        wall_now=datetime(2026, 12, 1, 7, 0, 0, tzinfo=timezone.utc),
    )
    return snapshot.get(now=now + 1)


class HomeAssistantMqttTests(unittest.TestCase):
    def setUp(self):
        self.adapter = HomeAssistantMqttAdapter("patio-grill", "local-gateway")

    def test_discovery_is_retained_read_only_entities_with_availability(self):
        configs = self.adapter.discovery()
        self.assertEqual(len(configs), 12)
        self.assertTrue(all(message.retain for message in configs))
        for message in configs:
            config = json.loads(message.payload)
            self.assertEqual(config["availability_mode"], "all")
            self.assertIn("state_topic", config)
            self.assertNotIn("command_topic", config)
        by_name = {json.loads(message.payload)["name"]: (message.topic, json.loads(message.payload)) for message in configs}
        for name in ("Pit temperature", "Pit target", "Meat probe 1", "Meat probe 1 target", "Meat probe 2", "Meat probe 2 target"):
            topic, config = by_name[name]
            self.assertTrue(topic.startswith("homeassistant/sensor/"))
            self.assertEqual(len(config["availability"]), 3)
            self.assertEqual(config["unit_of_measurement"], "°C")
            self.assertEqual(config["suggested_display_precision"], 1)
            self.assertNotIn("value_template", config)
            if name in ("Pit temperature", "Meat probe 1", "Meat probe 2"):
                self.assertEqual(config["state_class"], "measurement")
            else:
                self.assertNotIn("state_class", config)
        _, alarm = by_name["Alarm active"]
        self.assertIn("homeassistant/binary_sensor/", by_name["Alarm active"][0])
        self.assertEqual(alarm["device_class"], "problem")
        self.assertEqual(alarm["payload_on"], "ON")
        self.assertEqual(alarm["payload_off"], "OFF")
        _, fan = by_name["Fan mode"]
        self.assertEqual(fan["device_class"], "enum")
        self.assertEqual(fan["options"], ["off", "auto", "manual"])
        _, controller_message = by_name["Controller message code"]
        self.assertEqual(controller_message["options"], ["ErH", "ErP", "ErF"])
        _, controller_timer = by_name["Controller timer"]
        self.assertEqual(controller_timer["unit_of_measurement"], "min")
        _, age = by_name["Reading age"]
        self.assertEqual(age["entity_category"], "diagnostic")
        self.assertEqual(age["unit_of_measurement"], "s")
        _, seen = by_name["Last seen"]
        self.assertEqual(seen["device_class"], "timestamp")
        self.assertEqual(seen["entity_category"], "diagnostic")
        self.assertEqual(seen["value_template"], "{{ as_datetime(value) }}")

    def test_fresh_snapshot_reports_apk_derived_fan_and_timer_but_not_alarm(self):
        messages = self.adapter.state(live_snapshot())
        states = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/state/" in m.topic}
        availability = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/availability/" in m.topic}
        self.assertNotIn("alarm_active", states)
        self.assertEqual(states["fan_mode"], "auto")
        self.assertEqual(states["reading_age"], "1.0")
        self.assertEqual(states["last_seen"], "2026-12-01T07:00:00Z")
        self.assertEqual(availability["alarm_active"], "offline")
        self.assertEqual(availability["fan_mode"], "online")
        self.assertEqual(availability["controller_timer_minutes"], "offline")
        self.assertEqual(availability["controller_error_code"], "offline")
        self.assertEqual(availability["reading_age"], "online")
        self.assertEqual(availability["last_seen"], "online")
        active = live_snapshot()
        active["reading"] = dict(
            active["reading"], alarm=True, fan_mode="manual", controller_error_code="ErF",
        )
        active_states = {
            m.topic.rsplit("/", 1)[-1]: m.payload
            for m in self.adapter.state(active) if "/state/" in m.topic
        }
        self.assertEqual(active_states["alarm_active"], "ON")
        self.assertEqual(active_states["fan_mode"], "manual")
        self.assertEqual(active_states["controller_error_code"], "ErF")

    def test_controller_timer_is_read_only_minutes_and_off_fan_is_valid(self):
        active = live_snapshot()
        active["reading"] = dict(active["reading"], fan_mode="off", controller_timer_minutes=35)
        messages = self.adapter.state(active)
        states = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/state/" in m.topic}
        self.assertEqual(states["fan_mode"], "off")
        self.assertEqual(states["controller_timer_minutes"], "35")

    def test_stale_snapshot_keeps_diagnostic_age_and_last_seen_only(self):
        snapshot = {
            "state": "stale", "age_seconds": 7.25, "reading": None,
            "last_seen_at": "2026-12-01T07:00:00Z",
        }
        messages = self.adapter.state(snapshot)
        states = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/state/" in m.topic}
        availability = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/availability/" in m.topic}
        self.assertEqual(states, {"reading_age": "7.2", "last_seen": "2026-12-01T07:00:00Z"})
        by_topic = {m.topic: m.payload for m in messages}
        self.assertEqual(by_topic[self.adapter.device_availability], "offline")
        self.assertEqual(availability["reading_age"], "online")
        self.assertEqual(availability["last_seen"], "online")

    def test_invalid_alarm_fan_age_or_timestamp_is_unavailable(self):
        snapshot = live_snapshot()
        reading = dict(snapshot["reading"], alarm="false", fan_mode="unknown")
        snapshot.update(reading=reading, age_seconds=float("nan"), last_seen_at="not-a-timestamp")
        messages = self.adapter.state(snapshot)
        states = {m.topic.rsplit("/", 1)[-1] for m in messages if "/state/" in m.topic}
        availability = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/availability/" in m.topic}
        self.assertNotIn("alarm_active", states)
        self.assertNotIn("fan_mode", states)
        self.assertNotIn("reading_age", states)
        self.assertNotIn("last_seen", states)
        self.assertEqual(availability["alarm_active"], "offline")
        self.assertEqual(availability["fan_mode"], "offline")
        self.assertEqual(availability["reading_age"], "offline")
        self.assertEqual(availability["last_seen"], "offline")

    def test_live_values_are_ephemeral_and_probe_sentinels_stay_unavailable(self):
        messages = self.adapter.state(live_snapshot())
        state_messages = [m for m in messages if "/state/" in m.topic]
        availability = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/availability/" in m.topic}
        self.assertTrue(state_messages)
        self.assertTrue(all(not m.retain for m in state_messages))
        self.assertIn("pit_current", availability)
        self.assertEqual(availability["probe2_current"], "offline")
        self.assertFalse(any("raw_hex" in m.payload for m in state_messages))
        self.assertNotIn("/command", " ".join(m.topic for m in messages))

    def test_age_is_preserved_when_sample_is_stale_or_disconnected(self):
        for snapshot in (
            {"state": "stale", "age_seconds": 6, "reading": None, "last_seen_at": "2026-12-01T07:00:00Z"},
            {"state": "disconnected", "age_seconds": 1, "reading": None, "last_seen_at": "2026-12-01T07:00:00Z"},
            {"state": "waiting", "age_seconds": None, "reading": None},
        ):
            with self.subTest(state=snapshot["state"]):
                messages = self.adapter.state(snapshot)
                states = {m.topic.rsplit("/", 1)[-1]: m.payload for m in messages if "/state/" in m.topic}
                expected = (
                    {
                        "reading_age": format(snapshot["age_seconds"], ".1f"),
                        "last_seen": snapshot["last_seen_at"],
                    }
                    if snapshot["age_seconds"] is not None else {}
                )
                self.assertEqual(states, expected)
                self.assertEqual(messages[1].payload, "offline")
                self.assertTrue(all(m.retain for m in messages if "/availability/" in m.topic))
                self.assertFalse(any(
                    "/state/" in m.topic and m.topic.endswith("/alarm_active")
                    for m in messages
                ))

    def test_demo_data_never_marks_a_grill_online_or_publishes_temperature(self):
        messages = self.adapter.state(live_snapshot(), demo=True)
        self.assertFalse(any("/state/" in m.topic for m in messages))
        self.assertEqual(messages[1].payload, "offline")
        self.assertTrue(all(m.payload == "offline" for m in messages[1:]))

    def test_gateway_and_device_availability_are_independent(self):
        messages = self.adapter.state(live_snapshot(), gateway_online=False)
        by_topic = {m.topic: m.payload for m in messages if m.topic.endswith("/availability") or "/availability/" in m.topic}
        self.assertEqual(by_topic[self.adapter.gateway_availability], "offline")
        self.assertEqual(by_topic[self.adapter.device_availability], "online")
        self.assertFalse(any("/state/" in m.topic for m in messages))

    def test_invalid_sensor_values_are_unavailable_not_zero(self):
        snapshot = live_snapshot()
        reading = dict(snapshot["reading"])
        reading["pit"] = dict(reading["pit"], current_c=float("inf"))
        snapshot["reading"] = reading
        messages = self.adapter.state(snapshot)
        self.assertNotIn("/state/pit_current", " ".join(m.topic for m in messages))
        pit_availability = next(m for m in messages if m.topic.endswith("/availability/pit_current"))
        self.assertEqual(pit_availability.payload, "offline")

    def test_gateway_last_will_is_retained_offline(self):
        self.assertEqual(self.adapter.last_will.topic, self.adapter.gateway_availability)
        self.assertEqual(self.adapter.last_will.payload, "offline")
        self.assertTrue(self.adapter.last_will.retain)

    def test_fake_broker_observes_only_retained_config_and_availability(self):
        broker_messages = []
        publisher = lambda topic, payload, *, retain: broker_messages.append((topic, payload, retain))
        self.adapter.publish(publisher, self.adapter.discovery())
        self.adapter.publish(publisher, self.adapter.state(live_snapshot()))
        state = [entry for entry in broker_messages if "/state/" in entry[0]]
        availability = [entry for entry in broker_messages if "/availability" in entry[0]]
        configs = [entry for entry in broker_messages if entry[0].startswith("homeassistant/")]
        self.assertTrue(configs and availability and state)
        self.assertTrue(all(entry[2] for entry in configs + availability))
        self.assertTrue(all(not entry[2] for entry in state))

    def test_identifiers_cannot_inject_mqtt_topic_segments(self):
        for bad_id in ("", "../other", "a/b", "a+", "a#", "192.168.1.2"):
            with self.subTest(device_id=bad_id), self.assertRaises(ValueError):
                HomeAssistantMqttAdapter(bad_id)


if __name__ == "__main__":
    unittest.main()
