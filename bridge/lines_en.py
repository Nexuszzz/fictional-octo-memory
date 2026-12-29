"""Every sentence Halo says in English. Numbers are written as words, as Twilio advises for speech."""
from __future__ import annotations

from .locate import compass, rounded
from .plan import Action, Verb, merge

CODE = "en-US"
NAME = "English"
HINTS = "smoke,I smell smoke,no smoke,behind the old tree,mosque,water tower,pump house,palm block,bridge,railway crossing,housing estate,river,warehouse,canal,forest,farm house,woods,stream,lake,church,temple,school,station,railway,main road,north,south,east,west,where is the fire,who is coming,tell the crew,false alarm,take off,land,stop,forward,back,left,right,turn left,turn right,meters,what do you see,view code,Halo"

TEXT = {
    "first": "A sensor in the peat reports heat. You live in house {you}, and there is smoke behind the old tree. Can you see smoke from your home?",
    "drill": "This is only a drill.",
    "first_cane": "A sensor in the sugarcane reports heat. You live in house {you}, in the housing estate, and there is smoke in the south, behind the railway. Can you see smoke from your home?",
    "first_peat": "A sensor in the peat reports heat. You live in house {you}, at the edge of the village, and there is smoke in the south. Can you see smoke from your home?",
    "first_field": "A sensor in the field reports heat. You live in house {you}, and there is smoke in the {way}. Can you see smoke from your home?",
    "first_live": "Hello, this is Halo, your village fire line. A sensor reports heat in the field. Can you see smoke from your home?",
    "first_crew": "Hello, this is Halo, your village fire line. The field is burning near the {place}. Can you come and help?",
    "first_message": "Hello, this is Halo, with a message from your crew leader. {said}",
    "message_again": "Press one if you have understood.",
    "message_thanks": "Thank you.",
    "w_smoke": "Can you see smoke from your home?",
    "w_way_short": "Which way is the smoke?",
    "v_come": "Can you come and help?",
    # How people talk on the phone
    "sorry": "Sorry, I did not catch that.",
    "here": "I'm here.",
    "take_time": "Take your time.",
    "moment": "Okay, one moment.",
    "right": "{what}, is that right?",
    "right_again": "Press one if that is right, two if it is not.",
    "a_who": "This is Halo, the computer voice of your village fire crew.",
    "a_who_training": "I'm Halo, an AI that phones the people around a fire and asks what they see. This is only practice, and you play a neighbor.",
    "a_do": "Stay away from the smoke, and please do not go and look.",
    "a_danger": "If the smoke comes toward you, leave at once and call one one three.",
    "a_danger_field": "If the smoke comes toward you, leave at once and call the fire service.",
    "a_where": "I do not know yet, that is why I ask the homes around it.",
    "a_other": "I can only talk about the fire.",
    "a_meet": "Meet at the fire post, your crew leader will tell you the rest.",
    "a_wait": "Nobody goes into the field before the crew leader says so.",
    # Handing over to a person
    "rescue": "Get out if you can, away from the smoke. Stay on the line, I am connecting you to your crew leader.",
    "rescue_alone": "Get out if you can, away from the smoke, and call one one three now. I am telling your crew leader.",
    "rescue_training": "Get out if you can, away from the smoke. In a real alarm I would now connect you to your crew leader.",
    "connecting": "One moment, I am connecting you to your crew leader.",
    "connecting_training": "In a real alarm I would now connect you to your crew leader. In this training, you talk to me.",
    "connecting_none": "I cannot reach a person right now, but everything you tell me goes to the crew.",
    "whisper": "This is Halo. {who} needs help and is on the line. Press any key to talk to them.",
    "whisper_plain": "This is Halo. {who} wants to talk to you. Press any key to take the call.",
    "not_taken": "Nobody could take the call. Get away from the smoke if you can, and call one one three.",
    "not_taken_plain": "Nobody could take the call right now. Please call again if you see or smell smoke.",
    "b_help": "House {n} needs help. Somebody there may be in danger.",
    # A visitor of the website who asked to be called
    "invited": "Hi, this is Halo. You asked for this call on our website. It is only practice, nothing is really burning. Are you ready?",
    "invited_ask": "Are you ready?",
    "invited_when": "Just say yes when you are ready.",
    "invited_who": "I'm Halo, an AI that phones the people around a fire and asks what they see. Somebody typed your number into our website to try it.",
    "invited_no": "All right, and sorry to disturb you. I will not call this number again.",
    "b_tell_how": "Say it like this: tell the crew to bring masks.",
    "w_smoke_again": "Press one if you see smoke, two if you do not.",
    "w_smell": "Can you smell smoke?",
    "w_smell_again": "Press one if you smell smoke, two if you do not.",
    "w_way": "Which way is it? Name a place or a direction, such as the bridge or the south.",
    "w_way_again": "Use the keys like a compass: two is north, six is east, eight is south, four is west.",
    "w_close": "Is it close to your house?",
    "w_close_again": "Press one if it is close to your house, two if it is not.",
    "w_leave": "Go away from the smoke now, and call the fire service on one one three.",
    "w_leave_field": "Go away from the smoke now, and call the fire service.",
    "w_thanks": "Thank you. Please do not go there yourself. The crew will.",
    "w_smells": "Thank you. Keep your windows shut, and please do not go and look.",
    "w_clear": "Thank you. Please call back if you see or smell smoke.",
    "v_come_again": "Press one if you can come, two if you cannot.",
    "v_minutes": "In how many minutes can you be at the fire post?",
    "v_minutes_again": "Say a number of minutes, such as fifteen.",
    "v_pump": "Can you bring a pump?",
    "v_pump_again": "Press one if you can bring a pump, two if you cannot.",
    "v_thanks": "Thank you. Meet at the fire post, and wait there for your crew leader.",
    "v_cannot": "All right. I will ask somebody else.",
    "confused": "I could not understand you. I will call again.",
    "silence": "Are you there?",
    "report_ask": "Hello, this is Halo, your village fire line. Do you want to report smoke?",
    "no_alarm": "There is no alarm right now.",
    "role_change": "Now you lead the crew. Ask me: where is the fire?",
    "b_ready": "Halo, for crew leaders. Ask me: where is the fire?",
    "b_hint": "Ask me: where is the fire, or who is coming? Or send the drone: go forward one meter and look.",
    "b_nobody_saw": "Nobody has seen smoke yet. I am still calling.",
    "b_nobody": "Nobody has said yes yet. I am still calling.",
    "b_wind": "The wind comes from the {way}.",
    "b_wind_none": "I have no wind data.",
    "b_telling": "I am calling them now.",
    "b_told": "{people} on the way heard your message.",
    "b_told_none": "Nobody is on the way yet.",
    "b_out_ask": "So there is no fire at all. Shall I send everyone home?",
    "b_out": "I am telling everyone that it was a false alarm.",
    "b_out_message": "It was a false alarm. Nobody needs to come. Thank you.",
    "b_kept": "The alarm stays on.",
    "b_fire": "Noted: the fire is real. Say call more people if you need them.",
    "b_more": "I am calling two more people.",
    "b_more_none": "Nobody is left on my list.",
    "b_close": "House {n} says the fire is close to them.",
    "help": "Ask me where the fire is, or who is coming. Or send the drone: go forward one meter and look.",
    "not_understood": "I did not get that. Ask where the fire is, or say forward one meter.",
    "key": "Press one for where the fire is, two for who is coming. For the drone: zero stops, nine lands, five looks.",
    "thinking_slow": "My helper is slow right now. You can still ask where the fire is, or say forward one meter.",
    "cannot_judge": "I can't judge if the ground is safe.",
    "seen_nothing": "I see only ferns and haze.",
    "unclear": "I can't see how far it burns under the ground.",
    "greeting": "This is Halo, training mode. No real emergency.",
    "code_again": "To watch this live, open the website and type {code}.",
    "drone_locked": "The drone is not connected. Press star and type your PIN.",
    "greeting_code": "Your view code is {code}.",
    "other_language": "For English, press eight.",
    "language": "English it is.",
    "again": "I'm back.",
    "chat": "I'm listening.",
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
    "not_allowed": "That is outside what I may fly.",
    "vision_down": "I took a picture, but I can't describe it right now.",
    "vision_none": "I took a picture, but no vision service is set up.",
    "training_description": "Training description.",
    "seen": "I see {things}.",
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
    "holes": "smoke rising from the ground",
    "flames": "small flames",
    "burnt": "burnt ground",
    "canal": "a canal",
    "tree": "the old tree",
    "pump": "a water pump",
    "post": "the fire post",
    "engine": "a fire engine",
    "cane": "sugarcane",
    "rail": "the railway",
    "forest": "a forest",
}
SIDES = {"left": "on the left", "center": "ahead", "right": "on the right"}
AND, ALL_OVER = " and ", "all over the picture"
GLIMPSED = {"flames": "flames", "smoke": "smoke", "person": "a person", "burnt ground": "burnt ground", "house": "a house", "tree": "trees", "water": "water", "plants": "plants"}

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


