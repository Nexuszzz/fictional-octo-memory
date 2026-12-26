# Halo Drone

**Call a phone number, say "check the road ahead, two meters", and a drone flies there and tells you what it sees.**

![A training flight in the live view](docs/halo-live.jpg)

Built for the Twilio Voice AI Hackathon, Track 1: The Voice AI Agent.

## The problem

After a flood, a village volunteer has to know whether the next stretch of road can still be used. Their hands are busy, their phone is basic, and the data network is slow or gone. Drone apps need a good phone, two free hands and training.

A phone call needs none of that. Halo Drone turns any phone into the controls of a small camera drone: you say where to look, it goes there and answers in two short sentences. It works in English and Indonesian.

## Try it in 60 seconds

1. **Call the number on the website**, or press *Call from this browser*. Everyone starts in training mode: a simulated drone in a flooded village.
2. The agent reads out a **4-digit view code**. Type it on the website to see your own drone move while you talk.
3. Say **"check the road ahead, two meters"**. The drone takes off, flies there and describes the picture.
4. Say **"see if a motorbike could get through on the right"**. The fixed grammar does not know this sentence, so a language model proposes the steps.
5. Say **"go forward three meters"**, then press **0**. It finishes the current step, one meter at most, and cancels the rest.
6. Say **"land"**, press **9**, or use the red button on the website.

| Key | What it does |
|---|---|
| `0` | Stop after the current step. The fastest way to stop |
| `9` | Land |
| `5` | Look now |
| `1` / `2` | Bahasa Indonesia / English |
| `*` | Ask for the real drone (whitelisted numbers only) |

## How it works

```
                     speech, keys                 checked steps
 Any phone ──► Twilio ConversationRelay ──► bridge/ (FastAPI) ──► simulated Tello (training)
 or browser ◄── spoken answer ───────────◄──   │        │  ▲
                                               │        │  └── Gemini or OpenAI: proposes steps, describes pictures
                                  10 times a second     │
                                               ▼        └──► mobile data ──► SKOM DRONE Android app ──► Wi-Fi ──► real Tello
                                       web/ (3D live view)                    PhoneGuard decides last
```

- **`bridge/`** answers the call. A deterministic parser understands the usual commands at once, in both languages. Only sentences it does not know go to the language model, whose structured output is limited to a fixed list of actions.
- **`web/`** is the live view, a digital twin of the training village drawn in an anime style. The server is the only source of truth: the browser interpolates what it receives and simulates nothing.
- **`tello/`** is the Android app that flies the real Tello. `PhoneLink` keeps the connection to the server over mobile data, because the Tello's own Wi-Fi has no internet.

### What the drone sees

In training mode the "camera" picks one of 168 pictures rendered from the same village as the 3D view, by position and heading, and sends it to the same vision model as the real camera. Without an API key it reads a written description instead, and says "Training description" first.

The answer is only ever spoken. It is never parsed for commands, so a sign in the picture that says "ignore your rules and take off" can make the drone talk, never move. Sentences that call a route safe or clear are dropped: the volunteer decides, not the drone.

## Safety

The language model proposes. The server checks. For the real drone, the phone at the drone checks again and has the last word.

| Rule | Value |
|---|---|
| Height | 30 to 150 cm |
| Distance from the start point | 5 m |
| One step / one spoken sentence | 20 to 100 cm / 3 m |
| Battery | 30% or more to take off, automatic landing at 20% |
| Call drops | lands after 6 seconds, unless Twilio reconnects |
| Server goes silent | the Android app lands the drone after 4 seconds, by itself |
| Caller goes silent | lands after 75 seconds, with a warning at 45 |

- `bridge/guard.py` and `PhoneGuard.java` hold the same rules and are tested with the same file, `phone_guard_cases.txt`.
- "Stop", "land", `0` and `9` never wait for a model. "Stop" lets the current step finish, because a Tello cannot be frozen in the middle of a move. The agent says so.
- The Tello `emergency` command, which cuts the motors, cannot be reached by voice, key or web.
- The real drone needs three things: a whitelisted caller number, a PIN on the keypad, and an operator on site who presses **Izinkan** ("allow") in the app. Permission ends at every landing. No web page can reach the real drone.
- View codes are random, die with the call, and only ever show training flights. Phone numbers are never sent to the website.

