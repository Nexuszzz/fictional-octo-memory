"""All settings, read once from the environment. Secrets are never logged."""
from __future__ import annotations

import os
import re
from dataclasses import dataclass, field
from pathlib import Path

from .land import SITES


def _number(name: str, default: float) -> float:
    try:
        return float(os.environ.get(name, "") or default)
    except ValueError as error:
        raise SystemExit(f"{name} must be a number") from error


@dataclass(frozen=True)
class Config:
    # Twilio
    public_url: str = ""  # https://host, no slash at the end; also used to check signatures
    twilio_auth_token: str = field(default="", repr=False)
    twilio_number: str = ""  # shown on the website
    account_sid: str = ""
    api_key_sid: str = ""
    api_key_secret: str = field(default="", repr=False)
    twiml_app_sid: str = ""
    voice_en: str = ""  # empty: Twilio's default voice for the language
    voice_id: str = ""
    # Real drone
    drone_token: str = field(default="", repr=False)
    pin: str = field(default="", repr=False)
    callers: frozenset = field(default=frozenset(), repr=False)
    # A real alarm
    alarm_token: str = field(default="", repr=False)
    village_file: str = field(default="", repr=False)
    leaders: frozenset = field(default=frozenset(), repr=False)
    admin_password: str = field(default="", repr=False)
    accounts_file: str = ""  # where people who sign up on the website are kept; empty: only in memory
    language: str = "id"
    calls_per_second: float = 1.0
    # A visitor of the website may ask for a training call to their own phone
    call_me: tuple = ()  # the countries it may go to, such as ("+1", "+62"); empty: nobody can ask
    call_me_per_day: int = 40
    ring_seconds: int = 20
    goodbye_pause: float = 6  # lets the last sentence finish before hanging up
    patience: float = 1.0
    word_seconds: float = 0.36  # how long one spoken word takes, roughly
    training_minute: float = 6  # seconds; so the crew really arrives while somebody is trying Halo
    filler: float = 1.0  # seconds; if the model needs longer, the caller hears "one moment" instead of silence
    nudge: float = 10  # a training caller who says nothing for so long gets help
    max_typed: int = 20  # training without a phone, on the website: no phone bill
    web_ai_per_day: int = 400  # requests to the model from all of them together
    # AI
    training_site: str = ""  # one of land.SITES; empty is the small made-up village of the tests
    llm_provider: str = ""
    llm_key: str = field(default="", repr=False)
    llm_url: str = "http://127.0.0.1:8081"  # local: where llama.cpp listens
    vision_url: str = ""  # local: a second model that can look at pictures; empty: nobody describes them
    llm_model: str = ""
    vision_model: str = ""
    llm_timeout: float = 3.0  # seconds until the first words; LLM_TIMEOUT
    # Budget
    call_seconds: float = 300
    real_call_seconds: float = 900
    max_calls: int = 3
    fly_seconds: float = 600  # one flight in the control room; it costs nothing, but nobody should block a room forever
    daily_minutes: float = 120
    usage_file: str = ""
    # Safety timing (seconds)
    drop_grace: float = 6
    app_timeout: float = 4
    silence: float = 75
    silence_warning: float = 45
    keep_dropped: float = 60
    # Pauses that make speech and motion easy to follow
    readback_pause: float = 1.6
    sim_speed: float = 1.0
    ticket_seconds: float = 60

    @property
    def ai(self) -> bool:
        return self.llm_provider == "local" or bool(self.llm_provider and self.llm_key)

    @property
    def live_calls(self) -> bool:
        """Real people may be called: only with a village list, an alarm token and a number to call from."""
        return all((self.village_file, self.alarm_token, self.twilio_number, self.account_sid, self.api_key_sid, self.api_key_secret, self.public_url))

    @property
    def calls_back(self) -> bool:
        return all((self.call_me, self.twilio_number, self.twilio_auth_token, self.account_sid, self.api_key_sid, self.api_key_secret, self.public_url))

    @property
    def browser_calls(self) -> bool:
        return all((self.account_sid, self.api_key_sid, self.api_key_secret, self.twiml_app_sid, self.public_url))


