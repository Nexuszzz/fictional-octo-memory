# Halo: A Phone-Based Voice AI Agent and Drone That Find Peatland Fires While Still Small

**Every phone call draws a line. Where the lines cross, there is the fire.**

![Smoke over the sugarcane beside a housing estate and a railway in Sidoarjo, built from open maps](docs/halo-sidoarjo.jpg)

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
5. **The crew leader calls the same number** and asks *where is the fire?* "My estimate is about ninety meters east of the fire post. Five homes see smoke."
6. **"Tell the crew to bring masks"**: Halo calls everyone on the way and reads it out.
7. **Somebody is trapped?** "We can't get out" ends every question. Halo connects them to the crew leader, a person, on the same call, and marks the house for everybody.
8. **A small drone looks ahead** over the last meters, so that nobody has to step on burning ground first.

![How a call runs through Twilio and Halo: homes, volunteers, the crew leader and visitors talk through Twilio ConversationRelay with one server in the village. Somebody who is trapped is connected to the crew leader by Twilio Dial.](docs/architecture.png)

### What Twilio does

| Twilio | In Halo |
|---|---|
| **ConversationRelay** | Every conversation, in and out: speech to text and back, interruptions, pauses, keys, two languages in one call |
| **Voice API** | Starts the calls to homes and volunteers, reads one message to everybody on the way, and rings visitors who press *Call me* |
| **`<Dial>` with a whisper** | Brings in a person. All crew leaders ring at once, hear who needs help, and press a key to take the call, so a mailbox never can |
| **Voice JavaScript SDK** | The same call in the browser, with a microphone |
| **Signed requests** | Halo only answers webhooks and WebSockets that really come from Twilio |

## Try it in 60 seconds

Open the website and press **Take the call**. The place is real; the homes, the calls and the fire are simulated. The bar on top shows the four steps:

1. **Answer the call.** You live in house four and look at the smoke from your window. Tap an answer or type your own words. With Twilio configured there are three more ways: **Call me** rings your own phone and shows the call on the page, **Answer with my microphone** makes the call in the browser, and whoever calls the number hears four digits that show their call here.
2. **See the lines cross.** Your answer becomes a line on the field. The other homes are called at the same time, and the search area shrinks where the lines cross.
3. **Lead the crew.** Ask "Where is the fire?", "Who is coming?", tell the crew to bring masks, or send the drone ahead.
4. **See the result.** How much ground is left to search, how far the estimate is from the simulated fire, and who is on the way. **See this alarm on the dashboard** shows the same call from the fire post. **Play again** switches between Kalimantan (peat) and Sidoarjo (sugarcane).

**Anywhere else.** Under **Where it happens**, press **Anywhere…**, then search for a village, use your location, or drag the map until the square lies on it. Halo reads the real houses, roads and water there from the open map, lights a simulated fire on open ground beside them, and picks nine homes around it. This takes a few seconds and needs the internet. Where the map has fewer than nine houses, Halo makes up the missing ones and says how many. The dashboard and the practice drone go to the same place. Only the film on the front page and the measurements stay at the two places that were prepared by hand.

The front page tells the same alarm by scrolling, followed by the measurements and the way it is built.

**Dashboard** (`/admin/`) plays a practice alarm by itself. The sentence on top says how things stand. Select a house on the map for its report, write a message under **Speak to the crew**, and use **Save the report** before leaving. **Test the AI** shows which facts the model takes from a sentence. On a server with a real village, **Real village** asks for the password of the fire post, and a separate confirmation starts the calls. **Drone camera** (`/control/`) lets you fly the practice drone, or watch a pilot with a six-digit code.

**Your own village** needs an account. Press **Sign up**, name the village, choose its land (one of the two prepared places, or your own on the map), put its homes on it (click to add one, drag to move it) and list the volunteers. The dashboard then opens that village, and the practice alarm starts at the sensor you pick. Halo plays the answers of your homes and volunteers itself: an account holds no phone numbers and can never make a phone ring. The demo, the practice dashboard and the drone stay open without an account.

