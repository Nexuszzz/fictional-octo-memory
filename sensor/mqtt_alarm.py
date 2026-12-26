"""Connects an existing fire detector to Halo: listens to its MQTT alerts and reports them to POST /alarm.

It understands the messages of these ESP32 projects without any change to them:
  Nexuszzz/Yololagidetesksiapi   ESP32 flame and gas sensor, ESP32-CAM with YOLO
  Nexuszzz/projekmcudeteksiapi   ESP32-CAM with YOLO, checked by Gemini

    pip install paho-mqtt httpx
    MQTT_HOST=... MQTT_USER=... MQTT_PASSWORD=... HALO_URL=https://... ALARM_TOKEN=... SENSORS='{"A1B2": 7, "cam-1": 7}' python sensor/mqtt_alarm.py

SENSORS says which home each sensor hangs in. Passwords come from the environment, never from this file.
"""
from __future__ import annotations

import json
import os
import time

TOGETHER = 90  # seconds in which a camera and a sensor confirm each other
FIRE = ("fire", "flame", "fire_detected", "flame_detected")


class Detector:
    """Turns alerts into {"home": 7, "confirmed": true}, or None when a message is not about a fire."""

    def __init__(self, sensors: dict[str, int], now=time.monotonic):
        self.sensors, self.now = sensors, now
        self.seen: dict[int, dict[str, float]] = {}  # home -> kind of detector -> when

    def read(self, payload: bytes | str) -> dict | None:
        try:
            m = json.loads(payload)
            word = str(m.get("event") or m.get("alert") or "").lower()
        except (ValueError, AttributeError):
            return None
        home = self.sensors.get(str(m.get("camera_id") or m.get("camera") or m.get("id") or ""))
        if word not in FIRE or home is None:
            return None
        kind = "sensor" if str(m.get("src", "")).startswith("esp32") else "camera"
        times = self.seen.setdefault(home, {})
        times[kind] = self.now()
        both = all(self.now() - times.get(k, -1e9) <= TOGETHER for k in ("sensor", "camera"))
        return {"home": home, "confirmed": m.get("gemini_verified") is True or both}


def main() -> None:
    import httpx
    import paho.mqtt.client as mqtt

    env = os.environ
    detector = Detector({str(k): int(v) for k, v in json.loads(env["SENSORS"]).items()})
    url, headers = env["HALO_URL"].rstrip("/") + "/alarm", {"Authorization": "Bearer " + env["ALARM_TOKEN"]}
    if not url.startswith("https://"):
        raise SystemExit("HALO_URL must start with https://")

    def connected(client, *_):
        client.subscribe(env.get("MQTT_TOPIC", "lab/zaks/alert"), qos=1)
        print("listening", flush=True)

    def message(_client, _data, m):
        alarm = detector.read(m.payload)
        if not alarm:
            return
        for wait in (0, 1, 3):  # the alarm must get through a short network problem
            time.sleep(wait)
            try:
                r = httpx.post(url, json=alarm, headers=headers, timeout=5)
                print(f"home {alarm['home']}: HTTP {r.status_code}", flush=True)
                if r.status_code < 500:
                    return
            except httpx.HTTPError as error:
                print(f"home {alarm['home']}: {type(error).__name__}", flush=True)

    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2)
    if env.get("MQTT_USER"):
        client.username_pw_set(env["MQTT_USER"], env.get("MQTT_PASSWORD", ""))
    client.on_connect, client.on_message = connected, message
    client.connect(env["MQTT_HOST"], int(env.get("MQTT_PORT", "1883")), keepalive=30)
    client.loop_forever(retry_first_connection=True)


if __name__ == "__main__":
    main()
