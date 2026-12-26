"""All settings, read once from the environment. Secrets are never logged."""
from __future__ import annotations

import os
import re
from dataclasses import dataclass, field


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
    # AI
    llm_provider: str = ""
    llm_key: str = field(default="", repr=False)
    llm_model: str = ""
    vision_model: str = ""
    llm_timeout: float = 3.0
    # Budget
    call_seconds: float = 300
    real_call_seconds: float = 900
    max_calls: int = 3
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
        return bool(self.llm_provider and self.llm_key)

    @property
    def browser_calls(self) -> bool:
        return all((self.account_sid, self.api_key_sid, self.api_key_secret, self.twiml_app_sid, self.public_url))


def load(env=None) -> Config:
    get = (env if env is not None else os.environ).get
    provider = get("LLM_PROVIDER", "").strip().lower()
    if provider not in ("", "gemini", "openai"):
        raise SystemExit("LLM_PROVIDER must be gemini or openai")
    key = get("GEMINI_API_KEY", "") if provider == "gemini" else get("OPENAI_API_KEY", "") if provider == "openai" else ""
    callers = frozenset(re.sub(r"[^\d+]", "", c) for c in get("REAL_CALLERS", "").split(",") if c.strip())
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
        voice_en=get("VOICE_EN", "").strip(),
        voice_id=get("VOICE_ID", "").strip(),
        drone_token=get("DRONE_TOKEN", "").strip(),
        pin=pin,
        callers=callers,
        llm_provider=provider,
        llm_key=key.strip(),
        llm_model=get("LLM_MODEL", "").strip(),
        vision_model=get("VISION_MODEL", "").strip(),
        max_calls=int(_number("MAX_CALLS", 3)),
        daily_minutes=_number("DAILY_MINUTES", 120),
        usage_file=get("USAGE_FILE", "").strip(),
    )