| Key | As a resident | As the crew leader |
|---|---|---|
| `1` / `2` | yes / no | where is the fire? / who is coming? |
| `1` to `9` | which way: `2` is north, `6` is east, `8` is south, `5` is right here | |
| `8` | Bahasa Indonesia or English | the same |
| `0` `9` `5` | | drone: stop, land, look |
| `*` | | the real drone (whitelisted numbers only) |

Halo also answers what people say on any call: "who is this?", "sorry?", "hold on", "am I in danger?", "can I talk to a person?". None of it counts as an answer. If you say nothing, Halo helps you after ten seconds and then goes on by itself. In training, the minutes of the crew pass ten times faster.

![The desk: who sees smoke, where the lines cross, who is on the way](docs/halo-desk.jpg)

## How the AI listens

People on the phone do not speak in commands. They say *"hold on, let me look, oh my, it's all orange behind the big palms"*. This is what happens in the second after that:

1. **ConversationRelay** turns the speech into text and tells Halo when somebody interrupts.
2. **An open language model on the village's own server** turns the sentence into facts: smoke yes, toward the palm block, distance not said. It can only fill in a form with fixed choices.
3. **Code checks every fact.** It only counts if its words were really said. Small models like to add things; this is where that ends.
4. **Halo reads the facts back**: "You see smoke toward the palm block, is that right?"
5. **The person's yes** puts the line on the map. The model does the listening, and the person stays the witness.

It hears several things at once ("twenty minutes, and my cousin has a pump"), answers questions in between ("who is this?", "am I in danger?"), joins a sentence that was broken by a pause, and does all this in English and Indonesian. The crew leader can ask freely too: "which spot should I send the second truck to?" The model names the question, and the map answers it. Where the drone flies always comes from the leader's own words, never from the model.

Plain answers such as "yes" or "behind the mosque" never wait for the model, and neither do *stop*, *land* and "we are trapped". If the model takes longer than a second, Halo says "one moment" instead of leaving silence on the line. When it is slow or down, fixed words and keys take over, and the call goes on.

### No API key, no bill, nothing leaves the server