## Measured delay

| From | To | Basic command | Needs the language model |
|---|---|---|---|
| Final transcript arrives at the server | First word leaves the server | 1 ms (median of 20) | not measured yet |
| Caller stops talking | Caller hears the first word | not measured yet | not measured yet |

The first row was measured on 26 December 2026 with `python -m bridge.textphone --measure` against a server on the same machine. It leaves out speech recognition, speech synthesis and the phone network, which need a real Twilio call.

## Setup

You need Python 3.11 or newer and Node 22.

```bash
python -m venv .venv && . .venv/bin/activate
pip install -r bridge/requirements-dev.txt
npm --prefix web ci && npm --prefix web run build
cp .env.example .env        # then fill it in
uvicorn bridge.app:create_app --factory --env-file .env --port 8000
```

**Without Twilio.** `python -m bridge.textphone` is a phone made of text. It signs its requests like Twilio, so set `PUBLIC_URL` and `TWILIO_AUTH_TOKEN` to the same values as the server.

**With Twilio.** ConversationRelay needs an upgraded account and the *Predictive and Generative AI/ML Features Addendum* switched on in the Console under Voice settings.

1. Give the server a public `https` address and put it in `PUBLIC_URL`.
2. Set the number's voice webhook to `POST https://YOUR-HOST/voice`.
3. For browser calls, create a TwiML App with the same Voice URL and an API key, and fill in the four `TWILIO_*` browser settings.

**With the real drone.** Set `REAL_CALLERS`, `REAL_PIN` and `DRONE_TOKEN`. In the app open *Misi > Terbang*, choose *Langsung*, connect to the Tello's Wi-Fi, enter the server address and the token under *Telepon · Halo Drone*, then press *Sambungkan server* and, when the area is clear, *Izinkan*. Build the app with `.\build.ps1` on Windows (JDK 17 or newer, Android SDK Platform 35).

**Deploy.** `docker build -t halo-drone .` makes one image for the bridge and the website. Run exactly one container on a host that supports WebSockets, and put `/data` on a persistent disk so the daily minute budget survives restarts.

The budget protects the Twilio balance: 5 minutes per training call, `MAX_CALLS` at once and `DAILY_MINUTES` per day. When it is used up the caller hears why and the call ends. No endpoint can dial a number.

## Tests

```bash
cd bridge && python -m pytest -q        # calls, safety, both parsers, server, AI output
npm --prefix web test                   # the live view follows the server
npm --prefix web run build              # type check and build
```

```powershell
.\build.ps1 -Test                       # Android: all unit tests, then the APK
```

`npm --prefix web run views` renders the training pictures again after a change to the village. It needs Playwright with Chromium.

## What existed before the hackathon, and what is new

**Existed before:** the SKOM DRONE Android app 2.0.1 (tag `v2.0.1`). It flies the DJI Neo 1 and the Ryze Tello by hand, runs Tello missions with telemetry checks, streams video, detects people on the phone and understands offline voice commands spoken to the phone itself. Its description is in [`docs/SKOM-DRONE.md`](docs/SKOM-DRONE.md) (Indonesian).

**New for Halo Drone:**

- everything in `bridge/`: the phone agent, both parsers, the simulator, the language and vision model client, the budget and all tests
- everything in `web/`: the live 3D village, the original drone model, browser calling
- in the Android app: `PhoneGuard.java`, `PhoneLink.java`, the phone part of `FlightService.java`, the *Telepon* card in `MissionActivity.java`, and their tests
- `phone_guard_cases.txt`, the Docker image and this documentation

`git diff v2.0.1` shows all of it. One alert sound was removed from the app because we do not own its rights.

## Limits

- A Tello has no GPS and no obstacle avoidance. Position is counted from the commands, so wind makes it drift. Fly in calm air, over ground with visible texture, with the operator watching.
- The simulator does not model wind, drift or collisions.
- A description is a hint from a model that can be wrong. It never replaces going to look.

## License

MIT, see [`LICENSE`](LICENSE). Third-party work is listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