# ---- the fire and the crew -------------------------------------------------------------------------------

PLACES = {"tree": "old tree", "mosque": "mosque", "tower": "water tower", "palms": "palm block", "pump_house": "pump house", "post": "fire post", "bridge": "bridge",
          "estate": "housing estate", "crossing": "railway crossing", "river": "river", "warehouse": "warehouse", "farm": "farm house", "forest": "gelam forest", "canal": "canal",
          "woods": "woods", "stream": "stream", "lake": "lake", "sea": "sea", "church": "church", "temple": "temple", "school": "school", "station": "station", "railway": "railway", "main_road": "main road"}
COMPASS = {"north": "north", "north_east": "north east", "east": "east", "south_east": "south east", "south": "south", "south_west": "south west", "west": "west", "north_west": "north west"}


def people(n: int) -> str:
    return "one person" if n == 1 else f"{number(n)} people"


def homes(n: int) -> str:
    return "one home" if n == 1 else f"{number(n)} homes"


def house(n: int) -> str:
    return f"House {number(n)}"


def pumps(n: int) -> str:
    return "no pump" if n == 0 else "one pump" if n == 1 else f"{number(n)} pumps"


def place(name: str) -> str:
    return PLACES.get(name, name.replace("_", " "))


def hectares(n: float) -> str:
    return "one hectare" if 0.95 <= n < 1.05 else f"{number(round(n, 1))} hectares"


