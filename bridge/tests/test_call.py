"""Whole phone calls against the simulator and a pretend phone app."""
import asyncio
import json
import logging

import pytest

from bridge.tests.helpers import OWNER, App, FakeBrain, Phone


async def test_the_one_line_pitch():
    async with Phone() as p:
        await p.say("check the ground ahead, two meters")
        await p.quiet()
        assert p.flown == ["takeoff", "forward 100", "forward 100"]
        assert "Take off, forward two meters, then look." in p.spoken
        assert "Training description." in p.spoken and "smoke rising from the ground" in p.spoken


async def test_stop_during_the_first_step_flies_exactly_one_step():
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        p.call.drone.received.clear()
        await p.say("Go forward three meters")
        await p.until(lambda: p.flown == ["forward 100"])
        await p.say("stop")
        await p.quiet()
        await asyncio.sleep(0.1)
        assert p.flown == ["forward 100"]
        assert p.call.drone.pose.y == pytest.approx(100)
        assert "Stopping after this step" in p.spoken and "Stopped" in p.spoken


async def test_half_a_transcript_is_enough_to_stop():
    async with Phone() as p:
        await p.say("take off and go forward three meters")
        await p.until(lambda: "forward 100" in p.flown)
        await p.say("sto", last=False)
        await p.say("stop", last=False)
        await p.say("stop stop", last=False)
        await p.say("Stop, stop!")
        await p.quiet()
        assert p.flown.count("forward 100") == 1
        assert p.spoken.count("Stopping after this step") == 1


async def test_unfinished_speech_never_moves_the_drone():
    async with Phone() as p:
        await p.say("go forward two meters", last=False)
        await p.say("land", last=False)
        await asyncio.sleep(0.05)
        assert p.flown == []


@pytest.mark.parametrize("keys, word", [("0", "Stopping"), ("9", "Landing")])
async def test_keys_stop_and_land(keys, word):
    async with Phone() as p:
        await p.say("take off and go forward three meters")
        await p.until(lambda: "forward 100" in p.flown)
        await p.press(keys)
        await p.quiet()
        assert p.flown.count("forward 100") == 1 and word in p.spoken
        assert p.call.airborne == (keys == "0")


async def test_land_interrupts_and_cancels_the_rest():
    async with Phone() as p:
        await p.say("take off and go forward three meters")
        await p.until(lambda: "forward 100" in p.flown)
        await p.say("land!")
        await p.quiet()
        assert not p.call.airborne and p.flown[-1] == "land" and "on the ground" in p.spoken


async def test_one_plan_can_wait_and_stop_clears_it():
    async with Phone() as p:
        await p.say("take off and go forward one meter")
        await p.until(lambda: "forward 100" in p.flown)
        await p.say("turn left")
        await p.say("go back one meter")
        assert "After this step: turn left." in p.spoken and "One plan at a time" in p.spoken
        await p.quiet()
        assert p.flown[-1] == "ccw 90"
        await p.say("go forward two meters")
        await p.until(lambda: p.flown[-1] == "forward 100")
        await p.say("turn right")
        await p.press("0")
        await p.quiet()
        assert p.flown[-1] == "forward 100"


async def test_asks_for_the_unit_then_flies():
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        await p.say("go forward fifty")
        assert "Fifty centimeters or fifty meters?" in p.spoken
        await p.say("centimeters")
        await p.quiet()
        assert p.flown[-1] == "forward 50"


async def test_asks_again_once_and_then_gives_up():
    async with Phone() as p:
        await p.say("go forward")
        await p.say("purple")
        assert p.spoken.count("How far forward?") == 2
        await p.say("two meters")
        await p.quiet()
        assert p.flown == ["takeoff", "forward 100", "forward 100"]


@pytest.mark.parametrize("text, why", [
    ("go forward four meters", "Three meters at most"), ("go forward 500 meters", "Three meters at most"),
    ("go forward ten centimeters", "twenty centimeters"), ("go up one meter", "too high"), ("go down 60 centimeters", "too low"),
])
async def test_refuses_before_the_first_step(text, why):
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        await p.say(text)
        await p.quiet()
        assert p.flown == ["takeoff"] and why in p.spoken


