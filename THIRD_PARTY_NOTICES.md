# Third-party notices

Halo is MIT licensed (see `LICENSE`). It uses the work of others:

## Dashboard

[Lucide React](https://lucide.dev/) 1.96.0 icons are distributed under the [ISC and MIT licenses](web/public/Lucide-LICENSE.txt).
[Geist](https://github.com/vercel/geist-font) via Fontsource Variable 6.0.1 is distributed under the [SIL Open Font License](web/public/Geist-LICENSE.txt).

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
| Twilio Voice JavaScript SDK | Apache 2.0 |
| National Park, The National Park Project Authors, via Fontsource | SIL Open Font License 1.1 |
| M PLUS Rounded 1c, The M+ FONTS Project Authors (only in the Android app) | SIL Open Font License 1.1 |

The four drawings in `web/public/art` were made with an AI image generator. They are illustrations and show no real people or places.

The people, the fire, the drone model and the 96 training pictures in `bridge/views` are made by the code in `web/src/real`. Every person in training mode is made up.

"Tello" and "Ryze" are names of their owners. Halo is not affiliated with Ryze Tech, DJI, Google, OpenAI or Twilio.

## The real places

Buildings, roads, the railway, rivers and canals in `web/public/sites` come from [Overture Maps](https://overturemaps.org) (release 2026-12-16), which contains data from [OpenStreetMap](https://www.openstreetmap.org/copyright), © OpenStreetMap contributors. This derived database is available under the [Open Database License (ODbL) 1.0](https://opendatacommons.org/licenses/odbl/1-0/). `scripts/make-site.py` makes it again from the original.

The colours of the ground, the roofs and the trees come from Sentinel-2 pictures of July 2026. Contains modified Copernicus Sentinel data 2026, processed by ESA and served by Element 84 on AWS.

## Any other place

Places that a visitor picks are made while they wait and are not part of this repository.

| What | From | License |
|---|---|---|
| Buildings, roads, rails, water, land cover and names | [OpenFreeMap](https://openfreemap.org) © [OpenMapTiles](https://www.openmaptiles.org/), data from [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors | ODbL 1.0 (data), CC BY 4.0 (tile schema) |
| Satellite pictures | [EOxCloudless](https://cloudless.eox.at) by EOX IT Services GmbH (contains modified Copernicus Sentinel data 2016) | CC BY 4.0 |
| Names on the map in which one picks a place | Data © OpenStreetMap contributors, rendering © EOX and [MapServer](https://github.com/mapserver/basemaps) | ODbL 1.0 (data) |
| Search | [Photon](https://photon.komoot.io) by komoot, data from OpenStreetMap contributors | ODbL 1.0 (data) |

## Gedung Sate Under Attack

The noise, the roof tiles, the puffs of smoke, the ray-marched clouds, the contact shadows and the film print in `scripts/look/draw.js` and `web/src/real` are adapted from [Gedung Sate Under Attack](https://github.com/novrand/gedung-sate-under-attack) by novrand.

```
MIT License

Copyright (c) 2026 novrand

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
