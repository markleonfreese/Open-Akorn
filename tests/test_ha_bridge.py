import json
import io
import threading
import time
import unittest
from contextlib import redirect_stdout

from ha_bridge import HomeAssistantMqttBridge, local_broker_host, paho_publisher, stable_client_id
from ha_mqtt import HomeAssistantMqttAdapter
from monitor import FRAME, Snapshot, decode


class FakePublishResult:
    def __init__(self, rc=0):
        self.rc = rc
        self.waited = False

    def wait_for_publish(self, timeout=None):
        self.waited = True


class FakeMqttClient:
    def __init__(self):
        self.messages = []
        self.successful_messages = []
        self.results = []
        self.lock = threading.Lock()
        self.will = None
        self.connected_to = None
        self.disconnected = False
        self.loop_stopped = False
        self.failed_publications_remaining = 0
        self.on_connect = None
        self.on_connect_fail = None
        self.on_disconnect = None

    def will_set(self, topic, payload, *, qos, retain):
        self.will = (topic, payload, qos, retain)

    def connect_async(self, host, port, *, keepalive):
        self.connected_to = (host, port, keepalive)

    def loop_start(self):
        self.on_connect(self, None, {}, 0, None)

    def publish(self, topic, payload, *, qos, retain):
        with self.lock:
            self.messages.append((topic, payload, qos, retain))
            if self.failed_publications_remaining:
                self.failed_publications_remaining -= 1
                result = FakePublishResult(rc=1)
            else:
                result = FakePublishResult()
                self.successful_messages.append((topic, payload, qos, retain))
            self.results.append(result)
        return result

    def disconnect(self):
        self.disconnected = True
        if self.on_disconnect:
            self.on_disconnect(self, None, {}, 0, None)

    def loop_stop(self):
        self.loop_stopped = True

    def snapshot(self):
        with self.lock:
            return list(self.messages)


