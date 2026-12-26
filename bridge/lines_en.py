"""Every sentence Halo Drone says in English. Numbers are written as words, as Twilio advises for speech."""
from __future__ import annotations

from .plan import Action, Verb, merge

CODE = "en-US"
NAME = "English"
HINTS = "take off,land,stop,forward,back,left,right,up,down,turn around,turn left,turn right,meters,centimeters,feet,what do you see,look,view code,Halo Drone"

TEXT = {
    "greeting": "Halo Drone, training mode. Where should I fly? Press zero to stop.",
    "greeting_code": "Your view code is {code}.",
    "other_language": "For English, press two.",
    "language": "English it is. Where should I fly?",
    "again": "I'm back. Where should I fly?",
    "help": "Say, for example, check the road ahead, two meters. Press five to look, zero to stop, nine to land.",
    "chat": "I'm listening. Where should I fly?",
    "not_understood": "I did not get that. Say, for example, forward one meter.",
    "key": "Press zero to stop, nine to land, or five to look.",
    "ask_unit": "{number} centimeters or {number} meters?",
    "ask_distance": "How far {way}?",
    "ask_direction": "{distance}, which way?",
    "ask_side": "Turn left or right?",
    "ask_turn_or_slide": "Turn, or slide sideways {distance}?",
    "going": "{actions}.",
    "after_this": "After this step: {actions}.",
    "queue_full": "One plan at a time. Say stop to change it.",
    "looking": "Let me look.",
    "arrived": "Done. I'm {distance} from the start.",
    "arrived_start": "Done. I'm at the start point.",
    "stopping": "Stopping after this step, one meter at most.",
    "stopped": "Stopped. I'm holding still.",
    "holding": "I'm holding still.",
    "on_ground": "I'm on the ground, not moving.",
    "landing": "Landing now.",
    "landing_battery": "The battery is low, so I'm landing.",
    "landing_silence": "I can't hear you, so I'm landing.",
    "landing_time": "This call is out of time, so I'm landing.",
    "landing_already": "I'm already landing.",
    "landed": "The drone is on the ground.",
    "land_failed": "I can't confirm the landing. Please watch the drone.",
    "contact_lost": "I lost contact with the drone's phone. It lands by itself after four seconds.",
    "status_ground": "I'm on the ground. The battery is at {battery} percent.",
    "status_air": "I'm {height} up and {distance} from the start. The battery is at {battery} percent.",
    "camera": "The camera only looks straight ahead. I can turn left or right.",
    "code": "Your view code is {code}.",
    "no_code": "There is no view code for the real drone.",
    "bye": "Goodbye. Stay safe.",
    "bye_time": "That was our five minutes. Please call again.",
    "bye_silence": "I can't hear anyone, so I'm hanging up. Please call again.",
    "still_there": "Are you still there? I land in thirty seconds.",
    "time_warning": "Thirty seconds left on this call.",
    "full": "All training drones are in the air right now. Please call again in a few minutes.",
    "cap": "Halo Drone has used its flying time for today. Please call again tomorrow.",
    "lost": "The connection was lost. The drone lands by itself. Please call again.",
    # AI
    "thinking_slow": "My helper is slow right now. The basic commands still work, like forward one meter.",
    "not_allowed": "That is outside what I may fly.",
    "vision_down": "I took a picture, but I can't describe it right now.",
    "vision_none": "I took a picture, but no vision service is set up.",
    "cannot_judge": "I can't judge if the way is passable.",
    "training_description": "Training description.",
    "seen": "I see {things}.",
    "seen_nothing": "I see only flood water and the evening sky.",
    "unclear": "How deep the water is stays unclear.",
    # Real drone
    "pin_ask": "Type your PIN, then the hash key.",
    "pin_wrong": "That PIN is wrong.",
    "pin_locked": "Too many wrong PINs. This call stays in training mode.",
    "training_only": "This number can only fly the training drone.",
    "land_first": "Land the drone first.",
    "real_off": "The PIN is right, but the drone's phone is not connected.",
    "real_busy": "Someone else is using the real drone.",
    "real_wait": "Real drone. The operator on site must now press Izinkan.",
    "real_ready": "The operator allows this flight. Say take off when you are ready.",
    "real_not_armed": "The operator on site has not allowed this flight yet.",
    "real_takeoff_first": "The drone is on the ground. Say take off first.",
}