async def test_stays_inside_the_circle():
    async with Phone() as p:
        await p.say("go forward three meters")
        await p.quiet()
        await p.say("go forward two meters")
        await p.quiet()
        await p.say("go forward a bit")
        assert "within five meters" in p.spoken and p.call.drone.pose.y == pytest.approx(500)


async def test_interrupt_silences_but_does_not_stop(monkeypatch):
    monkeypatch.setattr("bridge.land.picture", lambda *_: b"\xff\xd8\xff")
    brain = FakeBrain(delay=0.2)
    async with Phone(brain) as p:
        await p.say("go forward two meters and look")
        await p.until(lambda: "forward 100" in p.flown)
        await p.call.receive({"type": "interrupt", "utteranceUntilInterrupt": "Take", "durationUntilInterruptMs": 200})
        await p.until(lambda: brain.pictures)
        await p.call.receive({"type": "interrupt", "utteranceUntilInterrupt": "", "durationUntilInterruptMs": 0})
        await p.quiet()
        assert p.flown.count("forward 100") == 2 and "Smoke rises" not in p.spoken


async def test_key_eight_switches_between_the_languages():
    async with Phone() as p:
        await p.press("8")
        assert p.sent[0]["type"] == "language" and p.sent[0]["transcriptionLanguage"] == p.sent[0]["ttsLanguage"] == "id-ID"
        await p.say("maju dua meter")
        await p.quiet()
        assert "Lepas landas, lalu maju dua meter." in p.spoken
        await p.press("8")
        assert p.call.lang == "en" and "forward" in p.call.lines.TEXT["not_understood"]


async def test_the_greeting_says_that_it_is_training_and_reads_the_code():
    p = Phone()
    await p.call.attach(p.receive)
    assert "training mode. No real emergency" in p.sent[0]["token"]
    assert p.call.lines.digits(p.call.code) in p.sent[1]["token"]
    assert p.sent[2]["lang"] == "id-ID" and "Tekan delapan" in p.sent[2]["token"]
    assert "A sensor in the peat reports heat" in p.sent[3]["token"]
    p.call.incident.close()


# ---- every way a call can end puts the drone on the ground -----------------------------------------------

async def test_a_dropped_call_lands_after_the_grace_period():
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        p.call.detach(p.receive)
        await asyncio.sleep(0.15)
        assert p.call.airborne  # Twilio may still come back
        await p.until(lambda: not p.call.airborne)


async def test_a_reconnect_in_time_keeps_the_flight():
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        p.call.detach(p.receive)
        assert p.hub.open("CA1", "wrong ticket", True) is None and p.hub.open("CA1", p.call.ticket, False) is None
        assert p.hub.open("CA1", p.call.ticket, True) is p.call
        await p.call.attach(p.receive, True)
        await asyncio.sleep(0.5)
        assert p.call.airborne and "I'm back" in p.spoken


async def test_hanging_up_lands_and_frees_the_line():
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        await p.call.hung_up()
        await asyncio.wait_for(p.call.ended.wait(), 3)
        assert not p.call.airborne and not p.hub.calls and not p.hub.codes


async def test_silence_warns_then_lands_then_hangs_up():
    async with Phone(silence=0.6, silence_warning=0.3) as p:
        await p.say("take off")
        await p.until(lambda: "Are you still there?" in p.spoken)
        await p.until(lambda: "can't hear you, so I'm landing" in p.spoken)
        await asyncio.wait_for(p.call.ended.wait(), 4)
        assert not p.call.airborne and json.loads(p.sent[-1]["handoffData"])["say"] == "bye_silence"


async def test_the_time_limit_lands_before_hanging_up():
    async with Phone(call_seconds=0.5) as p:
        await p.say("take off")
        await asyncio.wait_for(p.call.ended.wait(), 4)
        assert not p.call.airborne and p.sent[-1]["type"] == "end" and json.loads(p.sent[-1]["handoffData"])["say"] == "bye_time"


async def test_a_low_battery_lands():
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        p.call.drone._flown = 7.8 * 80
        await p.until(lambda: not p.call.airborne)
        assert "battery is low" in p.spoken


async def test_shutting_down_the_server_lands_everyone():
    async with Phone() as p:
        await p.say("take off")
        await p.quiet()
        await p.hub.close()
        assert not p.call.airborne


# ---- the real drone ---------------------------------------------------------------------------------------

async def pin(p, digits="4826"):
    await p.press("*" + digits + "#")