def await_condition(predicate, timeout=1.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return True
        time.sleep(0.01)
    return predicate()


class HomeAssistantMqttBridgeTests(unittest.TestCase):
    def setUp(self):
        self.snapshot = Snapshot()
        self.snapshot.publish(decode(FRAME, 20))
        self.adapter = HomeAssistantMqttAdapter("test-grill", "test-gateway")
        self.client = FakeMqttClient()

    def bridge(self, *, demo=False, interval=0.25):
        return HomeAssistantMqttBridge(
            client=self.client,
            adapter=self.adapter,
            snapshot=self.snapshot.get,
            demo=demo,
            interval_seconds=interval,
            publisher=paho_publisher(self.client),
        )

    def test_publishes_read_only_discovery_and_ephemeral_live_state(self):
        bridge = self.bridge()
        bridge.start("192.168.1.10", 1883)
        try:
            self.assertEqual(self.client.connected_to, ("192.168.1.10", 1883, 30))
            self.assertEqual(
                self.client.will,
                (self.adapter.gateway_availability, "offline", 1, True),
            )
            self.assertTrue(await_condition(lambda: any(
                "/state/" in message[0] for message in self.client.snapshot()
            )))
            messages = self.client.snapshot()
            discovery = [m for m in messages if m[0].startswith("homeassistant/")]
            states = [m for m in messages if "/state/" in m[0]]
            self.assertEqual(len(discovery), 12)
            self.assertTrue(all(m[2:] == (1, True) for m in discovery))
            self.assertTrue(all(m[2:] == (1, False) for m in states))
            self.assertFalse(any("command" in m[0] for m in messages))
            configs = [json.loads(m[1]) for m in discovery]
            self.assertTrue(all("command_topic" not in config for config in configs))
        finally:
            bridge.stop()

    def test_disconnected_snapshot_marks_entities_offline_without_retaining_values(self):
        bridge = self.bridge()
        bridge.start("localhost")
        try:
            self.snapshot.disconnect()
            self.assertTrue(await_condition(lambda: any(
                message[0] == self.adapter.device_availability and message[1] == "offline"
                for message in self.client.snapshot()
            )))
            messages = self.client.snapshot()
            self.assertFalse(any(
                "/state/" in message[0] and message[3]
                for message in messages
            ))
        finally:
            bridge.stop()

    def test_demo_never_publishes_measurement_values(self):
        bridge = self.bridge(demo=True)
        bridge.start("localhost")
        try:
            self.assertTrue(await_condition(lambda: any(
                message[0] == self.adapter.device_availability and message[1] == "offline"
                for message in self.client.snapshot()
            )))
            messages = self.client.snapshot()
            self.assertFalse(any("/state/" in message[0] for message in messages))
            self.assertTrue(any(
                message[0] == self.adapter.device_availability and message[1] == "offline"
                for message in messages
            ))
        finally:
            bridge.stop()

    def test_transient_discovery_publish_failure_retries_without_broker_reconnect(self):
        self.client.failed_publications_remaining = 1
        bridge = self.bridge()
        output = io.StringIO()
        with redirect_stdout(output):
            bridge.start("localhost")
            try:
                self.assertTrue(await_condition(lambda: any(
                    "/state/" in message[0] for message in self.client.snapshot()
                )))
                discovery_attempts = [
                    message for message in self.client.snapshot()
                    if message[0].startswith("homeassistant/")
                ]
                self.assertGreater(len(discovery_attempts), 12)
                self.assertTrue(bridge.connected.is_set())
                self.assertTrue(bridge.discovery_ready.is_set())
            finally:
                bridge.stop()
        self.assertEqual(self.client.connected_to, ("localhost", 1883, 30))
        self.assertIn("retrying on the next interval", output.getvalue())

    def test_transient_state_publish_failure_retries_a_fresh_snapshot(self):
        bridge = self.bridge()
        output = io.StringIO()
        with redirect_stdout(output):
            bridge.start("localhost")
            try:
                self.assertTrue(await_condition(lambda: bridge.discovery_ready.is_set()))
                self.client.failed_publications_remaining = 1
                self.assertTrue(await_condition(lambda: any(
                    message[0] == f"{self.adapter.base}/state/pit_current"
                    for message in self.client.successful_messages
                )))
                self.assertTrue(bridge.connected.is_set())
                self.assertTrue(bridge.discovery_ready.is_set())
            finally:
                bridge.stop()
        self.assertEqual(self.client.connected_to, ("localhost", 1883, 30))
        self.assertIn("retrying on the next interval", output.getvalue())

    def test_shutdown_publishes_offline_and_stops_client_loop(self):
        bridge = self.bridge()
        bridge.start("localhost")
        bridge.stop()
        messages = self.client.snapshot()
        self.assertTrue(any(
            message[0] == self.adapter.gateway_availability and message[1] == "offline"
            and message[3]
            for message in messages
        ))
        self.assertTrue(self.client.disconnected)
        self.assertTrue(self.client.loop_stopped)
        self.assertTrue(all(result.waited for result in self.client.results[-8:]))

    def test_rejects_fast_publish_loop(self):
        with self.assertRaises(ValueError):
            self.bridge(interval=0.1)

    def test_broker_host_must_be_local(self):
        for host in ("localhost", "127.0.0.1", "192.168.1.5", "homeassistant.local", "fd00::20"):
            with self.subTest(host=host):
                self.assertEqual(local_broker_host(host), host)
        for host in ("mqtt.example.com", "8.8.8.8", "https://broker.local", "bad name.local"):
            with self.subTest(host=host), self.assertRaises(ValueError):
                local_broker_host(host)

    def test_client_id_is_stable_compact_and_does_not_expose_labels(self):
        first = stable_client_id("kitchen-pi", "patio-akorn")
        self.assertEqual(first, stable_client_id("kitchen-pi", "patio-akorn"))
        self.assertLessEqual(len(first), 23)
        self.assertNotIn("kitchen", first)
        self.assertNotIn("patio", first)
        self.assertNotEqual(first, stable_client_id("kitchen-pi", "garage-akorn"))

    def test_broker_reconnect_warning_is_sanitized_and_not_repeated(self):
        bridge = self.bridge()
        bridge.start("localhost")
        output = io.StringIO()
        try:
            bridge.connected.clear()
            with redirect_stdout(output):
                self.client.on_connect_fail(self.client, None)
                self.client.on_connect_fail(self.client, None)
            self.assertEqual(output.getvalue().count("MQTT broker unavailable"), 1)
            self.assertNotIn("password", output.getvalue().lower())
        finally:
            bridge.stop()


if __name__ == "__main__":
    unittest.main()
