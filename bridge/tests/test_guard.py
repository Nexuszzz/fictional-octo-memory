"""guard.py against the case file it shares with PhoneGuard.java."""
from pathlib import Path

import pytest

from bridge import guard

CASES = Path(__file__).parents[2] / "tello/src/test/resources/phone_guard_cases.txt"


def rows(kind):
    for line in CASES.read_text(encoding="utf-8").splitlines():
        parts = [p.strip() for p in line.split("|")]
        if parts[0] == kind:
            yield pytest.param(parts[1:], id=line.strip())


def pose(p):
    airborne, battery, height, x, y, heading = p
    return guard.Pose(airborne == "air", int(battery), int(height), float(x), float(y), int(heading))


@pytest.mark.parametrize("p", list(rows("check")))
def test_check(p):
    assert guard.check(p[7], pose(p[:6]), int(p[6])) == p[8]


@pytest.mark.parametrize("p", list(rows("move")))
def test_move(p):
    after = guard.move(p[6], pose(p[:6]))
    assert (after.height, round(after.x), round(after.y), after.heading) == tuple(int(v) for v in p[7:11])


def test_the_file_covers_every_reason():
    seen = {p.values[0][8] for p in rows("check")}
    assert seen == {"ok", "unknown", "not_flying", "already_flying", "battery_low", "step_size", "too_high", "too_low", "too_long", "too_far"}


def test_a_sentence_is_checked_before_the_first_step():
    start = guard.Pose(battery=90)
    assert guard.check_all(["takeoff", "forward 100", "forward 100", "forward 100"], start) == "ok"
    assert guard.check_all(["takeoff", "forward 100", "forward 100", "forward 100", "back 20"], start) == "too_long"
    assert guard.check_all(["takeoff", "up 90"], start) == "too_high"
    assert guard.check_all(["forward 100"], start) == "not_flying"
