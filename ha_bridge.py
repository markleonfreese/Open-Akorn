"""Optional outbound, read-only MQTT entity bridge for the local monitor."""

from __future__ import annotations

import hashlib
import ipaddress
import re
import threading
import time
from collections.abc import Callable

from ha_mqtt import HomeAssistantMqttAdapter, Publication


def local_broker_host(value: str) -> str:
    """Accept only loopback/private/link-local IPs or explicit mDNS names."""
    if not isinstance(value, str):
        raise ValueError("MQTT broker must use a local IP or .local hostname")
    host = value.strip()
    if not host or any(char in host for char in "/?#@"):
        raise ValueError("MQTT broker must use a local IP or .local hostname")
    if host.lower() == "localhost":
        return host
    try:
        address = ipaddress.ip_address(host)
    except ValueError:
        name = host[:-1] if host.endswith(".") else host
        labels = name.split(".")
        valid_labels = all(
            re.fullmatch(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?", label)
            for label in labels
        )
        if name.lower().endswith(".local") and valid_labels:
            return host
        raise ValueError("MQTT broker must use a local IP or .local hostname")
    if address.version == 4:
        allowed_networks = (
            ipaddress.ip_network("10.0.0.0/8"),
            ipaddress.ip_network("172.16.0.0/12"),
            ipaddress.ip_network("192.168.0.0/16"),
            ipaddress.ip_network("127.0.0.0/8"),
            ipaddress.ip_network("169.254.0.0/16"),
        )
    else:
        allowed_networks = (
            ipaddress.ip_network("::1/128"),
            ipaddress.ip_network("fc00::/7"),
            ipaddress.ip_network("fe80::/10"),
        )
    if any(address in network for network in allowed_networks):
        return host
    raise ValueError("MQTT broker must use a local IP or .local hostname")


def stable_client_id(gateway_id: str, device_id: str) -> str:
    """Build a stable compact client ID without disclosing human-readable labels."""
    identity = f"{gateway_id}:{device_id}".encode("utf-8")
    return f"oak-{hashlib.sha256(identity).hexdigest()[:16]}"


class HomeAssistantMqttBridge:
    """Publish monitor snapshots to Home Assistant without accepting commands.

    The injected publisher is called only for adapter-generated discovery,
    availability and measurement publications. No MQTT subscriptions exist.
    """

    def __init__(
        self,
        *,
        client,
        adapter: HomeAssistantMqttAdapter,
        snapshot: Callable[[], dict],
        demo: bool,
        interval_seconds: float = 1.0,
        publisher: Callable[[Publication], object],
    ):
        if interval_seconds < 0.25:
            raise ValueError("publish interval must be at least 0.25 seconds")
        self.client = client
        self.adapter = adapter
        self.snapshot = snapshot
        self.demo = bool(demo)
        self.interval_seconds = interval_seconds
        self.publisher = publisher
        self.connected = threading.Event()
        self.discovery_ready = threading.Event()
        self.stop_event = threading.Event()
        self.worker: threading.Thread | None = None
        self._broker_warning_shown = False

    def start(self, host: str, port: int = 1883) -> None:
        """Start Paho's reconnecting loop and periodic state publication."""
        host = local_broker_host(host)
        if not 1 <= port <= 65535:
            raise ValueError("MQTT broker port must be between 1 and 65535")
        self.client.will_set(
            self.adapter.last_will.topic,
            self.adapter.last_will.payload,
            qos=1,
            retain=True,
        )
        self.client.on_connect = self._on_connect
        self.client.on_connect_fail = self._on_connect_fail
        self.client.on_disconnect = self._on_disconnect
        self.client.connect_async(host, port, keepalive=30)
        self.client.loop_start()
        self.worker = threading.Thread(
            target=self._publish_loop,
            name="open-akorn-mqtt-publisher",
            daemon=True,
        )
        self.worker.start()

    def stop(self) -> None:
        """Publish offline state when possible, then close the broker loop."""
        self.stop_event.set()
        if self.worker is not None:
            self.worker.join(timeout=max(1.0, self.interval_seconds * 2))
        try:
            if self.connected.is_set():
                shutdown_deadline = time.monotonic() + 2.0
                for message in self.adapter.state(
                    {"state": "disconnected", "reading": None}, gateway_online=False,
                ):
                    result = self.publisher(message)
                    wait_for_publish = getattr(result, "wait_for_publish", None)
                    if wait_for_publish is not None:
                        wait_for_publish(timeout=max(0.0, shutdown_deadline - time.monotonic()))
        except (OSError, RuntimeError, ValueError):
            # The broker can disappear during shutdown; its Will covers that case.
            pass
        finally:
            self.client.disconnect()
            self.client.loop_stop()
            self.connected.clear()

    def _on_connect(self, client, userdata, connect_flags, reason_code, properties):
        del client, userdata, connect_flags, properties
        if reason_code != 0:
            self._warn_broker_unavailable()
            return
        # Keep discovery on the publisher worker. If a publish is temporarily
        # rejected while the broker connection remains up, the worker can retry
        # the complete retained config set instead of waiting for a reconnect.
        self.discovery_ready.clear()
        self.connected.set()

    def _on_connect_fail(self, client, userdata):
        del client, userdata
        self._warn_broker_unavailable()

    def _warn_broker_unavailable(self) -> None:
        self.connected.clear()
        self.discovery_ready.clear()
        if not self._broker_warning_shown:
            print(
                "MQTT broker unavailable; retrying. Check the local broker host, port, and access.",
                flush=True,
            )
            self._broker_warning_shown = True

    def _on_disconnect(self, client, userdata, disconnect_flags, reason_code, properties):
        del client, userdata, disconnect_flags, reason_code, properties
        self.connected.clear()
        self.discovery_ready.clear()
        if not self.stop_event.is_set():
            self._warn_broker_unavailable()

    def _warn_publish_retry(self) -> None:
        if not self._broker_warning_shown:
            print(
                "MQTT publish did not complete; retrying on the next interval.",
                flush=True,
            )
            self._broker_warning_shown = True

    def _publish_loop(self) -> None:
        while not self.stop_event.wait(self.interval_seconds):
            if not self.connected.is_set():
                continue
            try:
                if not self.discovery_ready.is_set():
                    for message in self.adapter.discovery():
                        self.publisher(message)
                    self.discovery_ready.set()
                    self._broker_warning_shown = False
                    continue
                for message in self.adapter.state(
                    self.snapshot(), demo=self.demo,
                ):
                    self.publisher(message)
            except OSError:
                # A failed PUBLISH does not necessarily mean the TCP/MQTT
                # connection dropped. Retry the same retained discovery set or
                # fresh snapshot on the next tick; on_disconnect owns link loss.
                if not self.discovery_ready.is_set():
                    self.discovery_ready.clear()
                self._warn_publish_retry()


def paho_publisher(client) -> Callable[[Publication], object]:
    """Create the MQTT 3.1.1 publisher callback used by the optional CLI path."""

    def publish(message: Publication) -> None:
        result = client.publish(
            message.topic,
            message.payload,
            qos=1,
            retain=message.retain,
        )
        if result.rc != 0:
            raise OSError(f"MQTT publish failed with result code {result.rc}")
        return result

    return publish
