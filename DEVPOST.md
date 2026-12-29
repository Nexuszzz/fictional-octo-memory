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

A sensor in the peat reports heat. Halo phones the homes around the field and asks what they see. People answer the way people talk: "hold on, oh my, it's all orange behind the big palms, quite far off". The AI picks out the facts, Halo reads them back, and with a "yes" the answer becomes a line on the map. Where the lines cross, there is the fire, and the search area shrinks with every call. As soon as somebody sees smoke, Halo phones the volunteers, until enough people and a pump are on the way. And if somebody says "we can't get out", Halo stops asking: it connects them to the crew leader, a person, on the same call. The crew leader calls the same number, asks where the fire is, sends a message to everyone at once, and lets a small drone look ahead before anybody steps on burning ground.

**How we built it**

Twilio carries every word:

- **ConversationRelay** holds every conversation, inbound and outbound. People interrupt in the middle of a sentence, pause, switch between English and Indonesian, or press a key.
- **The Voice API** starts the calls: homes, then volunteers, then one message to everybody on the way.
- **Dial with a whisper** brings in a person. Every crew leader's phone rings, whoever picks up hears who needs help, and one key connects the two. A mailbox cannot take the call.
- **The Voice JavaScript SDK** lets a judge answer in the browser, and **Call me** lets Halo ring the judge's own phone.

The ear is an open model, Qwen3.5 0.8B, that runs on the village's own server without a key. It turns free speech into facts from a fixed form, code throws out whatever was not really said, and the person confirms the rest. It understood 38 of 40 sentences it had never seen, in 1.3 seconds on four processor cores. A Python server turns answers into bearings and computes the place with plain geometry; it also chooses whom to call next, so that the lines cross well. Plain answers, "stop", "land" and a cry for help never wait for the model. The browser shows a live 3D twin of the training village, built with three.js.

**Challenges**

Deciding what a machine may believe. One wrong witness must not hide the fire, a mailbox must not count as "no smoke", and the circle on the map must not promise too much. Our first circle held the fire only 6 times out of 10, so we made it larger: now it is more than 8 out of 10 in simulation. And a small model likes to add things nobody said, "in thirty minutes" for example. So a fact only counts if its words were really spoken, and that alone took us from 13 to 17 right answers out of 18.

People do not pick up a phone with an answer. "Yes, hello?" once counted as "yes, I see smoke", and "it's not far" as "far". Both would have been dangerous at a real fire. Now Halo first handles what people say on any call, "who is this?", "sorry?", "hold on", and only what is left can be an answer. More than a hundred such sentences are in our tests.

**What we learned**

People on the phone are good sensors if you ask one simple question at a time, and if you never ask them to go and look.

**What's next**

A drill with a real village and its fire volunteers, to measure how well people point at smoke on the phone.

**Built with**

Twilio ConversationRelay, Twilio Voice API, Twilio Voice JavaScript SDK, Python, FastAPI, Qwen3.5, llama.cpp, React, three.js, LoRaWAN, Android

---

**How to test it (for the judges)**

Open the website. No account is needed, and no other real person is called.

1. Press **Take the call**. You are the resident of house four, and there is smoke outside. Now choose how to talk to Halo:
   - **Call me**: type your phone number, and Halo rings your phone. This is the best way to hear it.
   - **Answer with my microphone**: the same call over Twilio in the browser.
   - **Answer by tapping**: the same conversation without sound from you.
   - Or call the number on the page and enter the four digits Halo reads aloud.
2. Say "yes, in the south" or whatever you like. Interrupt it, ask "who is this?", or say "hold on".
3. Watch your answer become a line, and the other homes' lines cross it. Then press **Go to the fire post**.
4. As the crew leader, ask "Where is the fire?" and "Who is coming?". Then try "Tell the crew to bring masks" and "Send the drone ahead".
5. Press **See the result**, and **See this alarm on the dashboard** to look at the same call from the fire post.

To see what happens in danger, start again and say "we are trapped, we can't get out".

It also works where you live: under **Where it happens**, press **Anywhere…** and search for any village or town. Halo builds the place from the open map in a few seconds and lights a simulated fire beside it.

**Dashboard** in the menu runs a separate practice alarm by itself, with messages to the crew and a report to save. **Drone camera** lets you fly the practice drone, or watch a pilot with a six-digit code.

To see Halo with a village of your own, press **Sign up**: name it, choose its land anywhere on the map, place its homes and list the volunteers, then start a practice alarm on your dashboard. Any email address works, because Halo never sends one.

For Indonesian, choose **Bahasa Indonesia** under the answers or press 8 at the start of the call.


---

**Before submitting** (checked on the [rules](https://twilio.devpost.com/rules) and the [FAQ](https://twilio.devpost.com/details/faqs) on 29 December 2026)

- The deadline is 25 January 2027, 5 pm Pacific, which is **26 January 2027, 08:00 WIB**. After that the app, the repository and the video must stay as they are.
- Ask for the Twilio promo code early: requests close on 22 January, and nobody sends codes between 23 December and 4 January. The code ends with the deadline, but judges call from 4 to 16 February, so put your own credit on the account. ConversationRelay does not work on a trial account.
- Add the phone number and the website. Fill in `CALL_ME` with the countries of the judges, for example `+1`, and allow the same countries in the Twilio Console under Voice > Settings > Geo permissions.
- Run `python -m bridge.check` until it says READY. Keep the server and the balance alive until 16 February 2027.
- The repository is public, and GitHub shows the MIT license under *About*.
- Upload the video ([script](DEMO_SCRIPT.md)) and [`docs/architecture.png`](docs/architecture.png).
- Say that the drone app existed before (see README, "What existed before, and what is new").