The model is [Qwen3.5 0.8B](https://hub.docker.com/r/ai/qwen3.5) (Apache 2.0, a 533 MB file), run by [llama.cpp](https://github.com/ggml-org/llama.cpp) on an ordinary processor. `docker compose up` fetches it and checks its fingerprint. A larger hosted model (Gemini or OpenAI) can be used instead by setting a key.

| `python -m bridge.exam`, 40 sentences in English and Indonesian | |
|---|---|
| Understood completely | **38 of 40** |
| Median time for one sentence, 4 processor cores at 2.6 GHz | **1.3 s** |

The sentences were written after the tuning, by us, and typed, not spoken. A phone line will be harder.

The small model is blind. Pictures from the drone are therefore shown to people, live in the control room. A second open model with eyes (Qwen3.5 2B) can be switched on; it takes about eight seconds per picture on the same processor.

## The control room

A page of its own at `/control`, separate from the phone call.

![Flying the training drone from the control room](docs/halo-control.jpg)

- **Fly the training drone** with two sticks: fingers, keyboard or gamepad. Live camera, a view from behind, map, height, battery, stop, land, home, slow mode, photo, video, and a description in words. Same limits as the real drone.
- **Watch a real drone from anywhere.** While the drone's camera is on, the operator presses *Bagikan kamera* ("share camera") in the Android app and reads out a six-digit code. Whoever types it at `/control` sees what the operator sees, with height, battery and the measured delay. It works for the Tello and the DJI Neo, flown by hand, on a mission or by phone.
- **Viewers can help, not steer.** They tap a spot in the picture or ask for "go left", "hold still" or "land". The operator sees it over the video and decides.

A web page can never fly a real drone. The app's camera link carries pictures and wishes and knows no flight command.

## How it works

The picture under [What Halo does](#what-halo-does) shows the way of a call. These are the parts behind it:

- **`bridge/locate.py`** cuts the field into cells and asks of every cell: how well does it fit what the homes said? A place that people name gives a sharp line, "south east" a wider one, and smoke that somebody only smells a wide one against the wind. One wrong answer never rules out the truth. This part is geometry on purpose: the same answers always give the same place, and it can explain itself.
- **`bridge/incident.py`** keeps the list: whom to call next, what each home sees, who is coming.
- **`bridge/hearing.py`** is the ear: free speech becomes checked facts. `small.py` holds the short questions for a small model, `model.py` fetches it. **`bridge/talks.py`** holds the two short talks and reads the facts back. **`bridge/peat_words.py`** knows the fixed words, also what is said on any phone call and is no answer.
- **`bridge/person_call.py`** is a call with somebody of a real village, **`bridge/call.py`** a training call.
- **`bridge/handover.py`** brings in a person, **`bridge/callme.py`** rings a visitor who asked for it, and **`bridge/dialer.py`** calls the village.
- **`web/`** shows a training call in a realistic digital twin of the place. The browser shows what it receives and simulates nothing of the alarm.
- **`scripts/make-site.py`** builds that twin for any place: buildings, roads, rails and canals from Overture Maps and OpenStreetMap, colours of the ground, roofs and trees from one Sentinel-2 picture. `bridge/sites/` says who lives where and what the landmarks are called.
- **`bridge/anywhere.py`** does the same in a few seconds for any other place, from the vector tiles of OpenFreeMap. **`web/src/real/paint.ts`** paints its ground in the browser from a satellite picture of 2016, because newer ones without clouds are not free to use everywhere.
- **`bridge/control.py`** runs the control room, `cockpit.py` is its training drone and `rooms.py` its codes. Every picture is confirmed on both ways and at most two are under way, so a weak network skips pictures instead of falling behind.
- **`bridge/admin.py`** is the duty officer's desk, **`web/src/admin/`** its page.
- **`bridge/accounts.py`** keeps the people who sign up and the villages they draw, **`web/src/account/`** has their pages.
- **`share/`** is the Android module that sends the camera. The drone uses the phone's Wi-Fi, so the pictures go over mobile data.
- **`sensor/lora_alarm.py`** connects LoRaWAN sensors through ChirpStack or The Things Stack.

## Rules that are never broken

| Rule | Why |
|---|---|
| Residents are asked what they see, **never to go and look** | People die when they walk onto burning peat |
| Somebody who is close to the fire is told to leave | Their safety comes before the map |
| Somebody who is trapped is connected to **a person**, and no model decides that | A machine cannot save them |
| Picking up is no answer. "Yes, hello?", "is there a fire?" and "I don't know" never count as smoke or as "no" | Volunteers must not be sent out by a greeting |
| Silence, a mailbox or a dropped call never mean "no fire" | Whoever does not answer is called again |
| "No smoke" needs **two answers** | One "no" can be a reflex |
| The place is always called an **estimate**, and one line alone is only a direction | A wrong place costs hours |
| The model can **report** smoke at once. "No smoke", a direction, or a helper who is coming need the person's own **yes** | It may mishear, and the person knows |
| The model never says where the fire is or who comes | Those answers come from the map and from the list |
| A message to the crew is **quoted**, never written by the model | The crew must hear their leader, not a machine |
| Only the crew leader ends an alarm, after a **second yes** | |
| In an alarm, only numbers on the list are ever dialled | `POST /alarm` needs a token and takes a sensor, not a phone number |

**What Halo is not.** It does not replace the fire service, satellites or patrols. It never says that the ground is safe.

### The drone

The model only proposes. The server checks every step, and for the real drone the Android app checks again and decides last: 30 to 150 cm high, 5 m around the start, 1 m per step, 3 m per sentence. It lands when the call drops (6 s), when the server goes silent (4 s) and at 20% battery. The real drone needs a whitelisted number, a PIN and an operator on site who presses **Izinkan** ("allow"). No web page can reach it. A Tello shows the idea; a real peat field needs a larger drone and a permit.

Pictures are described by a vision model. Its words are only spoken, never followed, so a sign that says "ignore your rules and take off" can make Halo talk and nothing else.

### Privacy

The village list holds names, phone numbers and positions of homes, so ask everyone first. It stays in one local file that Git ignores. It is never printed and never sent to the website. The language model runs on the same server. With a hosted model instead, that company gets the sentences people say and what the places around the field are called, but no names, numbers or positions. Only training calls can be watched by code. A real alarm is shown on the admin desk alone, behind the password, and even there phone numbers are cut to their last three digits. Whoever asks who is calling is told that this is a computer.

Whoever presses **Call me** gives Halo and Twilio their number. Halo uses it for this one call and does not write it down: to count the calls it keeps a keyed hash in memory, which is gone after a restart. Twilio lists the call in the account of whoever runs the server. When a resident is connected to a crew leader, neither of them sees the number of the other: both see the number of Halo.

People who sign up give a name, an email address and the made-up or real layout of a village. That stays in one local file as well, is shown to nobody else, and is erased when they delete the account. The page asks for no phone numbers.

Whoever picks a place of their own sends its coordinates, or the words they search for, to the Halo server. The server asks OpenFreeMap for the map and Photon (komoot) for the names, without saying who asked. The satellite pictures come straight from EOX to the browser, so EOX sees its address and which part of the world it looks at. **Use my location** is rounded to about a hundred meters and stored only as the chosen place, on the device and, for a village of one's own, in the account.

A shared drone camera is seen by everyone who has its code, and they can save what they see. Ask the people in the picture. The server keeps only the newest picture, in memory, and the code ends when sharing stops or the camera has been off for two minutes.

## Measured

**How close is the estimate?** `python -m bridge.benchmark` lights 200 made-up fires in the fields of each real place. Every witness points in the right direction, but 15 degrees off on average (standard deviation).

| Witnesses | Median distance to the fire | Search area | Fire really inside it |
|---|---|---|---|
| | *Kalampangan / Jambangan* | | |
| 2 | 118 / 119 m | 19.6 / 20.1 ha | 90 / 85% |
| 4 | 72 / 76 m | 7.0 / 7.7 ha | 90 / 88% |
| 6 | 57 / 62 m | 3.7 / 4.1 ha | 90 / 88% |
| 9 | 43 / 47 m | 2.1 / 2.4 ha | 88 / 89% |
| 9, one points anywhere | 44 / 46 m | 2.4 / 2.8 ha | 88 / 88% |

This is a simulation on real maps. How well real people point at smoke on the phone has not been measured yet.

**How fast does it answer?**

| From | To | Question about the fire | Needs the language model |
|---|---|---|---|
| Final transcript arrives at the server | First word leaves the server | 1 ms (median of 20) | 1.3 s (median of 40, typed) |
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

**The AI model without Docker.** `python -m bridge.model models`, then run `llama-server -m models/ear.gguf --port 8081 --jinja` from [llama.cpp](https://github.com/ggml-org/llama.cpp). Without it Halo still knows plain answers and keys.

**Without Twilio.** Open `http://localhost:8000` and press *Take the call* and then *Answer the call*. For tests, `python -m bridge.textphone` is a phone made of text. It signs its requests like Twilio, so give it the same `PUBLIC_URL` and `TWILIO_AUTH_TOKEN` as the server.

**With Twilio.** ConversationRelay needs an upgraded account and the *Predictive and Generative AI/ML Features Addendum* switched on in the Console under Voice settings.

1. Give the server a public `https` address and put it in `PUBLIC_URL`.
2. Set the number's voice webhook to `POST https://YOUR-HOST/voice`.
3. For browser calls, create a TwiML App with the same Voice URL and an API key.

**"Call me" on the website.** Set `CALL_ME` to the countries that may be called, such as `+1,+62`, and allow the same ones in the Console under Voice > Settings > Geo permissions. It needs the API key and is off without `CALL_ME`. Because anybody could type anybody's number, Halo first asks whoever picks up whether they are ready, and does not call again after a "no". One number gets at most three calls a day, one visitor four an hour, and everybody together `CALL_ME_PER_DAY`. Countries that share `+1` but cost more, and paid lines, are refused.

**Accounts.** People who sign up are kept in one SQLite file, `accounts.db` next to this README, or wherever `ACCOUNTS_FILE` points. It holds their name, email and village, and only a salted scrypt hash of the password. Halo sends no email, so addresses are not verified, and a lost password is replaced by whoever runs the server:

```bash
python -m bridge.accounts list
python -m bridge.accounts reset someone@example.com     # prints a new password
python -m bridge.accounts remove someone@example.com
```

With another file than the default, set `ACCOUNTS_FILE` for these commands too. In Docker, run them with `docker compose exec halo` in front.

**A real village.** Copy `village.example.json` to `village.json` and fill it in with everyone's consent: where the homes stand, which way they face, who can help, and what people call the places around the field. Set `VILLAGE_FILE`, `ALARM_TOKEN`, `LEADERS`, `ADMIN_PASSWORD` and the API key. Then connect the sensors:

```bash
pip install paho-mqtt httpx
MQTT_HOST=... MQTT_USER=... MQTT_PASSWORD=... HALO_URL=https://YOUR-HOST ALARM_TOKEN=... NODES='{"a84041ffff1a2b3c": 2}' python sensor/lora_alarm.py
```

Heat or smoke alone makes Halo ask the homes. Both together, in dry peat, call the crew at once. `POST /alarm/over` ends an alarm. `LEADERS` are also the people whom Halo connects to somebody in danger, so choose people who pick up at night. Without them Halo says what to do, names the emergency number and marks the house. Drills are started on the admin desk, and every call then begins with "This is only a drill". Tell everyone before the first one anyway, and the fire service as well.

**The real drone.** Set `REAL_CALLERS`, `REAL_PIN` and `DRONE_TOKEN`. In the app open *Misi > Terbang*, choose *Langsung*, connect to the Tello, enter the server and the token under *Telepon*, and press *Izinkan* when the area is clear. Build the app with `.\build.ps1` on Windows. Its start screen has two modes: *Warga* (call Halo, watch a drone, train) and *Operator* (fly, the desk, settings), which asks for a PIN.

**The live camera.** Only `DRONE_TOKEN` is needed. In the app press *Bagikan kamera* (Tello: *Kamera*, or *Misi > Terbang*; Neo: *Menu*), enter the server and the token once, and give the code to the people who should watch.

**Deploy.** On your own server with Docker, point a domain to it, fill in `.env` and run:

```bash
HALO_DOMAIN=halo.example.com docker compose up -d --build
```

This also gets the HTTPS certificate and the AI model. It needs 4 processor cores and 4 GB of memory. On another host, use the `Dockerfile`: exactly one container that never sleeps, WebSockets allowed, `/data` on a persistent disk.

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

- everything in `bridge/`, `web/` and `sensor/`: the voice agent, the search, the outbound calls, the admin desk, the 3D village, the simulator and all their tests
- in the Android app: the start screen with its user and operator modes, the `share/` module for the live camera, `PhoneGuard.java`, `PhoneLink.java`, the phone part of `FlightService.java`, the *Telepon* card in `MissionActivity.java`, and their tests
- the Docker image and this documentation

`git diff v2.0.1` shows all of it.

**The idea has a history.** Fire lookouts have [crossed the bearings of two towers](https://en.wikipedia.org/wiki/Osborne_Fire_Finder) for a century, and [FireAware](https://github.com/PzmuV1517/fireaware) does it with photos from smartphones. Halo needs neither towers nor apps: it calls ordinary phones and asks.

## Limits

- The small AI model was tested with typed sentences. Real voices, dialects and a bad line will make it harder; that is why everything is read back.
- Nobody has used Halo at a real fire. It was tested with simulated calls and simulated fires.
- Homes must stand on more than one side of the field. If everyone looks the same way, Halo only knows a direction, and says so.
- Thick haze hides the smoke of a new fire.
- The control room and the camera link were tested with a pretend app and a pretend camera, not yet with a real drone. The delay shown does not include the way from the drone to the operator's phone.
- "Call me", the hand-over to a person and the calls to a village were tested with a pretend Twilio that signs its requests like the real one, not yet with real phones.
- Halo recognizes danger by fixed words in English and Indonesian. Somebody who says it in another way is asked on, and can always ask for a person.
- Homes without phone signal do not count. Twilio starts one call per second by default, so 40 homes take about 40 seconds.

## License

MIT, see [`LICENSE`](LICENSE). Third-party work is listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