def cap(text: str) -> str:
    return text[0].upper() + text[1:]


def where(i) -> str:
    """The estimate, always as an estimate, and what it rests on. Two short sentences."""
    f, seen = i.fix, i.witnesses()
    if not seen:
        return TEXT["b_nobody_saw"]
    if not f.sure:
        e = next((e for e in seen if e.way), None)
        if not e:
            return f"{cap(homes(len(seen)))} {'sees' if len(seen) == 1 else 'see'} smoke, but I do not know which way yet."
        return f"I only have one direction so far. From house {number(e.who.n)}, it is to the {COMPASS[compass(e.way.bearing(e.who, i.village.places))]}."
    name, meters, way = i.nearest_place()
    far = f"about {number(rounded(meters))} meters {COMPASS[compass(way)]} of the {place(name)}" if meters >= 25 else f"right by the {place(name)}"
    return f"My estimate is {far}. {cap(homes(len(seen)))} {'sees' if len(seen) == 1 else 'see'} smoke, and the area is down to {hectares(f.hectares)}."


def coming(i) -> str:
    on = i.coming()
    if not on:
        return TEXT["b_nobody"]
    first = i.minutes_left(on[0])
    text = f"{cap(people(len(on)))} {'is' if len(on) == 1 else 'are'} coming, with {pumps(sum(e.pump is True for e in on))}. "
    return text + (f"The first, {on[0].who.name}, should be there in {number(first)} {'minute' if first == 1 else 'minutes'}." if first else f"{on[0].who.name} should be there now.")


def saw(i) -> str:
    count = lambda status: sum(e.status.value == status for e in i.homes.values())  # noqa: E731
    return f"{cap(homes(count('sees')))} {'sees' if count('sees') == 1 else 'see'} smoke, and {homes(count('smells'))} only {'smells' if count('smells') == 1 else 'smell'} it. {cap(homes(count('clear')))} {'notices' if count('clear') == 1 else 'notice'} nothing."

# ---- what the model understood, read back ----------------------------------------------------------------

SIDES_OF_HOME = {0: "in front of your house", 90: "on the right of your house", 180: "behind your house", 270: "on the left of your house"}


def toward(way) -> str:
    if way.kind == "place":
        return f"toward the {place(way.value)}"
    return f"in the {COMPASS[compass(way.value)]}" if way.kind == "compass" else SIDES_OF_HOME[way.value]


def claim(h) -> str:
    if h.come is False:
        return "you cannot come"
    if h.come:
        when = "" if h.minutes is None else " right away" if h.minutes == 0 else " in one minute" if h.minutes == 1 else f" in {number(h.minutes)} minutes"
        return f"you can come{when}" + ("" if h.pump is None else " and bring a pump" if h.pump else " without a pump")
    if h.smoke == "no":
        return "you see no smoke"
    if not h.way:
        return "it is not close to your house"
    return f"you see smoke {toward(h.way)}" + (", not close to your house" if h.close is False else "")


def facts(h) -> list[str]:
    """The same in a few words, for the website."""
    return [f for f in (
        {"sees": "smoke", "smells": "smell of smoke", "no": "no smoke"}.get(h.smoke), toward(h.way) if h.way else None, {True: "close", False: "not close"}.get(h.close), {True: "can come", False: "cannot come"}.get(h.come),
        f"{h.minutes} min" if h.minutes is not None else None, {True: "a pump", False: "no pump"}.get(h.pump), "a question" if h.asks else None) if f]
