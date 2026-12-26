# Text for the Devpost page

**Title**

Halo: A Phone-Based Voice AI Agent and Drone That Find Peatland Fires While Still Small

If the field is too short: Halo: Where Is the Fire?

In Indonesian: HALO: Agen Suara AI Berbasis Telepon dan Drone untuk Menemukan Titik Api Kebakaran Lahan Gambut

**Tagline**

Every phone call draws a line. Where the lines cross, there is the fire.

**Inspiration**

In 2026 Indonesia burned again. Peat smoulders under the ground, where satellites hardly see it, and small crews search for hours in fields without roads. But every village around such a field has people who can see the smoke. A century ago, fire lookouts crossed the bearings of two towers. We wondered what happens if every home with a phone becomes a tower.

**What it does**

A sensor in the peat reports heat. Halo phones the homes around the field and asks what they see. People answer the way people talk: "hold on, oh my, it's all orange behind the big palms, quite far off". The AI picks out the facts, Halo reads them back, and with a "yes" the answer becomes a line on the map. Where the lines cross, there is the fire, and the search area shrinks with every call. As soon as somebody sees smoke, Halo phones the volunteers, until enough people and a pump are on the way. The crew leader calls the same number, asks where the fire is, sends a message to everyone at once, and lets a small drone look ahead before anybody steps on burning ground.

**How we built it**

Twilio ConversationRelay carries every conversation, inbound and outbound, with interruptions in the middle of a sentence. The ear is an open model, Qwen3.5 0.8B, that runs on the village's own server without a key: it turns free speech into facts from a fixed form, code throws out whatever was not really said, and the person confirms the rest. It understood 38 of 40 sentences it had never seen, in 1.3 seconds on four processor cores. A Python server turns answers into bearings and computes the place with plain geometry; it also chooses whom to call next, so that the lines cross well. Plain answers, "stop" and "land" never wait for the model. The browser shows a live 3D twin of the training village, built with three.js.

**Challenges**

Deciding what a machine may believe. One wrong witness must not hide the fire, a mailbox must not count as "no smoke", and the circle on the map must not promise too much. Our first circle held the fire only 6 times out of 10, so we made it larger: now it is more than 8 out of 10 in simulation. And a small model likes to add things nobody said, "in thirty minutes" for example. So a fact only counts if its words were really spoken, and that alone took us from 13 to 17 right answers out of 18.

**What we learned**

People on the phone are good sensors if you ask one simple question at a time, and if you never ask them to go and look.

**What's next**

A drill with a real village and its fire volunteers, to measure how well people point at smoke on the phone.

**Built with**

Twilio ConversationRelay, Twilio Voice, Python, FastAPI, Qwen3.5, llama.cpp, React, three.js, LoRaWAN, Android

---

**How to test it (for the judges)**

Open the website. No account is needed, and no real person is called.

1. Call the number you see there, press "Call from this browser", or press "Try it without a phone" if you cannot use a microphone.
2. By phone, type the 4-digit code you hear into the website to watch your village live.
3. Choose a place: peat in Kalimantan or sugarcane in Sidoarjo, both built from open maps. You live in house four and see smoke in the south. Say so in your own words, such as "well, something grey is rising in the south, quite far from us". Watch what the AI heard, then say "yes". Your line appears.
4. Now you lead the crew. Ask "where is the fire?", then "who is coming?", then say "tell the crew to bring masks".
5. Say "go forward two meters and look". The drone in this training is simulated.
6. Open `/admin` for admin mode: start an alarm yourself, watch the lines cross on the map, and send the crew a message. No password is needed for the training village.
7. Open `/control` to fly the training drone yourself with two sticks. Give somebody the six-digit code, and they see your camera from anywhere.

Everything can also be done in Indonesian: press 8.

---

Before submitting: add the phone number and the website, run `python -m bridge.check` until it says READY, keep the server and the Twilio balance alive until judging ends (16 February 2027, check the official rules), and explain that the drone app existed before (see README, "What existed before, and what is new").
