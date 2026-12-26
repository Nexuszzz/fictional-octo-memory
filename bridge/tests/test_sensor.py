"""LoRaWAN sensors in the peat: only heat or smoke raises an alarm, and only both together confirm it."""
import json

import pytest

from sensor.lora_alarm import QUIET, Field

NODE = "a84041ffff1a2b3c"


def chirpstack(**values):
    return json.dumps({"deviceInfo": {"devEui": NODE}, "object": values})


def things(**values):
    return json.dumps({"end_device_ids": {"dev_eui": NODE.upper()}, "uplink_message": {"decoded_payload": values}})


@pytest.mark.parametrize("message", [chirpstack, things])
def test_heat_is_an_alarm_and_heat_with_smoke_confirms_it(message):
    assert Field({NODE: 2}).read(message(water_cm=62, temp_c=71)) == {"node": 2, "confirmed": False}
    assert Field({NODE: 2}).read(message(water_cm=62, temp_c=71, smoke_ppm=240)) == {"node": 2, "confirmed": True}
    assert Field({NODE: 2}).read(message(water_cm=5, temp_c=71, smoke_ppm=240)) == {"node": 2, "confirmed": False}  # wet peat hardly burns


@pytest.mark.parametrize("payload", [
    "", "no json", "[]", "{}", "null", chirpstack(water_cm=90), chirpstack(temp_c=31), chirpstack(temp_c="hot"), chirpstack(temp_c=None), json.dumps({"object": {"temp_c": 90}}),
    json.dumps({"deviceInfo": {"devEui": "other"}, "object": {"temp_c": 90}}), json.dumps({"deviceInfo": "x"}),
])
def test_everything_else_is_ignored(payload):
    assert Field({NODE: 2}).read(payload) is None


def test_the_same_sensor_does_not_repeat_itself_but_may_confirm():
    clock = [0.0]
    field = Field({NODE: 2}, lambda: clock[0])
    assert field.read(chirpstack(temp_c=60)) and field.read(chirpstack(temp_c=61)) is None
    assert field.read(chirpstack(temp_c=61, smoke_ppm=300)) == {"node": 2, "confirmed": True}
    assert field.read(chirpstack(temp_c=61, smoke_ppm=300)) is None
    clock[0] = QUIET + 1
    assert field.read(chirpstack(temp_c=61))