async def test_a_stranger_cannot_reach_the_real_drone_even_with_the_pin():
    for caller in ("+15550001111", "client:guest-1", "anonymous", ""):
        async with Phone(caller=caller) as p:
            app = App(p.hub)
            await pin(p)
            await p.say("take off")
            await p.quiet()
            assert not p.call.real and app.commands == [] and "only use training mode" in p.spoken


async def test_the_owner_needs_pin_and_permission():
    async with Phone(caller=OWNER) as p:
        app = App(p.hub, armed=False)
        await pin(p, "1111")
        assert not p.call.real and "wrong" in p.spoken
        await pin(p)
        assert p.call.real and "press Izinkan" in p.spoken
        await p.say("take off")
        assert app.commands == [] and "has not allowed" in p.spoken
        app.armed = True
        app.state()
        await p.until(lambda: "Say take off when you are ready" in p.spoken)
        await p.say("go forward one meter")
        assert app.commands == [] and "Say take off first" in p.spoken  # nothing is added for the real drone
        await p.say("take off")
        await p.quiet()
        await p.say("go forward two meters")
        await p.quiet()
        await p.say("land")
        await p.quiet()
        assert app.commands == ["takeoff", "forward 100", "forward 100", "land"]
        await p.say("take off")  # permission ended with the landing
        assert app.commands[-1] == "land"


async def test_three_wrong_pins_lock_the_number_across_calls():
    async with Phone(caller=OWNER) as p:
        App(p.hub)
        for _ in range(3):
            await pin(p, "0000")
        await pin(p)
        assert not p.call.real and "Too many wrong PINs" in p.spoken
        async with Phone(caller=OWNER, hub=p.hub) as again:
            await pin(again)
            assert not again.call.real


async def test_pin_digits_are_never_written_down(caplog, capsys):
    caplog.set_level(logging.DEBUG)
    async with Phone(caller=OWNER) as p:
        App(p.hub)
        await pin(p)
        everything = json.dumps(p.call.events) + p.spoken + caplog.text + "".join(capsys.readouterr())
        assert "4826" not in everything and OWNER not in everything


async def test_the_real_drone_serves_one_caller():
    async with Phone(caller=OWNER) as p:
        App(p.hub)
        await pin(p)
        async with Phone(caller=OWNER, hub=p.hub) as other:
            await pin(other)
            assert not other.call.real and "Someone else" in other.spoken


async def test_switching_to_the_real_drone_removes_the_view_code():
    async with Phone(caller=OWNER) as p:
        App(p.hub)
        code = p.call.code
        assert p.hub.watched(code) is p.call
        await pin(p)
        assert p.hub.watched(code) is None and not p.hub.codes


async def test_a_silent_app_is_noticed_and_nothing_is_retried():
    async with Phone(caller=OWNER) as p:
        app = App(p.hub)
        await pin(p)
        await p.say("take off")
        await p.quiet()
        app.answers = False
        p.hub.app.detach()
        await p.until(lambda: "lost contact" in p.spoken)
        before = list(app.commands)
        await p.say("go forward one meter")
        await p.quiet()
        assert app.commands == before


async def test_every_step_is_checked_again_with_fresh_telemetry():
    async with Phone(caller=OWNER) as p:
        app = App(p.hub)
        await pin(p)
        await p.say("take off")
        await p.quiet()
        await p.say("go forward one meter, then up fifty centimeters")  # fine at 80 cm when it was said
        app.height = 130  # but the drone drifts up during the first step
        await p.quiet()
        assert app.commands == ["takeoff", "forward 100"] and "too high" in p.spoken


async def test_old_or_broken_pictures_are_refused():
    brain = FakeBrain()
    async with Phone(brain, caller=OWNER) as p:
        app = App(p.hub)
        await pin(p)
        app.age = 1001
        await p.say("look")
        await p.quiet()
        assert "too old" in p.spoken and not brain.pictures
        app.age, app.jpeg = 50, b"GIF89a"
        await p.say("look")
        await p.quiet()
        assert "no picture" in p.spoken and not brain.pictures


async def test_the_real_drone_never_gets_a_canned_description():
    async with Phone(caller=OWNER) as p:
        App(p.hub)
        await pin(p)
        await p.press("5")
        await p.quiet()
        assert "no vision service" in p.spoken and "Training description" not in p.spoken
