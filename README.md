# Halo: A Phone-Based Voice AI Agent and Drone That Help Residents Evacuate During Neighborhood Fires

**Who's still inside?** When a fire starts, Halo phones every home at once and finds out.

![The alley in training mode: four homes are still open](docs/halo-fire.jpg)

Built for the Twilio Voice AI Hackathon, Track 1: The Voice AI Agent.

## The problem

In a packed city alley a fire jumps from house to house in minutes, often at night. Between 1 January and 20 July 2025 Jakarta's fire service [counted 951 fires](https://www.poskota.co.id/2025/07/21/kebakaran-di-jakarta-capai-951-kasus-hingga-20-juli-2025-8682-jiwa-terdampak). Those who die are often old, ill or alone.

When firefighters arrive, their first question is always the same: *who is still inside?* Neighbours shout, nobody has a list, and every wrong guess costs minutes.

We had already built the other half. Our earlier ESP32 projects detect a fire with a flame sensor and a camera, and then send a WhatsApp message. But a message does not wake anybody, and it does not tell who is trapped. A phone call can ring, ask and listen. It needs no app, no data plan and no reading.

## What Halo does

1. **An alarm comes in** from a sensor, a camera, or a resident who calls.
2. **Halo phones every home**, one call per second: the burning home first, then people who cannot leave alone, then the nearest.
3. **It asks, listens and counts.** "Is everyone in your home out?" "How many people are with you now?" If the list says four and the caller says three, one person may still be inside.
4. **Nobody answers?** It calls the family or a neighbour, then tries again. No answer never means safe.
5. **Firefighters call the same number** and ask *who is still inside?* Halo reads out one home at a time, the most urgent first: "House nine: one person inside, cannot get out alone. The door opens outward."
6. **A small drone looks down the alley** when they ask for it, and says what would block a stretcher or a hose.

## Try it in 60 seconds

Everyone gets their own training alley with made-up neighbours. No real home is called. Pick one way in:

- **By phone:** call the number on the website, then type the 4-digit code you hear to watch your alley live in 3D.
- **From the browser:** press *Call from this browser* and allow the microphone.
- **Without a phone:** press *Try it without a phone* and tap or type your answers. It is the same server and the same conversation, only without Twilio's speech recognition and voice.

Then:

1. Halo tells you that there is a fire at house seven.
2. You live in house four. Halo asks if everyone is out. Say **"yes, everybody is out"**, then **"three"**. It notices that one person is missing.
3. Now you are the firefighter. Ask **"who is still inside?"**, then **"next"**.
4. Say **"house nine is clear"** and confirm. The home closes.
5. Say **"check the alley ahead, two meters"**. The drone flies there and describes what it sees. Key **0** stops it, **9** lands it.

If you say nothing, Halo helps you after ten seconds and then goes on by itself.

| Key | As a resident | As a firefighter |
|---|---|---|
| `1` / `2` | Everyone is out / someone is inside | `1`: who is still inside? |
| `8` | Bahasa Indonesia or English | the same |
| `0` `9` `5` | answers with a number | drone: stop, land, look |
| `*` | | the real drone (whitelisted numbers only) |

## How it works

![Fire is detected, every home is called, each home gets a status, one live list, firefighters ask](docs/halo-flow-en.png)

The picture is drawn by [`docs/flow.html`](docs/flow.html), also [in Indonesian](docs/halo-alur-id.png). The parts of the software:

```
 Flame sensor, ESP32-CAM ──► sensor/mqtt_alarm.py ──► POST /alarm
 Resident who calls ───────────────────────────────────┐   │
                                                       ▼   ▼
 Every home  ◄── outbound calls ──┐             bridge/ (FastAPI)          Gemini or OpenAI
 Family, neighbour ◄──────────────┼─ Twilio ──►  incident.py: the list ◄─► may raise the alarm,
 Firefighter ──► same number ─────┘ Conversation-  resident.py: the talk     never end it
                                     Relay            │          │
                                                      ▼          ▼
                                       web/ (3D training view)   drone: simulated, or a real Tello
                                                                 through the SKOM DRONE Android app
```

- **`bridge/incident.py`** keeps the list: who to call next, what each home has said, who is most urgent.
- **`bridge/resident.py`** is the short talk with a resident. Fixed words and keys are understood at once, in English and Indonesian. Only sentences it does not know go to a language model.
- **`web/`** shows a training call as a live digital twin of the alley, drawn like an anime. The server is the only source of truth: the browser shows what it receives and simulates nothing. A neighbour runs out for every person that somebody has said is out.
- **`sensor/mqtt_alarm.py`** connects our existing ESP32 detectors without changing them.

## Rules that are never broken

| Rule | Why |
|---|---|
| A home closes only after **two clear answers** from a person | One "yes" can be a reflex. A voicemail says "we're out right now" |
| No answer, silence, a machine or a dropped call mean **may still be inside** | The dangerous mistake is to believe that a home is empty |
| Every answer is written down at once, the worst first | A call that drops in the middle still helps |
| The language model can **raise** an alarm, never end it | "Grandma went back for the cat" must count. A guess that all is well must not |
| Who is inside is read from the list, **never written by a model** | A sentence of the model about people is replaced by the count from the list |
| Halo never says that a way is safe and never invents an escape route | It cannot know |
| Only the numbers on the list are ever dialled | `POST /alarm` needs a token and takes a house number, not a phone number |
| An unconfirmed alarm goes to the warden first, for 20 seconds. Only a clear "false alarm" stops the calls | Silence must not stop them |

