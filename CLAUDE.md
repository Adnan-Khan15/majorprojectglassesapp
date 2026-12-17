# CLAUDE.md

Smart assistive glasses (BE major project). A Seeed XIAO ESP32S3 Sense on the glasses captures a photo, distance, and (Phase 3) voice. An Android app runs all AI on-device (Gemma 4 E2B via LiteRT-LM, ML Kit OCR) and sends speech back. No cloud.

## Layout
- `android-app/`: Kotlin, Jetpack Compose, Nordic BLE library, minSdk 31, arm64 only.
- `esp32-firmware/`: PlatformIO, Arduino-ESP32 core **2.0.17** (ESP-IDF 4.4, legacy `driver/i2s.h`), NimBLE-Arduino 2.x.
- `scripts/`: model fetch helper, latency report, ADPCM golden-vector generator (`gen_adpcm_vectors.py` writes the vectors both the C and Kotlin tests use). Python tests: `python3 -m unittest discover -s scripts/tests`.
- `docs/`: **`PROGRESS.md` (start here: full handoff, what's built/verified/next)**, `PHASE3_PLAN.md` (plan + milestone status), hardware test protocols.

## Build and test
```bash
# Android (JDK 17)
cd android-app && ./gradlew testOfflineDebugUnitTest assembleOfflineDebug   # flavors: offline (no network), withDownload
scripts/check-apk-permissions.sh   # the offline APKs must have no network permission
# Firmware (needs `pip install platformio`)
cd esp32-firmware && pio run            # build for the board
cd esp32-firmware && pio test -e native # host tests of lib/glasses_core (ADPCM, CRC32, ToF filter, frames, proximity, button gestures, language menu)
```

## Rules for working in this repo
- **Evidence rule.** Anything that touches the board, speaker, mic, BLE radio, or phone GPU is "implemented, awaiting hardware verification" until the user runs the steps in `docs/HARDWARE_TESTS.md`. Never state a measurement that wasn't taken, and never present a guessed root cause as fact (e.g. why 512-byte BLE chunks stalled, or the one-off black 3.6 KB image).
- **The BLE contract has two copies**: `esp32-firmware/include/glasses_protocol.h` and `android-app/.../ble/GlassesProtocol.kt`. Change both together.
- **A tap must keep working** at every commit: button → photo + distance → spoken description.
- **Button map (since firmware 0.7.1):** single tap = describe (decided after the multi-tap window, default 400 ms); hold = question; triple tap = proximity mode on/off (always, even during a prompt); single tap during a critical proximity prompt = yes (SHOW); double tap = nothing. While the language menu is on (0.8.0), 1 / 2 / 3 taps only select a language and hold does nothing. Gestures are classified in `lib/glasses_core/src/button_seq.c` (host-tested).
- **Arduino IDE sketch is generated.** `esp32-firmware/arduino/SmartGlasses/` is written by `scripts/make_arduino_sketch.py` from `src/`, `include/` and `lib/glasses_core/`. Never edit it by hand; after any firmware change re-run the script (`scripts/tests/test_arduino_sketch.py` fails otherwise).
- **The model is never bundled.** `ai/ModelStore` imports/verifies it (manifest: `app/src/main/assets/model-manifest.json`).
- **Never commit** model files (`*.litertlm`), keystores, or `local.properties`.
- One commit per milestone on feature branches; delete dead code rather than keeping two paths.

## Hardware (Phase 3 wiring; single source of truth: `esp32-firmware/include/pins.h`)
| Function | Pin |
|---|---|
| Button | D0 / GPIO1, active HIGH, internal pull-down |
| Status LED | onboard user LED GPIO21 (active LOW; also the microSD CS, so the SD card is never used) |
| Speaker (MAX98357A, I2S1 TX) | BCLK GPIO5 (D4), LRC GPIO6 (D5), DOUT GPIO4 (D3) |
| Mic (onboard PDM, I2S0 RX) | CLK GPIO42, DATA GPIO41 |
| ToF (VL53L0X, I2C) | SDA GPIO9 (D10), SCL GPIO7 (D8) |
| Camera | onboard, pin map in `esp32-firmware/reference/hardware_bringup.ino`; the tester's sensor is an **OV3660** |
| Battery level (ADC) | D2 / GPIO3, Bat+ → 100k → D2 → 100k → GND (×2 divider); no internal pull |

Tester's build (2026-12-17): 3.7 V 300 mAh Li-Po; 8 Ω 1 W speaker; MAX98357A **VIN on 3V3, GAIN on 3V3** (6 dB per the datasheet). Loudness figures in the docs assume 5V / 9 dB, so they overstate this build.

## Battery (0.9.0)
- Percent and the low latch are decided in pure C `lib/glasses_core/src/battery.c` (Li-Po curve, EMA, low below 10 %, cleared at 13 %), host-tested; `src/battery_adc.cpp` measures every 30 s, only while the speaker and mic are idle, and sends `EVT_BATTERY` every 5 min, at once when it becomes low, and on `CMD_BATTERY_READ`.
- **Charging (0.9.1):** a USB host (`HWCDC::isPlugged`) or a confirmed voltage jump means charging: then no percent is reported (`BAT_FLAG_CHARGING`), never "low". A charger's voltage must never be read as a level.
- Phone: `assistant/BatteryTracker` (pure, tested) decides what is spoken: "Glasses connected. Battery N percent." once per connection (with Announce status), and the low warning once per drop (always). Routine reports only update the Home chip; nothing is spoken.

## App look
- Neo-Tokyo night HUD, recorded in `DESIGN.md`: tokens in `ui/Theme.kt`, HUD plate and furniture in `ui/Components.kt`. Use `Section` / `hudPanel()` / `Hud.*` shapes rather than new shapes or colours.
- A restyle never changes wording, content descriptions or order: TalkBack and `scripts/e2e_smoke.py` depend on them.

## Where things live (Phase 3)
- Spoken text is built ONLY in `ai/AnswerComposer` (descriptions, answers, distance + safety rules) and `reading/ReadingComposer` (printed text). All fixed wording is in `lang/Phrases.kt`, in three languages; after changing a phrase run `UPDATE_PHRASES=1 ./gradlew testOfflineDebugUnitTest --tests '*PhrasesTest*'` to rewrite `docs/PHRASES_REVIEW.md`. Never let model output reach speech unfiltered.
- One pipeline: `assistant/AssistantSession` (tap, glasses question, phone-mic question). Speech goes out through `speech/SpeechOutput`.
- Audio on the link: 16 kHz IMA ADPCM, 400-sample frames, encoder state in each 8-byte header; downlink paced by EVT_CREDITS.
- Settings: `settings/AppSettings` (phone) and `src/settings.cpp` (NVS on the board); the phone pushes its values once per connection (`AppSettings.connectCommands`). The ceiling never goes above `AppSettings.MAX_CEILING` (1 W speaker).
- Timeouts on the board: if the start time can be set after `now` was read (a handler, another task), compare with `elapsed_ms()` (`lib/glasses_core/src/elapsed.h`), never `now - start`.

## Proximity mode (Phase 4)
- Board: `src/prox_mode.cpp` (ranging task, beeps, critical prompt, sensor-fault recovery); all decisions in pure C `lib/glasses_core/src/proximity.c` (zones, hysteresis, median filter, approach escalation up to FAST only, critical latch, faults), host-tested. `src/tof.cpp` shares one I2C lock between continuous ranging and a tap's accurate reading.
- **Always OFF at boot**; the on/off state is never stored in NVS (thresholds are). The board is the source of truth: the app mirrors CAPS byte 24 / `EVT_PROX_STATE` and never switches it on by itself.
- Re-prompt rule: after a choice, the next prompt needs the distance past critical + hysteresis **and** the cooldown since the last prompt.
- Audio priority: speech > critical alert > beeps. Beeps pause while speech plays, the button is down, or the mic records, and from a critical siren until its listen window closes.
- **Critical prompt (0.7.1):** siren → phone asks (`AnswerComposer.CRITICAL_PROMPT`) → phone sends `CMD_PROX_ASKED` once the question has finished (glasses or phone speaker) → board waits for a silent speaker, plays Listening, streams `STREAM_PROX_ANSWER` for `listen_s` → phone recognises it (`assistant/YesNoRecogniser`: chosen language, then English, then Gemma; `ai/YesNoMatcher`) → `CMD_PROX_ANSWER` → the **board** decides and reports `EVT_PROX_ALERT`. The question contains a yes word, so the mic must never open while it plays. Other phone speech is held until the prompt is settled (`SpeechOutput.hold`). Speech streams to the glasses go one at a time and are always closed with an END frame, also when cancelled (`GlassesSpeaker`).
- Phone: `assistant/ProximityTracker` (pure, tested) + `ProximityMonitor` (card, vibration, TalkBack, prompt speech, History). Wording in `AnswerComposer`.

## Text reading and language (Phase 5)
- **Nothing about a medicine may be spoken that isn't printed.** `reading/SpokenGuard` checks every number, unit and date against the OCR text, both recognisers must agree on strengths (`strictDoseCheck`), and one doubtful strength silences all of them. Don't loosen this without a test; never correct S/5 or B/8.
- **Dose questions are never answered by Gemma**, even if it finishes first: `assistant/QuestionRouter` (pure, tested). The phone's speech recognition runs in parallel with Gemma; ordinary questions don't wait for it. Everything Gemma says goes through `SpokenGuard.modelAnswer` (`AssistantSession.modelSays`), which replaces dosing content (`reading/DosingText`, three languages) with a fixed phrase; never speak model text around it.
- Dosage shorthand comes from the fixed table `DosageCodes`, no model. Printed text is never translated and is read in the voice of its own script (`Utterance` = parts, one voice each).
- `reading/Reader` runs OCR (Latin + Devanagari), asks for at most ONE high-res photo (`CMD_CAPTURE_HIRES`; always for medicines and prescriptions), then the pure parsers. The camera must always return to VGA, and its size is only changed through `setSize()` in `camera.cpp`, which also sets flip and mirror for the sensor model (`camera_flip.h`). Never fix a mirrored photo on the phone.
- The language is stored on the phone (`AppSettings.language`). `lang/Languages` says what each part can really do; a missing voice or recogniser falls back to English. English commands always work.
- **Offline voices only** (`speech/VoiceChooser`, pure, tested): never a network voice, even when the phone is online. The default engine first; Google's only for languages the default one has no offline voice for.
- Gemma's Hindi / Marathi output is checked (`OutputLanguage`) and redone in English if it's wrong. Safety filters in `AnswerComposer` must cover all three languages.