def load(env=None) -> Config:
    get = (env if env is not None else os.environ).get
    provider = get("LLM_PROVIDER", "").strip().lower()
    if provider not in ("gemini", "openai") and get("LLM_URL"):
        provider = "local"  # compose.yaml brings its own model
    if provider not in ("", "local", "gemini", "openai"):
        raise SystemExit("LLM_PROVIDER must be local, gemini or openai")
    key = get("GEMINI_API_KEY", "") if provider == "gemini" else get("OPENAI_API_KEY", "") if provider == "openai" else ""
    def numbers(name: str) -> frozenset:
        return frozenset(re.sub(r"[^\d+]", "", c) for c in get(name, "").split(",") if c.strip())

    alarm = get("ALARM_TOKEN", "").strip()
    if alarm and len(alarm) < 16:
        raise SystemExit("ALARM_TOKEN must have at least 16 characters")
    password = get("ADMIN_PASSWORD", "").strip()
    if password and len(password) < 12:
        raise SystemExit("ADMIN_PASSWORD must have at least 12 characters")
    if get("VILLAGE_LANGUAGE", "id") not in ("id", "en"):
        raise SystemExit("VILLAGE_LANGUAGE must be id or en")
    countries = tuple(c.strip() for c in get("CALL_ME", "").split(",") if c.strip())
    if not all(re.fullmatch(r"\+[1-9]\d{0,3}", c) for c in countries):
        raise SystemExit("CALL_ME must be country codes, such as +1,+62")
    site = get("TRAINING_SITE", "kalampangan").strip()
    if site not in SITES:
        raise SystemExit("TRAINING_SITE must be one of " + ", ".join(SITES))
    pin = get("REAL_PIN", "").strip()
    if pin and not re.fullmatch(r"\d{4,8}", pin):
        raise SystemExit("REAL_PIN must be 4 to 8 digits")
    url = get("PUBLIC_URL", "").strip().rstrip("/")
    if url and not url.startswith("https://"):
        raise SystemExit("PUBLIC_URL must start with https://")
    return Config(
        public_url=url,
        twilio_auth_token=get("TWILIO_AUTH_TOKEN", "").strip(),
        twilio_number=get("TWILIO_NUMBER", "").strip(),
        account_sid=get("TWILIO_ACCOUNT_SID", "").strip(),
        api_key_sid=get("TWILIO_API_KEY_SID", "").strip(),
        api_key_secret=get("TWILIO_API_KEY_SECRET", "").strip(),
        twiml_app_sid=get("TWILIO_TWIML_APP_SID", "").strip(),
        web_ai_per_day=int(get("WEB_AI_PER_DAY") or (4000 if provider == "local" else 400)),  # our own model costs nothing but time
        voice_en=get("VOICE_EN", "").strip(),
        voice_id=get("VOICE_ID", "").strip(),
        drone_token=get("DRONE_TOKEN", "").strip(),
        pin=pin,
        callers=numbers("REAL_CALLERS"),
        alarm_token=alarm,
        village_file=get("VILLAGE_FILE", "").strip(),
        leaders=numbers("LEADERS"),
        admin_password=password,
        accounts_file=get("ACCOUNTS_FILE", "").strip() or str(Path(__file__).parent.parent / "accounts.db"),
        language=get("VILLAGE_LANGUAGE", "id"),
        calls_per_second=_number("CALLS_PER_SECOND", 1),
        call_me=countries,
        call_me_per_day=int(_number("CALL_ME_PER_DAY", 40)),
        training_site=site,
        llm_provider=provider,
        llm_key=key.strip(),
        llm_url=(get("LLM_URL", "").strip() or "http://127.0.0.1:8081").rstrip("/"),
        vision_url=get("VISION_URL", "").strip().rstrip("/"),
        llm_model=get("LLM_MODEL", "").strip(),
        vision_model=get("VISION_MODEL", "").strip(),
        llm_timeout=_number("LLM_TIMEOUT", 3),
        max_calls=int(_number("MAX_CALLS", 3)),
        daily_minutes=_number("DAILY_MINUTES", 120),
        usage_file=get("USAGE_FILE", "").strip(),
    )
