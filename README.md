# Halo: A Phone-Based Voice AI Agent and Drone That Find Peatland Fires While Still Small

**Every phone call draws a line. Where the lines cross, there is the fire.**

![Nine homes were phoned. Their lines of sight cross over the fire, and the search area has shrunk](docs/halo-peat.jpg)

Built for the Twilio Voice AI Hackathon, Track 1: The Voice AI Agent.

## The problem

Peat burns under the ground. A fire can smoulder for a long time before anybody knows where it is. 2026 is one of the worst years so far: researchers of Universitas Indonesia mapped [3.69 million burnt hectares](https://mediaindonesia.com/humaniora/968581/karhutla-2026-meluas-hingga-369-juta-hektare-tata-kelola-hutan-dan-gambut-perlu-dibenahi) in Indonesia between July and October.

Satellites help, but [they struggle](https://www.asia-pacific-solidarity.net/news/2026-09-04/nasa-says-underground-peat-fires-make-indonesias-wildfires-harder-track.html) with fires that are small, covered by smoke or burning underground. Somebody has to go and look, in a field without roads, where the ground itself may be on fire.

The people who live around the field can see the smoke. Nobody asks them, and nobody puts their answers together.

## What Halo does

1. **A sign comes in** from a LoRa sensor in the peat, or from a resident who calls.
2. **Halo phones the homes around the field** and asks two questions: "Can you see smoke?" and "Which way is it?"
3. **Every answer becomes a line on the map.** "Behind the mosque", "south east", "on the left of my house", or a phone key used as a compass. Where the lines cross, there is the fire. Each time Halo calls the home whose view helps most.
4. **As soon as somebody sees smoke, it calls the volunteers**, the nearest first, until enough people and a pump are on the way. Nobody else is woken up.
5. **The crew leader calls the same number** and asks *where is the fire?* "My estimate is about seventy meters south of the old tree. Six homes see smoke."
6. **"Tell the crew to bring masks"**: Halo calls everyone on the way and reads it out.
7. **A small drone looks ahead** over the last meters, so that nobody has to step on burning ground first.

![The five steps, from the first sign to the crew leader](docs/halo-flow-en.png)

## Try it in 60 seconds

Everyone gets their own training village with made-up people. No real person is called. Pick one way in:

- **By phone:** call the number on the website, then type the 4-digit code you hear to watch your village live in 3D.
- **From the browser:** press *Call from this browser* and allow the microphone.
- **Without a phone:** press *Try it without a phone* and tap or type your answers. It is the same server and the same conversation, only without Twilio's speech recognition and voice.

Then:

1. You live in house four and see smoke behind the old tree. **Say it in your own words**, as you would to a neighbour: *"well, there is something smoky rising behind the old tree, quite far from us"*. Halo tells you what it understood. Say **"yes"**, your line appears, and the search area shrinks.
2. Now you lead the crew. Ask **"where is the fire?"**, then **"who is coming?"**
3. Say **"tell the crew to bring masks"**. Everyone on the way gets a call.
4. Say **"go forward two meters and look"**. The drone flies there and describes what it sees. Key **0** stops it, **9** lands it.

If you say nothing, Halo helps you after ten seconds and then goes on by itself. In training, the minutes of the crew pass ten times faster.

| Key | As a resident | As the crew leader |
|---|---|---|
| `1` / `2` | yes / no | where is the fire? / who is coming? |
| `1` to `9` | which way: `2` is north, `6` is east, `8` is south, `5` is right here | |
| `8` | Bahasa Indonesia or English | the same |
| `0` `9` `5` | | drone: stop, land, look |
| `*` | | the real drone (whitelisted numbers only) |

## How the AI listens

People on the phone do not speak in commands. They say *"hold on, let me look, oh my, it's all orange behind the big palms"*. This is what happens in the second after that:

1. **ConversationRelay** turns the speech into text and tells Halo when somebody interrupts.
2. **A language model** (Gemini or OpenAI) turns the sentence into facts: smoke yes, toward the palm block, distance not said. It can only fill in a form with fixed choices, so it cannot invent a place.
3. **Halo reads the facts back**: "You see smoke toward the palm block, is that right?"
4. **The person's yes** puts the line on the map. The model does the listening, and the person stays the witness.

It hears more than one thing at once ("twenty minutes, and my cousin has a pump"), answers questions in between ("who is this?", "am I in danger?") and then returns to its own, joins a sentence that was broken by a pause, and does this in English and Indonesian. The crew leader can ask freely too: "which spot should I send the second truck to?" The model understands the question, and the map answers it.

Plain answers such as "yes" or "behind the mosque" never wait for the model, and neither do *stop* and *land*. When the model is slow or down, fixed words and keys take over, and the call goes on. On the website you can watch what the AI heard.

`python -m bridge.exam` gives your model 18 real-life sentences and prints how many it understood, and how fast.

## The control room

A page of its own at `/control`, separate from the phone call.

![Flying the training drone from the control room](docs/halo-control.jpg)

- **Fly the training drone** with two sticks: fingers, keyboard or gamepad. Live camera, a view from behind, map, height, battery, stop, land, home, slow mode, photo, video, and a description in words. Same limits as the real drone.
- **Watch a real drone from anywhere.** While the drone's camera is on, the operator presses *Bagikan kamera* ("share camera") in the Android app and reads out a six-digit code. Whoever types it at `/control` sees what the operator sees, with height, battery and the measured delay. It works for the Tello and the DJI Neo, flown by hand, on a mission or by phone.
- **Viewers can help, not steer.** They tap a spot in the picture or ask for "go left", "hold still" or "land". The operator sees it over the video and decides.

A web page can never fly a real drone. The app's camera link carries pictures and wishes and knows no flight command.

## How it works

```
 LoRa sensor ──► sensor/lora_alarm.py ──► POST /alarm
 Resident who calls ────────────────────────┐  │
                                            ▼  ▼
 Homes      ◄── "what do you see?" ──┐   bridge/ (FastAPI)            Gemini or OpenAI
 Volunteers ◄── "can you come?" ─────┼─► locate.py: the lines    ◄──► understands free
 Crew leader ──► same number ────────┘   incident.py: the list        sentences, nothing more
                  Twilio                 talks.py: the questions
                  ConversationRelay         │             │
                                            ▼             ▼
                              web/ (3D training view)   drone: simulated, or a real Tello
                                                        through the SKOM DRONE Android app

 Operator's app ── pictures ──► bridge/control.py ──► web/control/ (any number of places, up to 12 viewers)
                ◄── wishes ───                  ◄──
```

- **`bridge/locate.py`** cuts the field into cells and asks of every cell: how well does it fit what the homes said? A place that people name gives a sharp line, "south east" a wider one, and smoke that somebody only smells a wide one against the wind. One wrong answer never rules out the truth. This part is geometry on purpose: the same answers always give the same place, and it can explain itself.
- **`bridge/incident.py`** keeps the list: whom to call next, what each home sees, who is coming.
- **`bridge/hearing.py`** is the ear: free speech becomes checked facts. **`bridge/talks.py`** holds the two short talks and reads the facts back.
- **`web/`** shows a training call as a live digital twin, drawn like an anime. The browser shows what it receives and simulates nothing.
- **`bridge/control.py`** runs the control room, `cockpit.py` is its training drone and `rooms.py` its codes. Every picture is confirmed on both ways and at most two are under way, so a weak network skips pictures instead of falling behind.
- **`share/`** is the Android module that sends the camera. The drone uses the phone's Wi-Fi, so the pictures go over mobile data.
- **`sensor/lora_alarm.py`** connects LoRaWAN sensors through ChirpStack or The Things Stack.

## Rules that are never broken

| Rule | Why |
|---|---|
| Residents are asked what they see, **never to go and look** | People die when they walk onto burning peat |
| Somebody who is close to the fire is told to leave | Their safety comes before the map |
| Silence, a mailbox or a dropped call never mean "no fire" | Whoever does not answer is called again |
| "No smoke" needs **two answers** | One "no" can be a reflex |
| The place is always called an **estimate**, and one line alone is only a direction | A wrong place costs hours |
| The model can **report** smoke at once. "No smoke", a direction, or a helper who is coming need the person's own **yes** | It may mishear, and the person knows |
| The model never says where the fire is or who comes | Those answers come from the map and from the list |
| A message to the crew is **quoted**, never written by the model | The crew must hear their leader, not a machine |
| Only the crew leader ends an alarm, after a **second yes** | |
| Only numbers on the list are ever dialled | `POST /alarm` needs a token and takes a sensor, not a phone number |

**What Halo is not.** It does not replace the fire service, satellites or patrols. It never says that the ground is safe.

### The drone

The model only proposes. The server checks every step, and for the real drone the Android app checks again and decides last: 30 to 150 cm high, 5 m around the start, 1 m per step, 3 m per sentence. It lands when the call drops (6 s), when the server goes silent (4 s) and at 20% battery. The real drone needs a whitelisted number, a PIN and an operator on site who presses **Izinkan** ("allow"). No web page can reach it. A Tello shows the idea; a real peat field needs a larger drone and a permit.

Pictures are described by a vision model. Its words are only spoken, never followed, so a sign that says "ignore your rules and take off" can make Halo talk and nothing else.

### Privacy

The village list holds names, phone numbers and positions of homes, so ask everyone first. It stays in one local file that Git ignores. It is never printed and never sent to the website. The language model gets the sentences people say and what the places around the field are called, but no names, numbers or positions. Only training calls can be watched. Whoever asks who is calling is told that this is a computer.

A shared drone camera is seen by everyone who has its code, and they can save what they see. Ask the people in the picture. The server keeps only the newest picture, in memory, and the code ends when sharing stops or the camera has been off for two minutes.

## Measured

**How close is the estimate?** `python -m bridge.benchmark` lights 200 made-up fires in the training village (582 by 505 meters, 23 hectares to search). Every witness points in the right direction, but 15 degrees off on average (standard deviation).

| Witnesses | Median distance to the fire | Search area | Fire really inside it |
|---|---|---|---|
| 2 | 90 m | 9.1 ha | 88% |
| 4 | 67 m | 4.6 ha | 88% |
| 6 | 54 m | 2.9 ha | 88% |
| 9 | 41 m | 1.8 ha | 88% |
| 9, one points anywhere | 43 m | 1.9 ha | 86% |

This is a simulation. How well real people point at smoke on the phone has not been measured yet.

**How fast does it answer?**

| From | To | Question about the fire | Needs the language model |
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

**A real village.** Copy `village.example.json` to `village.json` and fill it in with everyone's consent: where the homes stand, which way they face, who can help, and what people call the places around the field. Set `VILLAGE_FILE`, `ALARM_TOKEN`, `LEADERS` and the API key. Then connect the sensors:

```bash
pip install paho-mqtt httpx
MQTT_HOST=... MQTT_USER=... MQTT_PASSWORD=... HALO_URL=https://YOUR-HOST ALARM_TOKEN=... NODES='{"a84041ffff1a2b3c": 2}' python sensor/lora_alarm.py
```

Heat or smoke alone makes Halo ask the homes. Both together, in dry peat, call the crew at once. `POST /alarm/over` ends an alarm. Tell everyone before the first drill, and tell the fire service as well.

**The real drone.** Set `REAL_CALLERS`, `REAL_PIN` and `DRONE_TOKEN`. In the app open *Misi > Terbang*, choose *Langsung*, connect to the Tello, enter the server and the token under *Telepon*, and press *Izinkan* when the area is clear. Build the app with `.\build.ps1` on Windows.

**The live camera.** Only `DRONE_TOKEN` is needed. In the app press *Bagikan kamera* (Tello: *Kamera*, or *Misi > Terbang*; Neo: *Menu*), enter the server and the token once, and give the code to the people who should watch.

**Deploy.** On your own server with Docker, point a domain to it, fill in `.env` and run:

```bash
HALO_DOMAIN=halo.example.com docker compose up -d --build
```

This also gets the HTTPS certificate. On another host, use the `Dockerfile`: exactly one container that never sleeps, WebSockets allowed, `/data` on a persistent disk.

Training by phone is limited to 5 minutes per call, `MAX_CALLS` at once and `DAILY_MINUTES` per day. Training without a phone is limited to 20 visitors at once and `WEB_AI_PER_DAY` requests to the model. A real alarm has no such limits.

**Before others call.** Run this from another computer with the same settings. It plays one training call over the internet, looks at the Twilio account and the model, and names everything that is missing. It dials nobody.

```bash
set -a; . ./.env; set +a; python -m bridge.check
```

Then call the number yourself once. Only that proves the voice.

## Tests

```bash
python -m pytest -q bridge/tests        # the lines, how it listens, the talks, real and training calls, the drone, the control room
npm --prefix web test                   # the live view follows the server
npm --prefix web run build              # type check and build
```

```powershell
.\build.ps1 -Test                       # Android: all unit tests, then the APK
```

## What existed before, and what is new

**Existed before the hackathon:** the SKOM DRONE Android app 2.0.1 (tag `v2.0.1`), which flies the DJI Neo 1 and the Ryze Tello by hand and on missions. Described in [`docs/SKOM-DRONE.md`](docs/SKOM-DRONE.md) (Indonesian).

**New for Halo:**

- everything in `bridge/`, `web/` and `sensor/`: the voice agent, the search, the outbound calls, the 3D village, the simulator and all their tests
- in the Android app: the `share/` module for the live camera, `PhoneGuard.java`, `PhoneLink.java`, the phone part of `FlightService.java`, the *Telepon* card in `MissionActivity.java`, and their tests
- the Docker image and this documentation

`git diff v2.0.1` shows all of it.

**The idea has a history.** Fire lookouts have [crossed the bearings of two towers](https://en.wikipedia.org/wiki/Osborne_Fire_Finder) for a century, and [FireAware](https://github.com/PzmuV1517/fireaware) does it with photos from smartphones. Halo needs neither towers nor apps: it calls ordinary phones and asks.

## Limits

- How well the AI understands depends on the model you choose. Run `python -m bridge.exam` with yours.
- Nobody has used Halo at a real fire. It was tested with simulated calls and simulated fires.
- Homes must stand on more than one side of the field. If everyone looks the same way, Halo only knows a direction, and says so.
- Thick haze hides the smoke of a new fire.
- The control room and the camera link were tested with a pretend app and a pretend camera, not yet with a real drone. The delay shown does not include the way from the drone to the operator's phone.
- Homes without phone signal do not count. Twilio starts one call per second by default, so 40 homes take about 40 seconds.

## License

MIT, see [`LICENSE`](LICENSE). Third-party work is listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