# Why a plan was refused before it started.
REFUSED = {
    "too_long": "That is too far for one sentence. Three meters at most.",
    "step_size": "The smallest move is twenty centimeters.",
    "too_high": "That is too high. My limit is one and a half meters.",
    "too_low": "That is too low. I stay above thirty centimeters, or I land.",
    "too_far": "That is outside my circle. I stay within five meters of the start.",
    "battery_low": "The battery is too low for that.",
    "not_flying": "I'm on the ground. Say take off first.",
    "already_flying": "I'm already in the air.",
}
# Why a step failed while flying.
FAILED = {
    "no_app": "I lost contact with the drone's phone. It lands by itself after four seconds.",
    "no_answer": "The drone did not answer, so I stopped the plan.",
    "not_armed": "The operator on site has not allowed this flight.",
    "old_frame": "The camera picture is too old. Please ask again.",
    "no_picture": "I got no picture from the camera.",
}
FAILED_OTHER = "That step did not work, so I stopped the plan."

THINGS = {
    "branch": "a large branch in the water",
    "bridge": "a small wooden bridge with two missing planks",
    "fence": "a bamboo fence",
    "house": "a flooded house",
    "boat": "a wooden boat",
    "pole": "a leaning power pole",
    "sandbags": "a row of sandbags",
    "banana": "banana trees",
    "tent": "the relief tent",
}
SIDES = {"left": "on the left", "center": "ahead", "right": "on the right"}

_ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split()
_TENS = "- - twenty thirty forty fifty sixty seventy eighty ninety".split()


def number(n: float) -> str:
    if n != int(n):
        whole, part = f"{n:.1f}".split(".")
        return f"{number(int(whole))} point {_ONES[int(part)]}"
    n = int(n)
    if n < 0 or n > 999:
        return str(n)
    if n < 20:
        return _ONES[n]
    if n < 100:
        return _TENS[n // 10] + (" " + _ONES[n % 10] if n % 10 else "")
    return f"{_ONES[n // 100]} hundred" + (" " + number(n % 100) if n % 100 else "")


def distance(cm: float) -> str:
    cm = int(round(cm))
    if cm == 50:
        return "half a meter"
    if cm < 100:
        return f"{number(cm)} centimeters"
    if cm == 100:
        return "one meter"
    if cm % 100 == 50:
        return f"{number(cm // 100)} and a half meters"
    return f"{number(round(cm / 100, 1))} meters"


def digits(code: str) -> str:
    return ", ".join(_ONES[int(c)] for c in code)


WAYS = {Verb.FORWARD: "forward", Verb.BACK: "back", Verb.LEFT: "left", Verb.RIGHT: "right", Verb.UP: "up", Verb.DOWN: "down"}


def action(a: Action) -> str:
    if a.verb in WAYS:
        return f"{WAYS[a.verb]} {distance(a.amount)}"
    if a.verb in (Verb.CW, Verb.CCW):
        if a.amount == 180:
            return "turn around"
        if a.amount == 360:
            return "one full turn"
        side = "right" if a.verb == Verb.CW else "left"
        return f"turn {side}" if a.amount == 90 else f"turn {side} {number(a.amount)} degrees"
    return {Verb.TAKEOFF: "take off", Verb.LAND: "land", Verb.LOOK: "look"}[a.verb]


def actions(items) -> str:
    parts = [action(a) for a in merge(items)]
    text = parts[0] if len(parts) == 1 else ", ".join(parts[:-1]) + ", then " + parts[-1]
    return text[0].upper() + text[1:]


def seen(things) -> str:
    if not things:
        return TEXT["seen_nothing"]
    parts = [f"{THINGS[name]} {SIDES[side]}" for name, side in things]
    return TEXT["seen"].format(things=parts[0] if len(parts) == 1 else ", ".join(parts[:-1]) + " and " + parts[-1])
