"""Every sentence Halo says in English. Numbers are written as words, as Twilio advises for speech."""
from __future__ import annotations

from .plan import Action, Verb, merge

CODE = "en-US"
NAME = "English"
HINTS = "everyone is out,still inside,trapped,upstairs,cannot walk,who is still inside,house,next,all clear,take off,land,stop,forward,back,left,right,turn left,turn right,meters,what do you see,view code,Halo"

TEXT = {
    "greeting": "This is Halo, training mode. No real emergency.",
    "first": "Fire at house {fire}. You live in house {you}. Is everyone in your home out?",
    "first_live": "This is Halo, your fire alarm. There is a fire at house {fire}. Get out now. Is everyone in your home out?",
    "first_neighbor": "This is Halo, the fire alarm. There is a fire near house {you}, and nobody answers there. Do you know if everyone from house {you} is out?",
    "report_ask": "This is Halo. Do you want to report a fire at your home? Press one for yes.",
    "report_started": "I am calling everyone in your alley. Call the fire service on one one three. Is everyone in your home out?",
    "warden_ask": "This is Halo. A sensor reports a fire at house {fire}. Is it real? Press one for yes, two for a false alarm.",
    "warden_yes": "I am calling every home now. Please call the fire service on one one three.",
    "warden_no": "Thank you. I will not call anyone.",
    "no_fire": "There is no fire on my list right now.",
    "r_again": "Press one if everyone is out. Press two if someone is still inside.",
    "r_count": "How many people are with you now, counting yourself?",
    "r_short": "My list says {people} for your home, so {missing} may still be inside. Can they get out alone?",
    "r_inside_count": "How many are still inside?",
    "r_walk": "Can they get out alone?",
    "r_room": "Which room or floor?",
    "r_trapped": "Close the door against the smoke, and stay by a window. Which room are you in?",
    "r_told": "The firefighters will hear this first. Stay outside, and do not go back in.",
    "r_told_trapped": "The firefighters will hear this first. Stay low, by the window.",
    "r_out": "Good. Stay outside, and do not go back in.",
    "r_away_sure": "So nobody is in your home right now?",
    "r_away": "Good. Please stay away until the fire is out.",
    "r_confused": "I could not understand you. Your home stays on the firefighters' list.",
    "r_silence": "Are you there? Press one if everyone is out, two if someone is inside.",
    "role_change": "Now you are the firefighter. Ask me: who is still inside?",
    "b_ready": "Halo, for firefighters. Fire at house {fire}. Ask me: who is still inside?",
    "code_again": "To watch this live, open the website and type {code}.",
    "b_hint": "Ask me: who is still inside? Or send the drone: check the alley ahead, two meters.",
    "b_open": "{homes} still open.",
    "b_next": "Say next for the next one.",
    "b_last": "That was the last one.",
    "b_none": "Every home says it is empty. Please still check.",
    "b_clear_ask": "House {n}, everyone is out. Is that right?",
    "b_cleared": "House {n} is closed.",
    "b_kept": "House {n} stays open.",
    "b_no_home": "There is no house {n} on my list.",
    "drone_locked": "The drone is not connected. Press star and type your PIN.",
    "greeting_code": "Your view code is {code}.",
    "other_language": "For English, press eight.",
    "language": "English it is.",
    "again": "I'm back.",
    "help": "Ask who is still inside. Or send the drone: check the alley ahead, two meters.",
    "chat": "I'm listening.",
    "not_understood": "I did not get that. Ask who is still inside, or say forward one meter.",
    "key": "Press one for who is inside. For the drone: zero stops, nine lands, five looks.",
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
    "full": "All training lines are busy right now. Please call again in a few minutes.",
    "cap": "Halo has used its training time for today. Please call again tomorrow.",
    "lost": "The connection was lost. The drone lands by itself. Please call again.",
    # AI
    "thinking_slow": "My helper is slow right now. You can still ask who is inside, or say forward one meter.",
    "not_allowed": "That is outside what I may fly.",
    "vision_down": "I took a picture, but I can't describe it right now.",
    "vision_none": "I took a picture, but no vision service is set up.",
    "cannot_judge": "I can't judge if the way is safe.",
    "training_description": "Training description.",
    "seen": "I see {things}.",
    "seen_nothing": "I see only house walls and the night sky.",
    "unclear": "I can't see behind the smoke or inside the homes.",
    # Real drone
    "pin_ask": "Type your PIN, then the hash key.",
    "pin_wrong": "That PIN is wrong.",
    "pin_locked": "Too many wrong PINs. This call stays in training mode.",
    "training_only": "This number can only use training mode.",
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
    "motorbikes": "parked motorbikes",
    "cart": "a food cart",
    "drums": "water drums",
    "cables": "cables hanging low",
    "fire": "a burning house with thick smoke",
    "post": "the neighbourhood post",
    "truck": "a fire truck at the main road",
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


# ---- homes, for firefighters ------------------------------------------------------------------------------

NEEDS = {"cannot_walk": "cannot walk", "cannot_hear": "cannot hear the phone"}
ROOMS = {"upstairs": "upstairs"}


def people(n: int) -> str:
    return "one person" if n == 1 else f"{number(n)} people"


def homes(n: int) -> str:
    return "One home is" if n == 1 else f"{number(n).capitalize()} homes are"


def home_report(e) -> str:
    """What is known about one home, always as what somebody said. Two short sentences at most."""
    h, name = e.home, f"House {number(e.home.n)}"
    if e.status.value in ("help", "inside"):
        who = people(e.inside) if e.inside else "somebody"
        text = f"{name}: {who} inside" + (f", {ROOMS.get(e.room, e.room)}" if e.room else "") + (", cannot get out alone." if e.status.value == "help" else ".")
        return text + (" The door opens outward." if h.door == "outward" else "")
    if e.status.value == "no_answer":
        need = f" {people(h.people).capitalize()} lives there and {NEEDS[h.needs]}." if h.needs and h.people == 1 else f" {people(h.people).capitalize()} {'lives' if h.people == 1 else 'live'} there."
        return f"{name} does not answer.{need}"
    if e.status.value == "out":
        return f"{name} says everyone is out."
    if e.status.value == "away":
        return f"{name} says nobody was home."
    return f"{name}: I am still calling." if e.status.value == "calling" else f"{name}: not called yet."
