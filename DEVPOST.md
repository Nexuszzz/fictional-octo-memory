# Text for the Devpost page

**Title**

Halo: A Phone-Based Voice AI Agent and Drone That Help Residents Evacuate During Neighborhood Fires

If the field is too short: Halo: Who's Still Inside?

In Indonesian: HALO: Agen Suara AI Berbasis Telepon dan Drone untuk Membantu Evakuasi Warga saat Kebakaran Permukiman

**Tagline**

When a fire starts, Halo phones every home at once and finds out who is still inside.

**Inspiration**

In a crowded alley, a fire needs only minutes to reach the next house. When firefighters arrive, they ask one thing first: who is still inside? Nobody has a list. We had already built fire sensors that send a WhatsApp message. We learned that a message wakes nobody, and that it cannot tell you who is trapped. A phone call can.

**What it does**

An alarm makes Halo call every home on the list, one per second: the burning home first, then people who cannot leave alone. It asks if everyone is out, counts heads, and notices when somebody is missing. If nobody answers, it calls a neighbour. Firefighters call the same number and ask "who is still inside?" Halo reads out one home at a time, the most urgent first. On request, a small drone looks down the alley and says what would block a stretcher.

**How we built it**

Twilio ConversationRelay carries every conversation, inbound and outbound. A Python server keeps the list and runs the talks. Fixed grammars in English and Indonesian answer at once; Gemini or OpenAI help only with sentences they do not know. The browser shows a live 3D twin of the training alley, built with three.js.

**Challenges**

The hard part was deciding what a machine may believe. A voicemail that says "we're out right now" must not close a home. So a home closes only after two clear answers from a person, and the language model can raise an alarm but never end one.

**What we learned**

For a voice agent in an emergency, the most important feature is knowing what it does not know. "No answer" is information, and it has to be said out loud.

**What's next**

A drill with a real neighbourhood and its fire service, and more languages: Javanese and Sundanese first.

**Built with**

Twilio ConversationRelay, Twilio Voice, Python, FastAPI, React, three.js, Gemini or OpenAI, ESP32, Android

**How to test it (for the judges)**

Open the website. No account is needed, and no real home is called.

1. Call the number you see there, press "Call from this browser", or press "Try it without a phone" if you cannot use a microphone.
2. By phone, type the 4-digit code you hear into the website to watch your alley live.
3. You live in house four. Say "yes, everybody is out", then "three". Halo notices that one person is missing.
4. You are now the firefighter. Ask "who is still inside?", then "next".
5. Say "check the alley ahead, two meters". The drone in this training is simulated.

Everything can also be done in Indonesian: press 8.

---

Before submitting: replace "Gemini or OpenAI" with the one you really used, add the phone number and the website, run `python -m bridge.check` until it says READY, keep the server and the Twilio balance alive until judging ends (16 February 2027, check the official rules), and explain that the drone app existed before (see README, "What existed before the hackathon").
