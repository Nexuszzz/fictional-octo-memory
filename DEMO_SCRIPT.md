# Video script, 2 min 40 s

The rules ask for a video under three minutes that shows a live call working from start to end and how Twilio powers it. The organizers advise to have the live call in the first 10 to 15 seconds, and to show one strong example instead of many features. So this is **one call, uncut**, then one more that shows what Halo does when somebody is in danger.

Every line of Halo below is what the code really says. Your own lines are suggestions: say them the way you talk.

## The film

| Time | Picture | Sound |
|---|---|---|
| 0:00 to 0:09 | One picture with a laptop and a phone beside it. A finger presses **Call me** on the website. The phone rings | Voice: "This is Halo, a voice agent built on Twilio. It phones the people around a peat fire and asks what they see. I am one of them." |
| 0:09 to 0:55 | **Uncut.** The hand picks up, speaker on. The laptop shows the view from the window and every sentence as it is said | Halo: "Hi, this is Halo. You asked for this call on our website. It is only practice, nothing is really burning. Are you ready?" · "Yes." |
| | You talk into its question. Halo stops at once | Halo: "A sensor in the peat reports heat. You live in house four..." · "Wait, who is this?" · Halo: "I'm Halo, an AI that phones the people around a fire and asks what they see..." |
| | You turn to the screen and look | "Hold on, let me look." · Halo: "Take your time." · "Oh yes, there is smoke in the south, but it's quite far away." · Halo: "You see smoke in the south, not close to your house, is that right?" · "Yes." |
| 0:55 to 1:15 | The laptop fills the picture. Your line appears, then the lines of the other homes. The number of hectares falls | Voice: "Satellites struggle with fires that burn under the ground. The neighbors can see the smoke, but nobody asks them. Every answer is a line, and where the lines cross, there is the fire. The land is real. The other homes are simulated." |
| 1:15 to 1:40 | Still the same call | "Where is the fire?" · Halo: "My estimate is about ... meters ... of the fire post. Six homes see smoke..." · "Tell the crew to bring masks." · Halo: "I am calling them now." |
| 1:40 to 2:08 | **Two phones, two people, a drill.** One is a resident. The second one rings while the first is still on the line. Caption: *Drill. Both phones are ours.* On the laptop the headline turns to **House ... needs help** | Resident: "There is fire all around us, we can't get out!" · Halo: "Get out if you can, away from the smoke. Stay on the line, I am connecting you to your crew leader." · In the second phone: "This is Halo. House ... needs help and is on the line. Press any key to talk to them." · A key, then: "This is ..., where are you exactly?" |
| 2:08 to 2:28 | [`docs/architecture.png`](docs/architecture.png), each part lit while it is named | Voice: "Twilio's Voice API places the calls. ConversationRelay turns speech into text and back, and lets people interrupt. A small open model on our own server understands the words, code checks them, and plain geometry finds the place. If somebody is trapped, Twilio Dial brings in a person." |
| 2:28 to 2:40 | The website with the number and the address, large | Voice: "In two hundred simulated fires, nine calls put the estimate about forty-five meters from the fire. Type in your number, and Halo calls you." |

If you have the real Tello at hand, five seconds of it may replace the end of the second scene from 1:35: "Go forward two meters and look", with the caption *Real drone, no fire*. Leave it out if the video gets longer than 2:50.

## Before you record

1. `python -m bridge.check` says READY, and `CALL_ME` holds your own country.
2. The model is running. Without it Halo still understands the lines above, but not everything else you may say.
3. For the drill: a `village.json` with your two phones, one as a home and one in `LEADERS`. Start it on the admin desk as a drill. Both owners agreed. Halo begins every call with "This is only a drill".
4. Quiet room, phone on speaker close to the microphone. Record the sound of the phone itself, no music under speech.
5. Try the whole call three times. Speech recognition hears the last word better if you do not speak into Halo's answer, except where you want to interrupt it.

## Must be true

- The two calls are real, live and uncut. Cut between scenes, never inside a call.
- The word **Simulation** in the top bar stays in the picture, and the voice says that the other homes are simulated.
- The numbers come from a simulation, and the voice says so.
- No real fire anywhere. No real victims, names, phone numbers, API keys, PIN or other companies' logos in the picture. Cover the number you type.
- English subtitles for every spoken line. Upload to YouTube as public or unlisted, and open the link once without being signed in.
