# Smart Assistive Glasses

Camera glasses that tell a blind or low-vision wearer what's in front of them, and answer questions about it.

- **Tap** the button on the frame: *"a blue pen with Pentel written on it, about 35 centimetres"*
- **Hold** the button and ask: *"Where are my keys?"* → *"Your keys are on the table in front of you. It's about 45 centimetres away."*
- **Point at print** and tap: medicine labels, prescriptions, letters and bills are read aloud (only what is really printed).
- **Triple tap** for the proximity beeper: the glasses beep faster as something gets closer, and ask *"Something very close. Want to know what it is?"* when it's very close.
- **English, Hindi or Marathi**, for the voice, the spoken questions and the answers.
- **Battery** is announced when the glasses connect, and a warning is spoken when it gets low.

Everything runs on the glasses and an Android phone, **offline**. The AI model lives on the phone, nothing is sent to the cloud, and the offline build of the app has no internet permission at all.

This is a BE major project with two parts:

| Folder | What it is |
|---|---|
| [`android-app/`](android-app) | Android app (Kotlin, Jetpack Compose): Bluetooth link, on-device AI, speech, UI |
| [`esp32-firmware/`](esp32-firmware) | Firmware for the Seeed XIAO ESP32S3 Sense on the glasses (PlatformIO / Arduino) |

