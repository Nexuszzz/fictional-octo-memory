"""Connects LoRaWAN sensors in the peat to Halo: listens to their uplinks over MQTT and reports heat to POST /alarm.

It understands the JSON of ChirpStack ("object") and The Things Stack ("uplink_message.decoded_payload"). The decoded
payload needs any of these numbers:
    water_cm     water table, centimeters below the surface
    temp_c       temperature in the peat
    smoke_ppm    smoke or carbon monoxide near the ground

    pip install paho-mqtt httpx
    MQTT_HOST=... MQTT_USER=... MQTT_PASSWORD=... HALO_URL=https://... ALARM_TOKEN=... NODES='{"a84041ffff1a2b3c": 2}' python sensor/lora_alarm.py

NODES says which sensor of the village list each device is. Passwords come from the environment, never from this file.
"""
from __future__ import annotations

import json
import os
import time

HOT, SMOKE = 50.0, 100.0  # one of them raises an alarm; both together confirm it
DRY = 40.0  # peat with its water table deeper than this burns easily
QUIET = 600  # seconds between two alarms of the same sensor


class Field:
    """Turns uplinks into {"node": 2, "confirmed": false}, or None when there is nothing to report."""

    def __init__(self, nodes: dict[str, int], now=time.monotonic):
        self.nodes, self.now = {k.lower(): v for k, v in nodes.items()}, now
        self.told: dict[int, tuple[float, bool]] = {}  # node -> (when, confirmed)

    def read(self, payload: bytes | str) -> dict | None:
        try:
            m = json.loads(payload)
            device = m.get("deviceInfo", {}).get("devEui") or m.get("end_device_ids", {}).get("dev_eui") or ""
            values = m.get("object") or m.get("uplink_message", {}).get("decoded_payload") or {}
            node = self.nodes.get(str(device).lower())
            value = {k: float(values[k]) for k in ("water_cm", "temp_c", "smoke_ppm") if values.get(k) is not None}
        except (ValueError, TypeError, AttributeError):
            return None
        hot, smoke = value.get("temp_c", 0) >= HOT, value.get("smoke_ppm", 0) >= SMOKE
        if node is None or not (hot or smoke):
            return None
        confirmed = hot and smoke and value.get("water_cm", DRY) >= DRY
        when, before = self.told.get(node, (-1e9, False))
        if self.now() - when < QUIET and (before or not confirmed):
            return None
        self.told[node] = (self.now(), confirmed)
        return {"node": node, "confirmed": confirmed}


def main() -> None:
    import httpx
    import paho.mqtt.client as mqtt

    env = os.environ
    field = Field({str(k): int(v) for k, v in json.loads(env["NODES"]).items()})
    url, headers = env["HALO_URL"].rstrip("/") + "/alarm", {"Authorization": "Bearer " + env["ALARM_TOKEN"]}
    if not url.startswith("https://"):
        raise SystemExit("HALO_URL must start with https://")

    def connected(client, *_):
        client.subscribe(env.get("MQTT_TOPIC", "application/+/device/+/event/up"), qos=1)
        print("listening", flush=True)

    def message(_client, _data, m):
        alarm = field.read(m.payload)
        if not alarm:
            return
        for wait in (0, 1, 3):  # the alarm must get through a short network problem
            time.sleep(wait)
            try:
                r = httpx.post(url, json=alarm, headers=headers, timeout=5)
                print(f"sensor {alarm['node']}: HTTP {r.status_code}", flush=True)
                if r.status_code < 500:
                    return
            except httpx.HTTPError as error:
                print(f"sensor {alarm['node']}: {type(error).__name__}", flush=True)

    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2)
    if env.get("MQTT_USER"):
        client.username_pw_set(env["MQTT_USER"], env.get("MQTT_PASSWORD", ""))
    client.on_connect, client.on_message = connected, message
    client.connect(env["MQTT_HOST"], int(env.get("MQTT_PORT", "1883")), keepalive=30)
    client.loop_forever(retry_first_connection=True)


if __name__ == "__main__":
    main()
