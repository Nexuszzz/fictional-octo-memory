# Third-party notices

Halo is MIT licensed (see `LICENSE`). It uses the work of others:

## Code adapted into this repository

**neo-control**, <https://github.com/lslv1243/neo-control>, MIT License, Copyright (c) 2026 Leonardo Silva.
Protocol framing in `neo/src/main/java/id/zekken/moontopia/core/` (`Duml.java`, `NeoWire.java`) is derived from it.
Full license text: `neo/src/main/assets/third_party_notices.txt`.

## Bundled in the Android app

| Component | Version | License |
|---|---|---|
| Vosk Android, Alpha Cephei Inc. and Kaldi contributors, <https://github.com/alphacep/vosk-api> | 0.3.75 | Apache 2.0 |
| vosk-model-small-en-us, Alpha Cephei Inc., <https://alphacephei.com/vosk/models> | 0.15 | Apache 2.0 |
| JNA, <https://github.com/java-native-access/jna> | 5.18.1 | Apache 2.0 (dual-licensed with LGPL 2.1) |
| EfficientDet-Lite0 detection model, TensorFlow and Google contributors, <https://www.kaggle.com/models/tensorflow/efficientdet/tfLite/lite0-detection-metadata/1> | 1 | Apache 2.0 |
| LiteRT, Google and TensorFlow contributors, <https://github.com/google-ai-edge/LiteRT> | 1.4.2 | Apache 2.0 |
| OkHttp, Square Inc., <https://github.com/square/okhttp>, with Okio and the Kotlin standard library | 4.12.0 | Apache 2.0 |

The Apache License 2.0 is in `tello/src/main/assets/licenses/Apache-2.0.txt`.

## Used by the server (installed from PyPI, not copied here)

| Component | License |
|---|---|
| FastAPI | MIT |
| Uvicorn | BSD 3-Clause |
| HTTPX | BSD 3-Clause |
| twilio-python | MIT |
| python-multipart | Apache 2.0 |
| paho-mqtt (only for `sensor/lora_alarm.py`) | EPL 2.0 or BSD 3-Clause |

## The AI model (fetched by `bridge/model.py` or `compose.yaml`, not part of this repository)

| Component | License |
|---|---|
| Qwen3.5 0.8B and 2B by the Qwen team, packed as GGUF by Unsloth | Apache 2.0 |
| llama.cpp | MIT |

## Used by the website (bundled by the build)

| Component | License |
|---|---|
| React, React DOM | MIT |
| three.js | MIT |
| @react-three/fiber | MIT |
| Twilio Voice JavaScript SDK | Apache 2.0 |
| M PLUS Rounded 1c, The M+ FONTS Project Authors, via Fontsource (also in the Android app) | SIL Open Font License 1.1 |

The village, the people, the fire, the drone model and the 96 training pictures in `bridge/views` are original and made by the code in `web/src/scene`. Every person and home in training mode is made up.

"Tello" and "Ryze" are names of their owners. Halo is not affiliated with Ryze Tech, DJI, Google, OpenAI or Twilio.