**Status:** app and firmware **0.9.1** on the `tanish` branch (newest release [`v0.9.1-tanish.2`](../../releases/tag/v0.9.1-tanish.2)). Run on the real glasses: the link, tap with distance, throughput, hold-to-talk, the critical proximity prompt answered by voice, Marathi answers with distances, and battery and charging reports. Everything else that touches the hardware is **implemented, awaiting hardware verification**: text reading, the full proximity test list, the 0.9.1 battery fixes and the distance sensor on USB power (see [Troubleshooting](#troubleshooting)). Details: [docs/PROGRESS.md](docs/PROGRESS.md).

| Version | What it added |
|---|---|
| 0.6 (Phase 3) | Speech on the glasses' speaker, hold-to-talk with the glasses' mic, fast photo transfer, the four-tab app |
| 0.7 (Phase 4) | Proximity beeper on the glasses (triple tap), critical prompt answered by voice or a tap |
| 0.8 (Phase 5) | Text reading (medicines, prescriptions, documents), English / Hindi / Marathi, high-res photo for print, photos no longer mirrored, louder speech |
| 0.9.0 | Battery level: percent on connect, low warning, Home chip updated every 5 minutes |
| 0.9.1 | Charging detection (no fake level on a charger), no false "charging" after a hold, Hindi / Marathi answers quoting English print accepted, `tofraw` diagnostics, end-to-end smoke test, Neo-Tokyo night look for the app |

---

## How it works

```
 ┌──────────── Glasses (XIAO ESP32S3 Sense) ────────────┐            ┌──────────────── Android phone ────────────────┐
 │ button ─ tap ──► camera JPEG + VL53L0X distance ──────┼─ BLE ────►│ photo (CRC-checked)                            │
 │        └ hold ─► PDM mic → IMA ADPCM (while held) ────┼─ BLE ────►│ question audio                                 │
 │                                                       │            │   ML Kit OCR + Gemma 4 E2B (vision + audio)    │
 │                                                       │            │   → JSON answer → AnswerComposer               │
 │                                                       │            │     (distance from the sensor, safety rules)   │
 │ MAX98357A speaker ◄─ I2S ◄─ ADPCM decode (2 s buffer) ◄─ BLE ◄────┼── Android offline TTS → 16 kHz ADPCM frames   │
 └───────────────────────────────────────────────────────┘            └────────────────────────────────────────────────┘
```

**Why it's split this way:** the ESP32 can't run a vision model, and a phone can't sit on your face. The board captures the photo, distance and voice and plays the answer; the phone does the AI and turns the answer into speech.

**What the wearer hears:**
- **Tap:** the main object straight ahead, plus "about N centimetres" from the distance sensor, which points straight ahead. With no trustworthy reading (nothing in range, over 1.2 m, a dark surface): "I couldn't get a reliable distance."
- **Hold to ask:**
  - A rising beep means "speak now"; release, and two short beeps mean "thinking".
  - The photo is taken **at release**, so it shows where you're now facing.
  - Distances are given **only** for a target in the middle of the view (where the sensor points). Otherwise: "It's on your left. Turn left and ask again for the distance."
  - The app never lets the AI say a path, stairs or a road is safe ("I can't tell if it's safe"). If the target isn't visible it says "I can't see it", and when unsure it says "I think…".
- **Pressing the button while it's talking** stops the speech at once.
- Every failure is spoken, for example "I didn't catch that, please try again", "I couldn't get a photo", or "I'm still starting up, about 20 seconds".
- **Print (0.8):** a tap on a medicine says the name, strength, form and expiry; a prescription gives the doctor, date and medicines with their schedules; a letter or bill says what it is and reads the first lines. Hold and say "read this", "read all", "what medicine", "expiry" or "change language". For print the glasses take one high-res photo ("Reading…").
- **Proximity beeper (0.7):** triple tap switches it on or off (always off when the glasses start). Beeps go slow below 1.2 m, medium below 70 cm, fast below 40 cm. Below 25 cm a siren sounds and the phone asks "Something very close. Want to know what it is?": say yes or tap for a description, say no or stay silent to ignore it.
- **Language (0.8):** asked on the glasses at the first connection, or in the setup wizard, Settings, or by voice. Printed text is never translated; it is read in the voice of its own script.
- **Battery (0.9):** "Glasses connected. Battery 64 percent." when the glasses connect (with Settings → Announce status), or "Battery charging." while on a charger. "Battery low" is always spoken once when the level falls below 10 %. Routine reports every 5 minutes only update the app.

### The button

| Gesture | What it does |
|---|---|
| Single tap | Describe what's ahead (or read the print), with the distance. Decided about 0.4 s after release, so a triple tap can be told apart |
| Hold | Ask a question (the photo is taken at release) |
| Triple tap | Proximity beeper on / off, always, even during a prompt |
| Single tap during a critical prompt | Yes: describe the close object |
| Double tap | Nothing |
| While the language menu is open | 1, 2 or 3 taps choose English, Hindi or Marathi; hold does nothing |

### Safety rules
- Nothing about a medicine is spoken that isn't printed: every number, unit and date is checked against the recognised text, both text recognisers must agree on a strength, and one doubtful strength silences them all.
- Dose questions are never answered by the AI. Any dosing content in the AI's answers is replaced by "I can't give dosing advice…", in all three languages.
- The AI never says a path, stairs or a road is safe, and never gives its own distances: distances only come from the sensor.
- The proximity beeper is a help, not a guarantee: it sees a narrow cone straight ahead and misses low obstacles, glass, and black or shiny surfaces.

---

## Install (tester)

You need: an **Android 12+** phone with Bluetooth (8 GB RAM recommended; tested on a Galaxy S24 / Android 17), about **5.5 GB free** while importing the model, the glasses, and a computer with Chrome or Edge to flash them.

The latest test build is on the [**Releases page**](../../releases): **[`v0.9.1-tanish.2`](../../releases/tag/v0.9.1-tanish.2)** (newest: app with the Neo-Tokyo look) has `SmartGlasses-0.9.1-build2.apk` and `SmartGlasses-0.9.1-build2-firmware.zip` (flashing guide and SHA-256 inside). `v0.9.1-tanish` is the same firmware with the old look; older builds are the `v0.x.x-test` pre-releases.

### 1. App
1. Uninstall any older version of the app (v0.3 bundled the model and takes ~5 GB).
2. Download the **APK** from the release onto the phone and open it. Allow "install from this source"; if Play Protect complains: **More details → Install anyway**.
3. The setup wizard asks for **Nearby devices** (Bluetooth, required), notifications (recommended) and microphone (optional, for asking with the phone's mic).

### 2. AI model (once)
1. On the phone, download **[gemma-4-E2B-it.litertlm](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm)**: 2.59 GB, Google Gemma 4 E2B, Apache 2.0, no account needed. Use Wi-Fi.
2. **Where the file goes:** leave it in **Downloads**. In the app, tap **Import from file** (setup wizard, or Settings → AI model) and pick it.
3. The app copies it into its own storage and checks it (exact size 2,588,147,712 bytes + SHA-256). Wait for **Model installed and verified ✓**, then **AI model: Ready**.
4. Delete the copy in Downloads. Installing a newer APK over the app keeps the model.

Without the model the app still works: taps are described with ML Kit's basic labeller, but questions need Gemma.

<details><summary>Developers: skip the import with adb</summary>

```bash
scripts/fetch-model.sh --push   # download + verify once, then adb push to the app's drop-in folder (used in place)
```
</details>

### 3. Firmware
1. Download the **firmware zip** from the same release and unzip it. It contains `SmartGlasses-0.9.1-merged.bin` (older releases: `smartglasses-firmware-…-merged.bin`).
2. In Chrome or Edge, open **https://espressif.github.io/esptool-js/**.
3. Plug the board in with a USB-C **data** cable (hold **B/BOOT** while plugging in if it isn't detected), then **Connect**.
4. Flash address **`0x0`**, choose the merged file, **Program**, then press **R/RESET**.
5. The merged image resets the board's saved settings; the app sends its own again when it connects. To keep them, flash the four separate files instead (`FLASH_README.txt` in the zip).

**Or with the Arduino IDE:** open [`esp32-firmware/arduino/SmartGlasses/SmartGlasses.ino`](esp32-firmware/arduino/SmartGlasses). Its [README](esp32-firmware/arduino/SmartGlasses/README.md) lists the exact setup: esp32 core **2.0.17**, libraries NimBLE-Arduino + Pololu VL53L0X, board XIAO_ESP32S3, **PSRAM: OPI PSRAM**, USB CDC On Boot: Enabled.

The firmware and the app go together: install both from the same release.

---

## Wiring (Phase 3)

| Part | Pin | Notes |
|---|---|---|
| Push-button | **D0** (GPIO1) to **3V3** | Pressed = HIGH; internal pull-down |
| Status light | onboard **user LED** (GPIO21) | Lit while a photo is captured and sent |
| MAX98357A amp | **BCLK → D4** (GPIO5), **LRC → D5** (GPIO6), **DIN → D3** (GPIO4), **VIN → 5V** (or 3V3, see below), GND → GND | 1 W / 8 Ω speaker on the amp's + and − |
| VL53L0X distance sensor | **SDA → D10** (GPIO9), **SCL → D8** (GPIO7), VIN → 3V3, GND → GND | |
| Battery level (0.9.0) | **Bat+ → 100 kΩ → D2** (GPIO3) **→ 100 kΩ → GND** | Halves the battery voltage for the ADC; draws about 20 µA all the time |
| Microphone | onboard PDM mic (GPIO42/41) | nothing to wire |
| Camera | onboard OV2640/OV3660 (the tester's is an **OV3660**) | mounted turned; the firmware sets flip and mirror for each sensor model (`camera_flip.h`), the phone turns the photo the last 90° |

**The tester's glasses (2026-12-17):** OV3660 camera, 3.7 V 300 mAh Li-Po, battery divider on D2 as above, amp **VIN on 3V3 and GAIN tied to 3V3** (GAIN to VDD = 6 dB in the datasheet, 3 dB less than floating). On battery the XIAO's 5V pin isn't powered, so 3V3 is the supply that works without USB; it is quieter than 5V. The loudness numbers below were worked out for 5V and 9 dB, so on this wiring the speaker gets less than they say (not measured).

- **No microSD card.** GPIO7/8/9 and GPIO21 are also the Sense board's SD-card lines.
- **Loudness** is capped in software at **50 % of full scale** (volume is a % of that ceiling) to protect the speaker. The app's slider stops at **70 %**, calculated as about 0.8 W into 8 Ω with the amp's default 9 dB gain (not measured); with GAIN tied to GND keep it at 50 %. **Settings → Speech loudness** (normal / loud / extra loud, default loud) raises the average level of speech without raising its peaks. The amp's **VIN on 5V** is the loudest; on 3V3 it's much quieter, but 5V has no power on battery alone. The amp's **GAIN** pin sets the boost (floating 9 dB; to GND 12 dB; via 100 kΩ to GND 15 dB).
- **Recommended:** 100 µF across the amp's VIN–GND. Speaker current peaks can dip the supply; the app shows a warning if the glasses last restarted from a brownout.
- Pins are defined in [`include/pins.h`](esp32-firmware/include/pins.h).

---

## Using the app

| Screen | What's there |
|---|---|
| **Home** | Status chips: Glasses (with **battery %**, "low" or "charging"), AI model, Speech (tap one for details: firmware, sensors, battery voltage and age of the reading). **Proximity beeper** switch and the red **CRITICAL** card during a prompt. **Describe what's ahead**, **Hold to ask with phone mic**, **Try with a photo**. The latest result: photo, question, answer, distance quality, **Replay / Stop** |
| **History** | Every interaction with thumbnail, question and answer (also "proximity alert" / "proximity show" and reading results). The detail view shows the photo, transcript, distance reading (median, valid samples, spread, flags), recognised text and dose checks, latency per stage and the raw model reply. **Export JSON / CSV**, delete |
| **Settings** | Language; speak on (glasses / phone / both), volume, loudness ceiling, speech loudness, microphone gain, speech rate, announce status, answer length, units, speech recogniser, strict dose check, hold time, multi-tap window, distance region, fast photo transfer; proximity zones, listen window and cooldown; AI model |
| **Diagnostics** | Test tones, test sentence, ping; live distance and the **calibration walk-through**; proximity zone and sensor faults; text reading of the last photo (both recognisers, dose comparisons); voices and recognition languages found; mic level meter and mic test with playback; Bluetooth throughput; latency log export; speech-recognition spike; Bluetooth log |

Built for TalkBack: labelled controls, polite live regions for status and results, targets ≥ 48 dp, status never shown by colour alone, larger type, haptics on connection changes, and (optional) spoken status ("Glasses connected", "AI ready").

**Look (0.9.1):** a Neo-Tokyo night HUD: dark night background with a faint grid, neon cyan for actions and selection, pink accents, panels with cut corners and corner brackets, the Chakra Petch font for titles and buttons, and a Marathi / Hindi tag beside each screen title (TalkBack doesn't read it). It changes only the look: every label and TalkBack description is unchanged. The design record is [`DESIGN.md`](DESIGN.md).

---

## Bluetooth protocol (v2)

The glasses are a BLE GATT server named `SmartGlasses`, service `6e1a0001-4b7d-4f2a-9c3e-5a1b2c3d4e5f`.

| Characteristic | UUID suffix | Direction | Type | Contents |
|---|---|---|---|---|
| CONTROL | `…0002…` | glasses → phone | indicate | Image header v2 (16 B: version, flags, image id, size, CRC-32, width, height). The 6-byte v1 header from old firmware is still accepted |
| IMAGE_DATA | `…0003…` | glasses → phone | indicate | Photo in ≤ 244 B chunks, each acknowledged (slow path, used for resends) |
| RESULT_TEXT | `…0004…` | phone → glasses | write | The spoken sentence as text (logged on the serial console) |
| COMMAND | `…0005…` | phone → glasses | write | Capture, stop playback, volume, tone, capabilities, ping, resend/abort photo, throughput test, settings, mic monitor/test, distance read, earcon |
| EVENT | `…0006…` | glasses → phone | notify | Button down/up, hold, recording start/stop, photo captured, **distance result**, playback started/done, underrun, **credits**, errors, capabilities, mic level, proximity state / zone / alert / sensor fault (0.7), language menu (0.8), **battery** (0.9.0: mV, %, flags 1 = low, 2 = unknown, 4 = charging (0.9.1); every 5 min, at once when it becomes low or a charger goes in or out, and on `CMD_BATTERY_READ`) |
| AUDIO_UP | `…0007…` | glasses → phone | notify | 8-byte header (stream, flags, sequence, ADPCM state) + data: question audio (stream 1), mic test (4), **fast photo chunks** (5), throughput test (3) |
| AUDIO_DOWN | `…0008…` | phone → glasses | write without response | Spoken answer (stream 2): 25 ms IMA ADPCM frames, sent only within the glasses' credits |

Measured on the first hardware run (Galaxy S24): notifications at 66.8 KB/s up and write-without-response at 48.5 KB/s down, both with no loss. Acknowledged indications ran at only 5.3 KB/s, which is why photos now go as sequence-numbered notifications (with a CRC, and a resend over the slow path if a chunk is lost).

The definitions live in two twins that must change together: [`glasses_protocol.h`](esp32-firmware/include/glasses_protocol.h) + [`glasses_frames.h`](esp32-firmware/lib/glasses_core/src/glasses_frames.h) (board) and [`GlassesProtocol.kt`](android-app/app/src/main/java/com/smartglasses/app/ble/GlassesProtocol.kt) + [`Frames.kt`](android-app/app/src/main/java/com/smartglasses/app/ble/Frames.kt) (app). Tests on both sides check the same byte strings, and the C and Kotlin ADPCM codecs are checked against the same golden vectors.

---

## Build from source

```bash
# App (JDK 17 + Android SDK 35, or Android Studio → open android-app/)
cd android-app
./gradlew testOfflineDebugUnitTest      # unit tests
./gradlew assembleOfflineDebug          # test build (what the releases ship for now)
./gradlew assembleOfflineRelease        # R8-shrunk, ~50 MB (not yet tried on a phone)
./gradlew assembleWithDownloadRelease   # same + optional in-app model download (adds INTERNET)
../scripts/check-apk-permissions.sh     # proves the offline APKs have no network permission

# Firmware (pip install platformio)
cd esp32-firmware
pio run -t upload -t monitor            # build, flash, serial monitor at 115200
pio test -e native                      # host tests: ADPCM, CRC-32, ToF filter, frames, proximity, gestures, language menu, battery
python3 ../scripts/make_arduino_sketch.py   # regenerate the Arduino IDE sketch after ANY firmware change

# Scripts
python3 -m unittest discover -s scripts/tests
scripts/latency_report.py latency.csv [--mode tap|question]   # p50/p90 per stage (Diagnostics → Export)
scripts/wer.py results.csv references.csv                      # speech-recognition spike scoring
python3 scripts/e2e_smoke.py --port /dev/ttyACM0               # end-to-end smoke test: glasses on USB + phone on adb
python3 scripts/e2e_smoke.py --phone-only                       # the same from the phone's buttons (glasses on battery)
```

### Code map

```
android-app/app/src/main/java/com/smartglasses/app/
├── GlassesApp.kt          process-wide wiring: link, model, speech, session, history
├── ai/        ModelStore (import/verify) · GemmaVision (LiteRT-LM, vision + audio) · SceneDescriber
│              AnswerComposer (distance + safety rules) · TofCalibration · MlKitVision
├── assistant/ AssistantSession (the one pipeline) · QuestionRouter · StateAnnouncer · LanguageMenu
│              ProximityTracker + ProximityMonitor · YesNoRecogniser · BatteryMonitor + BatteryTracker
├── audio/     ImaAdpcm · Wav · Resampler · SpeechFramer + CreditWindow · PcmPlayer
├── ble/       GlassesLink · GlassesBleManager · Frames · ImageAssembler · ThroughputTest
├── lang/      Phrases (all fixed wording, 3 languages) · Languages · OutputLanguage
├── reading/   Reader · OcrEngine · TextClassifier · MedicineParser · PrescriptionParser · ReadingComposer
│              SpokenGuard · DosingText · DosageCodes
├── speech/    SpeechOutput (glasses/phone/both) · GlassesSpeaker (credit-paced stream) · TtsEngine · VoiceChooser
├── voice/     PhoneMic · SpeechToText (Android on-device) · GlassesMicReceiver · SttSpike
├── history/   HistoryStore    metrics/ InteractionTimeline · LatencyLog    settings/ AppSettings
└── ui/        Theme + Components (Neo-Tokyo HUD) · AppRoot · SetupWizard · Home · History · Settings · Diagnostics

esp32-firmware/
├── include/   pins.h · glasses_protocol.h
├── lib/glasses_core/  ima_adpcm · crc32 · tof_filter · glasses_frames · proximity · button_seq · menu_mode
│                      · jpeg_size · battery   (pure C, host-tested)
└── src/       main (button gestures, capture) · ble_link · camera · tof · prox_mode · speaker · mic
               · console (serial test commands) · settings (NVS) · throughput · battery_adc
```

### Serial console (115200 baud)

`p` tap · `tt` / `ttt` double / triple tap · `h` 2 s hold-to-talk · `beeper on|off` · `live` (proximity readings) · `crit` (simulated critical prompt) · `big` (one high-res photo) · `cam` (sensor model, photo size, flip / mirror) · `bat` (battery: pin and battery mV, %, flags) · `tofraw 5` (raw distance readings with the sensor's status, signal, ambient light) · `caps` · `tone 1000 500` · `vol 100` · `ceil 50` · `mic 3` (level meter) · `tof 10` · `set hold|tofn|tofb|micgain <v>` · `?`

---

## Testing

- **Automated** (computer only): 222 Android unit tests, 47 firmware native tests and 5 Python tests. They cover the protocol bytes, ADPCM golden vectors, photo reassembly (including lost chunks and CRC), the model store state machine, the answer composer (distance rules, rounding, units, safety wording, centre rule), the JSON contract, the mic stream, history export, calibration, proximity zones and prompts, button gestures, the language menu, medicine and prescription parsing (including 4,000 random labels), the dosing guard, the output-language check, battery percent / low / charging, and the scripts.
- **End-to-end smoke test** ([`scripts/e2e_smoke.py`](scripts/e2e_smoke.py)): drives the real glasses and phone together and reads the phone's logcat (and the glasses' serial log with `--port`). It checks connect and reconnect, the battery report, taps (photo, transfer, distance, answer, speech on the glasses), double and triple tap, the proximity switch, a critical prompt, hold-to-talk, and the health of the whole run: no crash, brownout, underrun, unexpected disconnect, or answer in the wrong language. `--phone-only` uses the app's buttons (glasses on battery). Results go to `e2e-results/<time>/report.md`.
- **On hardware:** [docs/HARDWARE_TESTS.md](docs/HARDWARE_TESTS.md) (per milestone, with expected output, including the 0.9.1 checks 9.1.1–9.1.8), [docs/TOF_TEST_PROTOCOL.md](docs/TOF_TEST_PROTOCOL.md) (distance accuracy), [docs/PROXIMITY_TEST_TANISH.md](docs/PROXIMITY_TEST_TANISH.md), [docs/READING_TEST_TANISH.md](docs/READING_TEST_TANISH.md) and [docs/STT_SPIKE.md](docs/STT_SPIKE.md) (speech recognition).

---

## Troubleshooting

| Symptom | Fix |
|---|---|
| Stuck on "Looking…" | Serial should show `advertising started … ok`. Make sure nothing else (e.g. nRF Connect) is connected to the glasses |
| Speaker very quiet | Settings → volume 100 %. Check the amp's VIN is on **5V** and how GAIN is wired. Try the ceiling at 70 % (Diagnostics tones) and listen for distortion |
| Photos are mirrored or upside down | Serial `cam` shows the sensor and its flips. `cam 0 1` (vflip, hmirror) tries another setting until the next restart; the right one belongs in `camera_flip.h` |
| No Marathi (or Hindi) voice | Install "Speech Services by Google" and download the voice in its settings. The app uses it by itself if the phone's own engine has no offline voice. Diagnostics → Voices and recognition languages shows what was found |
| Glasses restart while speaking | Brownout: lower the ceiling, add 100 µF at the amp, use a stronger supply |
| "I couldn't get a reliable distance" | The VL53L0X reads about 5 cm – 1.2 m, straight ahead, and struggles with dark or shiny surfaces. Diagnostics → live reading |
| "I didn't catch that" | Speak after the rising beep; check Diagnostics → mic level; raise Settings → Glasses microphone gain |
| Questions don't work | They need Gemma: AI model chip must say Ready. If logcat says `audio input NOT available`, set Settings → Speech recogniser → Android on-device |
| "Not enough free storage" on import | Free about 3 GB (plus the download itself) |
| Import says the file is wrong | Re-download; the size must be exactly 2,588,147,712 bytes |
| Photo "didn't arrive complete" | Wait for the reconnect and try again; turn off Settings → Fast photo transfer to compare |
| Battery shows "charging" and no percent | Correct on a charger or USB: a charger's voltage would read too high (0.9.0 jumped from 31 % to 78 %). The level comes back once unplugged; right after charging it reads high for a few minutes while the cell settles |
| Battery: "no plausible reading" | The divider on D2 is missing or loose (Bat+ → 100 kΩ → D2 → 100 kΩ → GND). Serial `bat` shows the pin voltage |
| Distance sensor sees nothing while on USB or a charger | Seen on the tester's glasses (2026-12-17): on USB power the VL53L0X reported no target, on battery it worked (108–891 mm). The cause isn't known yet; serial `tofraw 15` shows the sensor's status, signal and ambient light. Test on battery |
| Hindi / Marathi answer replaced by English | Should be rare since 0.9.1 (quoted English print no longer counts against the language). Logcat `SceneDescriber` says why |