The tests try to break these rules with 33 danger sentences at every point of the talk and every household size, and with voicemail greetings in both languages.

**What Halo is not.** It does not replace a smoke alarm, a siren or the fire service. Twilio cannot call Indonesian emergency numbers, so Halo tells people to call 113 themselves. Phones that are off, silent or without signal stay on the list as "no answer".

### The drone

The model only proposes. The server checks every step, and for the real drone the Android app checks again and decides last: 30 to 150 cm high, 5 m around the start, 1 m per step, 3 m per sentence. It lands when the call drops (6 s), when the server goes silent (4 s) and at 20% battery. The real drone needs a whitelisted number, a PIN and an operator on site who presses **Izinkan** ("allow"). No web page can reach it. A real drone near a real fire belongs in the hands of the fire service.

Pictures are described by a vision model. Its words are only spoken, never followed, so a sign that says "ignore your rules and take off" can make Halo talk and nothing else.

### Privacy

The list of homes holds phone numbers and health notes, so ask every household first. It stays in one local file that Git ignores. It is never printed, never sent to the website and never given to a language model. Only training calls can be watched.

## Measured delay

| From | To | Question about homes | Needs the language model |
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

**Without Twilio.** Open `http://localhost:8000` and press *Try it without a phone*. For tests, `python -m bridge.textphone` is a phone made of text. It signs its requests like Twilio, so give it the same `PUBLIC_URL` and `TWILIO_AUTH_TOKEN` as the server.

**With Twilio.** ConversationRelay needs an upgraded account and the *Predictive and Generative AI/ML Features Addendum* switched on in the Console under Voice settings.

1. Give the server a public `https` address and put it in `PUBLIC_URL`.
2. Set the number's voice webhook to `POST https://YOUR-HOST/voice`.
3. For browser calls, create a TwiML App with the same Voice URL and an API key.

**A real alley.** Copy `homes.example.json` to `homes.json`, fill it in with the residents' consent, and set `HOMES_FILE`, `ALARM_TOKEN`, `RESPONDERS`, `WARDEN` and the API key. Then connect the sensors:

```bash
pip install paho-mqtt httpx
MQTT_HOST=... MQTT_USER=... MQTT_PASSWORD=... HALO_URL=https://YOUR-HOST ALARM_TOKEN=... SENSORS='{"cam-1": 7}' python sensor/mqtt_alarm.py
```

An alarm counts as confirmed when Gemini has checked the picture, or when a sensor and a camera in the same home agree. `POST /alarm/over` ends the incident. Tell the residents before the first drill, and tell the fire service as well.

**The real drone.** Set `REAL_CALLERS`, `REAL_PIN` and `DRONE_TOKEN`. In the app open *Misi > Terbang*, choose *Langsung*, connect to the Tello, enter the server and the token under *Telepon*, and press *Izinkan* when the area is clear. Build the app with `.\build.ps1` on Windows.

**Deploy.** On your own server with Docker, point a domain to it, fill in `.env` and run:

```bash
HALO_DOMAIN=halo.example.com docker compose up -d --build
```

This also gets the HTTPS certificate. On another host, use the `Dockerfile`: exactly one container that never sleeps, WebSockets allowed, `/data` on a persistent disk.

Training by phone is limited to 5 minutes per call, `MAX_CALLS` at once and `DAILY_MINUTES` per day. Training without a phone is limited to 20 visitors at once and `WEB_AI_PER_DAY` requests to the model. A real fire has no such limits.

**Before others call.** Run this from another computer with the same settings. It plays one training call over the internet, looks at the Twilio account and the model, and names everything that is missing. It dials nobody.

```bash
set -a; . ./.env; set +a; python -m bridge.check
```

Then call the number yourself once. Only that proves the voice.

## Tests

```bash
cd bridge && python -m pytest -q        # the list, the talk, real and training calls, the drone, the server
npm --prefix web test                   # the live view follows the server
npm --prefix web run build              # type check and build
```

```powershell
.\build.ps1 -Test                       # Android: all unit tests, then the APK
```

## What existed before the hackathon, and what is new

**Existed before:**

- the SKOM DRONE Android app 2.0.1 (tag `v2.0.1`), which flies the DJI Neo 1 and the Ryze Tello by hand and on missions. Described in [`docs/SKOM-DRONE.md`](docs/SKOM-DRONE.md) (Indonesian)
- two separate fire detection projects, which are not part of this repository: [Yololagidetesksiapi](https://github.com/Nexuszzz/Yololagidetesksiapi) (ESP32 sensors, YOLO) and [projekmcudeteksiapi](https://github.com/Nexuszzz/projekmcudeteksiapi) (dashboard, WhatsApp alerts)

**New for Halo:**

- everything in `bridge/`, `web/` and `sensor/`: the voice agent, the incident list, the outbound calls, the 3D alley, the simulator and all their tests
- in the Android app: `PhoneGuard.java`, `PhoneLink.java`, the phone part of `FlightService.java`, the *Telepon* card in `MissionActivity.java`, and their tests
- the Docker image and this documentation

`git diff v2.0.1` shows all of it.

## Limits

- Nobody has used Halo in a real fire. It was tested with simulated calls.
- Twilio starts one call per second by default, so 40 homes take about 40 seconds.
- Some mobile networks filter automated calls. Try every number on the list in a drill.
- People who cannot hear the phone need a neighbour's number on the list, or another alarm.

## License

MIT, see [`LICENSE`](LICENSE). Third-party work is listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
