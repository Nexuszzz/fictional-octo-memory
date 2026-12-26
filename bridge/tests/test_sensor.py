"""The MQTT connector against the exact messages of the existing ESP32 projects."""
import importlib.util
import json
from pathlib import Path

import pytest

spec = importlib.util.spec_from_file_location("mqtt_alarm", Path(__file__).parents[2] / "sensor/mqtt_alarm.py")
mqtt_alarm = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mqtt_alarm)

FLAME = {"id": "A1B2", "src": "esp32_flame", "alert": "flame", "t": 31.2, "h": 60, "gasA": 900, "gasMv": 700}
YOLO = {"id": "cam-1", "src": "yolo", "alert": "flame_detected", "conf": 0.8}
CHECKED = {"event": "fire_detected", "source": "fire_detector_vps", "timestamp": 1, "camera_id": "cam-1", "yolo_confidence": 0.7, "gemini_verified": True, "gemini_score": 0.9}


@pytest.fixture
def detector():
    clock = [0.0]
    d = mqtt_alarm.Detector({"A1B2": 7, "cam-1": 7, "cam-2": 9}, lambda: clock[0])
    d.clock = clock
    return d


def test_one_detector_alone_is_not_confirmed(detector):
    assert detector.read(json.dumps(FLAME)) == {"home": 7, "confirmed": False}
    assert detector.read(json.dumps({**CHECKED, "gemini_verified": False, "camera_id": "cam-2"})) == {"home": 9, "confirmed": False}


def test_a_checked_picture_is_confirmed(detector):
    assert detector.read(json.dumps(CHECKED)) == {"home": 7, "confirmed": True}


def test_a_sensor_and_a_camera_in_the_same_home_confirm_each_other(detector):
    detector.read(json.dumps(FLAME))
    detector.clock[0] = 60
    assert detector.read(json.dumps(YOLO)) == {"home": 7, "confirmed": True}
    detector.clock[0] = 60 + 91
    assert detector.read(json.dumps(FLAME)) == {"home": 7, "confirmed": False}


@pytest.mark.parametrize("other", [b"", b"{", b"[]", b'"x"', b'{"event":"heartbeat","id":"A1B2"}', b'{"event":"fire_detected","camera_id":"unknown"}', b'{"alert":"flame"}'])
def test_everything_else_is_ignored(detector, other):
    assert detector.read(other) is None
