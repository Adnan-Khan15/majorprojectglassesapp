# Progress and handoff

**Read this first if you are continuing the project.** It records what has been built, why it was built that way, what is verified and what isn't, and exactly what comes next. Keep it updated at the end of every milestone.

*Last updated: 2026-12-15, v0.8.1 on branch `kshant`: mirrored photos, louder speech, offline Marathi voice, Hindi / Marathi with proximity on, **implemented, awaiting hardware verification** (end of §11). Before that, the same day: Phase 5 (0.8.0), text reading and English / Hindi / Marathi, first tester findings in §11; v0.7.2, hold-to-talk no longer ends at once (**verified on hardware by Tanish**), and ceiling + mic gain are sent on every connection (not confirmed yet, end of §10); Phase 4b on branch `kshant` (app 0.7.1, firmware 0.7.1): a critical prompt is now answered by voice, **implemented, awaiting hardware verification**. Phase 4 proximity mode (0.7.0, 2026-12-14): the same status. Before that: 2026-11-19, the first v0.6.0-test results (v0.6.1); all Phase 3 milestones (M0–M8, plus M3.1) are on branch `phase3`.*

---

## 1. Where things stand

| Item | State |
|---|---|
| Branch | `phase3` (pushed). `main` is still v0.3. Pull request [#1](https://github.com/Adnan-Khan15/majorprojectglassesapp/pull/1) `phase3 → main` is open; **merge after the hardware tests in §6 pass** |
| Test builds | GitHub pre-releases: `v0.4.0-test` (M0–M3) and **`v0.6.0-test`** (M0–M8). Each has the offline **debug** APK + the merged firmware image (flash at `0x0`) |
| AI model | Not in the APK or git. [`gemma-4-E2B-it.litertlm`](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm), 2,588,147,712 bytes, SHA-256 `181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`, imported in the app |
| Tester | The user's friend (another city) has the glasses, a **Samsung Galaxy S24 (Android 17)** and a PC. Amp: VIN 5V, GAIN and SD unconnected. He installs from the release page; results come back as screenshots |
| Verified on hardware | **v0.4.0-test only (M0–M3), 2026-11-18.** Protocol v2 handshake; tap → photo + ToF → spoken sentence with distance; ToF overlap; live ToF; throughput 66.8 KB/s up / 48.5 KB/s down, 0 loss. Test tone audible but very quiet |
| v0.6.0-test results (2026-11-19) | Tester: mic, tones, distance, throughput, tap and hold-to-talk all **work**. Problems: **speech on the glasses is too quiet** (tones are fine) and answers take **~8 s**. v0.6.1 adds speech loudness processing; latency CSV requested to find where the 8 s goes |
| v0.7.2 (Tanish, 2026-12-15) | **Hold-to-talk with the real button: verified on hardware by Tanish** |
| v0.8.0 (Tanish, 2026-12-15) | Photos are **mirrored left-right**, so reading returns garbage. Speech should be about 6 dB louder. Hindi works (speech and answers); **Marathi doesn't speak**, Samsung's engine has no Marathi voice. **With proximity on, Hindi and Marathi answers are ignored or in the wrong language.** v0.8.1 addresses all four |
| Not yet verified | **v0.8.1 (all of it) and the rest of Phase 5 (see §11)**, **Phase 4 proximity mode (all of it, see §10)**, speech loudness fix (v0.6.1), ToF calibration, STT spike, TalkBack pass, R8 release build |
| Phase 4 branch | `kshant` (work for Phase 4 happens here; never pushed to `main`). Hardware tests by Tanish: [`PROXIMITY_TEST_TANISH.md`](PROXIMITY_TEST_TANISH.md) |
| Automated tests | 212 Android unit tests, 39 firmware native tests, 5 Python tests, all passing (2026-12-15, Windows 11, JDK 17). The offline APKs are checked for network permissions by `scripts/check-apk-permissions.sh` (pass) |

**Status words:**
- *Done (host-tested)*: built and covered by tests that run on a computer.
- *Implemented, awaiting hardware verification*: touches the board, speaker, mic, BLE radio or phone GPU, so only [`HARDWARE_TESTS.md`](HARDWARE_TESTS.md) can prove it.

---

## 2. History before Phase 3

| Version | What it did | Hardware status |
|---|---|---|
| v0.1 | BLE link test | Verified 2026-10-02: MTU 515, ~61 ms echo |
| v0.2 | Gemma 4 E2B bundled in a 2.7 GB APK | GPU load 24.6 s; first inference 9.1 s (gallery photo) |
| v0.3 | Button → photo + VL53L1X distance → Gemma → phone speaks | Retested as v0.3.1; one black 3.6 KB image without distance was seen once, **cause unknown** |

Phase 3 was specified in the user's `CLAUDE_CODE_PHASE3_PROMPT.md` (not in the repo). Its five goals:
1. Stop bundling the model.
2. Finish the app UI.
3. Make the glasses' speaker work.
4. Add hold-to-talk voice questions.
5. Switch to a VL53L0X with trustworthy distances.

The plan and deviations are in [`PHASE3_PLAN.md`](PHASE3_PLAN.md).

---

## 3. What Phase 3 built

| Milestone | Commit | One line |
|---|---|---|
| M0 Baseline + instrumentation | `0cf8379` | Latency CSV per interaction, `latency_report.py`, black-image diagnostics, `CLAUDE.md` |
| M1 Model delivery | `89edeb4` | `ModelStore`: import from file / adb drop-in / download; SHA-256; offline + withDownload flavors; APK 2.7 GB → 50 MB |
| M2 Firmware bring-up | `579cd36` | Phase 3 pins, VL53L0X median filter, I2S speaker tones with ceiling, PDM mic meter, serial console, host-tested C core |
| M3 Protocol v2 + throughput spike | `f9e2f88` | COMMAND / EVENT / AUDIO_UP / AUDIO_DOWN, image id + CRC + resend, ToF during transfer, capabilities, throughput test |
| M3.1 Fast photos, warm-up, volume | `4f895d5` | Photo chunks as notifications; Gemma warm-up; volume 100 % of the 50 % ceiling; AppSettings |
| M4 Speaker path | `28752e2` | Phone TTS → 16 kHz IMA ADPCM → credit-paced stream → 2 s PSRAM buffer → I2S; phone fallback |
| M5 Voice pipeline (phone) | `5038899` | Gemma audio questions with the JSON contract, Android STT alternative, AnswerComposer rules, STT spike tools |
| M6 Hold-to-talk | `3d69a3d` | Firmware tap/hold state machine, earcons, mic streaming, barge-in; phone reassembly with gap fill |
| M7 App UI | `041df03` | Setup wizard, Home, History, Settings, Diagnostics (calibration, mic test, throughput, latency, spike) |
| M8 Release hygiene | this commit | `check-apk-permissions.sh`, README rewrite, docs, v0.6.0-test |

### M0: Baseline and instrumentation
- **`metrics/InteractionTimeline` + `LatencyLog`:** one CSV row per interaction (`files/latency/latency.csv`). It records the phone-clock time of each stage:
  - `button_down`, `record_start`, `button_up`, `photo_captured`
  - `image_header`, `image_received`, `audio_received`, `tof_received`
  - `transcript_ready`, `ocr_done`, `first_model_output`, `answer_complete`
  - `tts_ready`, `play_started`

  plus image bytes, KB/s, ToF median/flags/samples/spread, engine, question, answer and error. Board stages include one BLE hop.
- **Model output is streamed** (`sendMessageAsync`), so the first-output time is real. `StreamAccumulator` handles both delta and cumulative chunks.
- **`scripts/latency_report.py`:** p50/p90 per stage pair over successful runs; warns below 10.
- **Firmware diagnostics for the black image** (a workaround, not a fix): reset reason (9 = brownout), capture index, time since camera init, heap/PSRAM, sensor PID. A frame under 8 KB is retaken once and both sizes are logged.

### M1: Model delivery
- **`ai/ModelSpec` + `assets/model-manifest.json`** describe the file. **`ai/ModelStore`** is a state machine: Missing / Importing / Verifying / Ready / Corrupt.
- **Sources:**
  - developer drop-in `getExternalFilesDir("models")`, used in place
  - app storage `files/models`, filled by an **import** (system file picker, no storage permission; checks size and free space; hashes during the copy; temp file + rename) or a **download** (`withDownload` flavor only: HTTP Range resume, Wi-Fi only by default)
- **SHA-256 result cached** by (path, size, mtime).
- **`offline` flavor removes INTERNET / ACCESS_NETWORK_STATE / ACCESS_WIFI_STATE**, which ML Kit merges in. Release builds use R8 with LiteRT-LM keep rules: **50 MB**. The R8 release has **never been run on a phone**; test builds are debug.
- **Without a model, taps still work** with the ML Kit labeller.

### M2: Firmware bring-up
- **Pins** (`include/pins.h`):
  - button GPIO1
  - LED GPIO21 (onboard, **assumed active-LOW**)
  - MAX98357A on I2S1: BCLK 5, LRC 6, DOUT 4
  - PDM mic on I2S0: 42/41
  - VL53L0X on SDA 9 / SCL 7
  - pull-downs on D1, D2, D6
  - no SD card (GPIO7/8/9/21 are SD lines)
- **Modules:** `camera` (PSRAM copy per shot for resend), `tof` (200 ms budget, median of N, async), `speaker`, `mic` (both PDM slots read, the active one picked per recording, DC blocker + gain), `settings` (NVS), `console`.
- **`lib/glasses_core`** (pure C, `pio test -e native`): IMA ADPCM, CRC-32, ToF filter, frame layouts. **Golden ADPCM vectors** come from an independent Python implementation (`scripts/gen_adpcm_vectors.py`); the C and Kotlin codecs both match them.
- **Platform pinned** to `espressif32@7.1.3` (Arduino core 2.0.17, legacy `driver/i2s.h`).

### M3: BLE protocol v2 + throughput spike
- **New characteristics:** COMMAND (0005, write), EVENT (0006, notify), AUDIO_UP (0007, notify) and AUDIO_DOWN (0008, write-no-response). The byte layouts are in `glasses_frames.h` ↔ `Frames.kt`, and both sides' tests assert the same bytes.
- **Image header v2** (16 B, with CRC-32). The phone verifies it and asks for a resend once. v1 headers are still accepted.
- **ToF measured during the transfer**, sent as `TOF_RESULT` per image id. The phone waits for it in parallel with the model.
- **Capabilities handshake** (incl. reset reason), ping, tone, ToF read.
- **Throughput test** both directions, plus a 2M PHY request.

### M3.1: Fast photos, warm-up, volume (from the first hardware results)
- **Photos:** chunks go as **sequence-numbered AUDIO_UP notifications** (stream 5, `IMG_FLAG_NOTIFY`), because indications measured 5.3 KB/s vs 66.8 KB/s for notifications.
  - Opt-in per connection (`PARAM_IMAGE_MODE`, reset on disconnect).
  - A sequence gap fails the photo as resendable; resends always use indications.
  - Settings → Fast photo transfer toggles it, for A/B tests.
- **Gemma warm-up** inference after loading: the first answer was 8.2 s vs 3.3 s for the second.
- **Volume default** 100 % of the 50 % ceiling (the test tone was very quiet at 60 %).
- **`settings/AppSettings`:** every user setting. The app pushes volume / ceiling / hold time / photo mode once per connection.

### M4: Speech on the glasses
- **Phone:** `TtsEngine.synthesize` renders the sentence with offline TTS (prefers an offline en-IN voice) → `Wav` → `Resampler` (windowed-sinc + interpolation) → `SpeechFramer`: 400-sample IMA ADPCM frames, each starting with its encoder state.
- **`GlassesSpeaker`** streams frames on AUDIO_DOWN **within the credits** (`CreditWindow`: cumulative, wrap-safe, never backwards).
- **Board:**
  - decodes into a **2 s PSRAM ring**, **pre-buffers 400 ms** (or starts at END), 10 ms fade-in
  - plays at the volume ceiling
  - silence + `UNDERRUN` on underrun; lost frames are skipped
  - `PLAY_STARTED` / `PLAY_DONE`; `stop()` for barge-in; tones keep priority
- **`SpeechOutput`** replaces `ResultAnnouncer`: speak on glasses / phone / both, with a phone fallback. `play_started` comes from the glasses' event.

### M5: Voice pipeline (phone mic first)
- **`GemmaVision`** starts with an **audio backend (CPU)** if it can: GPU+audio → GPU → CPU+audio → CPU. `audioSupported` tells the app which.
- **`ask()`** sends photo + WAV (or text) + OCR hint and expects the **JSON contract**: `heard`, `target`, `found`, 3×3 `position`, `answer`, `confidence`. `AiAnswer.parse` is lenient on formatting and strict on content; the call is retried once.
- **`SpeechToText`:** Gemma audio (default) or **Android on-device** (`createOnDeviceSpeechRecognizer`, our audio via `EXTRA_AUDIO_SOURCE`, Android 13+, offline).
- **`AnswerComposer`**, the single source of spoken text (fully unit-tested):
  - **every number comes from the ToF**, always "about"
  - rounding: nearest 5 cm under 1 m, 10 cm above; imperial option; calibration (scale + offset)
  - invalid reading or > 1.2 m → "I couldn't get a reliable distance."
  - question mode: a distance only if the target is in the ToF region (centre, or centre column by setting); otherwise a turn-left/right/up/down hint
  - "I can't see X" when not found; "I think…" when unsure
  - distances stated by the model are removed; "safe / clear to cross" claims are replaced with "I can't tell if it's safe."
  - brief = 2 sentences, detailed = 4
- **OCR always runs** in question mode (~0.2 s). With Gemma hearing the audio, the question isn't known before the call, so "read this" detection can't come first.
- **`AssistantSession`:** one pipeline for taps, glasses questions and phone-mic questions. For a phone-mic question the glasses take a photo at release, otherwise the latest photo is used. **Every failure is spoken.** `InteractionRecord` events feed History.
- **STT spike:** record clips, run both engines → `results.csv`; `scripts/wer.py`; [`STT_SPIKE.md`](STT_SPIKE.md).

### M6: Hold-to-talk on the glasses
- **Firmware button state machine:**
  - **Tap:** released before `hold_ms` (default 500) → photo.
  - **Hold:** `HOLD_DETECTED` → rising earcon → waits until the speaker is idle (**never records while playing**) → mic streams ADPCM on stream 1 while held (cap 10 s).
  - **Release:** header-only END frame, `RECORD_STOP`, "thinking" earcon, **photo + ToF at release**.
  - **Barge-in:** a press while speaking stops speech at once.
  - Serial `h` simulates a hold. `CMD_MIC_TEST` streams N s on stream 4.
- **Phone:** `MicStreamAssembler` (lost frames → equal-length silence; END or `RECORD_STOP` closes) and `GlassesMicReceiver`. The board's button / record / capture events are added to the latency timeline. A button press also stops phone speech.

### M7: App UI
- **Setup wizard:**
  - Bluetooth (required), notifications, microphone, AI model, glasses, each with live ✓ and plain instructions
  - The old `PermissionGate`, `MainScreen`, `ModelSection` and `LinkTestCard` were removed.
- **Home:**
  - status chips in words + icon (details: firmware, brownout warning, voice)
  - Describe what's ahead, Hold to ask with phone mic, Try with a photo
  - result card: photo, question, answer, distance quality, Replay / Stop, timing
- **History:** `history/HistoryStore` (JSON + 320 px thumbnail, max 300). The detail view shows transcript, ToF quality, per-stage latency and the raw reply. Export JSON / CSV via the system "save as"; delete.
- **Settings:** every option from the prompt. Changes are pushed to the glasses immediately.
- **Diagnostics:**
  - tones, test sentence, ping
  - **ToF live + calibration walk-through** (least squares; saved)
  - mic meter, mic test + playback
  - throughput, latency export / clear, STT spike, BLE log
- **Accessibility:** `StateAnnouncer` speaks connect / disconnect / AI ready. Haptics, TalkBack labels, live regions, ≥ 48 dp targets, larger type.

### M8: Release hygiene
- **`scripts/check-apk-permissions.sh`** reads the built APK with `aapt2`. PASS on both offline APKs: Bluetooth, notifications, record audio and foreground service only.
- README rewritten; this file; `PHASE3_PLAN.md` status; `CLAUDE.md`.
- Pre-release **v0.6.0-test**.

---

## 4. How one interaction works now

```
TAP  board: BUTTON_DOWN → (release < hold_ms) BUTTON_UP → capture JPEG (id N) → PHOTO_CAPTURED
            → ToF 5 × 200 ms on a background task ‖ header v2 (CRC) + chunks (fast: AUDIO_UP stream 5)
            → TOF_RESULT(N)
     phone: verify CRC (resend once if bad / chunk lost) → OCR + Gemma phrase ‖ await ToF(N)
            → AnswerComposer.composeDescribe → SpeechOutput → TTS → ADPCM → AUDIO_DOWN (credits)
            → board buffers 400 ms → PLAY_STARTED → speaker

HOLD board: BUTTON_DOWN → HOLD_DETECTED → earcon → RECORD_START → mic ADPCM frames (stream 1)
            → release: END + RECORD_STOP + BUTTON_UP → thinking earcon → photo + ToF (MODE_QUESTION)
     phone: MicStreamAssembler → speech check → OCR → Gemma(photo + WAV) → JSON (retry once)
            → AnswerComposer.composeAnswer (ToF only if centred) → SpeechOutput → glasses speaker
```

---

## 5. Decisions and findings

| Topic | Decision / finding | Why |
|---|---|---|
| ToF timing | Measured during the transfer, sent as an event | 5 × 200 ms would add ~1 s per tap. Hardware: the ToF event arrived 49–85 ms after the image |
| Photo transport | Notifications + sequence numbers + CRC, indications only for resends | Measured 66.8 vs 5.3 KB/s (the prompt said to change only on data; this is the data) |
| Audio codec | IMA ADPCM, 16 kHz, 25 ms frames with per-frame state | ~9.6 KB/s incl. headers; 5–7× headroom on the measured link; a lost frame costs only 25 ms |
| Flow control | Cumulative credits from the glasses | A lost credit event can't stall or overflow the buffer |
| Mono on MAX98357A | Same sample on L and R | SD-pin wiring can't change what's heard |
| Loudness | Software ceiling 50 %, volume % of it, warning above 50 % | Speaker protection; GAIN wiring unknown |
| Distance wording | Composer in code, never the model | The prompt's rule: numbers only from the sensor |
| Grid vs boxes | 3×3 grid; "distance region" setting = centre cell or centre column | Small VLMs are more reliable with a grid; a finer region would need boxes (not measured) |
| OCR in questions | Always (≈0.2 s) | The question is only known after Gemma answers in audio mode |
| STT default | Gemma audio, with Android on-device as a switch | No extra size; the spike decides |
| Flavors | Added in M1 (not M8) | Download needs INTERNET; avoids adding then removing it |
| ML Kit permissions | Stripped in the offline manifest | ML Kit merges INTERNET; checked on the built APK |
| Tap timing | Decided at release (M6) | Needed to tell tap from hold; a tap starts up to `hold_ms` later than v0.3 |
| R8 | On for release; test builds are debug | Release never run on a device |
| Arduino core | 2.0.17 pinned | Legacy I2S API used for PDM RX (I2S0) + TX (I2S1) |

**Unknowns that must not be stated as facts:** why 512-byte chunks stalled, and why one black 3.6 KB image appeared.

---

## 6. What to do next

### 6.1 Hardware tests for v0.6.0-test (in this order)
1. **M3.1** (3.1.x): fast photo KB/s vs slow; warm-up; volume and the four tones; **amp wiring answers** (VIN 5V or 3V3, GAIN, SD).
2. **M4** (4.x): test sentence on the glasses, barge-in, underruns at distance, phone fallback, brownout over 2 minutes.
3. **M5** (5.x): phone-mic questions, centre / left / not found / safety / reading, `audio input available` in logcat.
4. **M6** (6.x): tap vs hold, 10 s cap, silence, barge-in, 10 timed questions → `latency_report.py --mode question`.
5. **M7** (7.x): setup wizard, TalkBack, History export, **ToF calibration**.
6. **M2 leftovers**: LED polarity (2.3), mic slot and levels (2.8–2.9).
7. **Evaluations:** `TOF_TEST_PROTOCOL.md` (full accuracy table) and `STT_SPIKE.md` (20+ clips in the user's voice) → decide the default recogniser.

Record phone, Android version and firmware version with every result. Update `HARDWARE_TESTS.md` and §1 of this file.

### 6.2 Open questions for the user
1. ~~MAX98357A wiring~~ **Answered: VIN on 5V; GAIN and SD not connected** (GAIN floating = 9 dB). If speech is still too quiet at volume 100 % / ceiling 50 %: first try ceiling 70 % in the app; only then GAIN → GND (12 dB, +3 dB), keeping the ceiling at 50 %. Never tie SD to GND (that shuts the amp down).
2. Keep the status LED on GPIO21? (Default yes.)
3. ~~Target phone~~: Galaxy S24, Android 17.
4. `offline` as the default release flavor? (Default yes; releases ship offline.)

### 6.3 After the tests
- Fix whatever the tests find, then **merge PR #1**.
- Run the **R8 release** build on the phone and ship it instead of debug (50 MB vs 107 MB).
- **Stretch (only if measured usable):** a closed "find" loop (turn, re-capture). It's limited by the ~3–9 s per AI call.
- If the STT spike rejects both engines: evaluate Vosk small-en / sherpa-onnx whisper-tiny.en via the model manifest.

---

## 7. How to build, test and release

```bash
# Android (JDK 17)
cd android-app && export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew testOfflineDebugUnitTest assembleOfflineDebug    # 64 tests + test APK
./gradlew assembleOfflineRelease assembleWithDownloadRelease
../scripts/check-apk-permissions.sh

# Firmware (pip install platformio)
cd esp32-firmware && pio run && pio test -e native
B=.pio/build/xiao_esp32s3
python ~/.platformio/packages/tool-esptoolpy/esptool.py --chip esp32s3 merge_bin -o firmware-merged.bin \
  --flash_mode keep --flash_freq keep --flash_size keep 0x0 $B/bootloader.bin 0x8000 $B/partitions.bin \
  0xe000 ~/.platformio/packages/framework-arduinoespressif32/tools/partitions/boot_app0.bin 0x10000 $B/firmware.bin

# Python
python3 -m unittest discover -s scripts/tests

# Arduino IDE sketch (generated; never edit by hand)
python3 scripts/make_arduino_sketch.py        # after ANY firmware change
python3 scripts/make_arduino_sketch.py --check
```

**Releases:**
- Push `phase3`, then create a GitHub **pre-release** named after the firmware version (`v0.6.0-test`).
- Attach the offline debug APK and the merged firmware.
- `gh` isn't logged in on the dev Mac; releases were made with the REST API using the keychain git credential.
- The model is always linked from Hugging Face (GitHub's 2 GiB file limit).

**Rules (also in `CLAUDE.md`):**
- Protocol twins change together, with byte tests on both sides.
- A tap must always work.
- Never commit `*.litertlm`, keystores or `local.properties`.
- Delete dead code.
- Hardware-touching work is "implemented, awaiting hardware verification".

---

## 8. Known gaps

- Phase 3 after M3 has **no hardware evidence yet** (see §6.1).
- The R8 release APK has never run on a phone.
- The `withDownload` flavor (in-app download) is untested on a phone and not attached to releases.
- LED polarity (GPIO21 active-LOW) is assumed from Seeed's docs.
- Which PDM slot carries the mic is decided at runtime per recording; the level check at the start of each recording should be confirmed (2.8).
- `StreamAccumulator`'s delta-vs-cumulative handling is untested on a phone; the first-output time in the latency log will show it.
- Hold-to-talk records only **after** the listening beep finishes (~150 ms), so words spoken before it are lost by design.
- The distance region is limited to grid cells (centre or centre column), not a continuous fraction.
- With Gemma audio, the transcript time isn't separable from the answer time (both marked at answer complete).

---

## 9. File map

```
android-app/app/src/main/java/com/smartglasses/app/
  GlassesApp.kt · ai/ (ModelSpec, ModelStore, ModelActions, GemmaVision+Prompts, SceneDescriber, StreamAccumulator,
  AnswerComposer, TofCalibration, MlKitVision) · assistant/ (AssistantSession, StateAnnouncer) · audio/ (ImaAdpcm, Wav,
  Resampler, SpeechFramer+CreditWindow, PcmPlayer) · ble/ (GlassesProtocol, Frames, GlassesBleManager, GlassesLink,
  ImageAssembler, ThroughputTest) · history/HistoryStore · metrics/ (InteractionTimeline, LatencyLog) ·
  service/GlassesService · settings/AppSettings · speech/ (TtsEngine, GlassesSpeaker, SpeechOutput) ·
  voice/ (PhoneMic, SpeechToText+AudioCheck+AndroidOnDeviceStt, GlassesMicReceiver+MicStreamAssembler, SttSpike) ·
  ui/ (MainActivity, AppRoot, SetupWizard, HomeScreen, HistoryScreen, SettingsScreen, DiagnosticsScreen, Components,
  ModelSetupCard, PhoneMicButton, SttSpikeSection, AssistantViewModel, Theme)
android-app/app/src/{offline,withDownload}/   flavor manifests + ModelDownloader
android-app/app/src/test/                     11 test classes + adpcm_golden.json
esp32-firmware/include/                       pins.h, glasses_protocol.h
esp32-firmware/lib/glasses_core/              ima_adpcm, crc32, tof_filter, glasses_frames, proximity, button_seq (C)
esp32-firmware/src/                           main, ble_link, camera, tof, speaker, mic, console, settings, throughput, prox_mode
esp32-firmware/test/test_core/                native tests + adpcm_golden.h
esp32-firmware/arduino/SmartGlasses/           Arduino IDE sketch, GENERATED by scripts/make_arduino_sketch.py
scripts/                                      make_arduino_sketch.py, fetch-model.sh, latency_report.py, gen_adpcm_vectors.py, wer.py,
                                              check-apk-permissions.sh, tests/
docs/                                         PROGRESS.md, PHASE3_PLAN.md, HARDWARE_TESTS.md, TOF_TEST_PROTOCOL.md, STT_SPIKE.md
```

---

## 10. Phase 4: proximity mode (branch `kshant`, app 0.7.1, firmware 0.7.1)

**Status: implemented, awaiting hardware verification.** Nothing below has run on the glasses. The host tests pass; everything that needs the board, speaker, sensor, radio or phone is unverified until Tanish runs [`PROXIMITY_TEST_TANISH.md`](PROXIMITY_TEST_TANISH.md) (same criteria as `HARDWARE_TESTS.md` → Phase 4, P.1–P.23).

### What it does
- **Triple tap** toggles a proximity beeper that runs entirely on the glasses (works with the phone away). **Always off at boot** (battery); the state is not stored, and the app never turns it on by itself.
- **Zones** (defaults, configurable in Settings, stored in NVS on the glasses):
  - > 1200 mm: silent
  - < 1200 mm: slow (1/s)
  - < 700 mm: medium (3/s)
  - < 400 mm: fast (6/s, higher pitch)
  - < 250 mm: critical
- **Critical:** 3 consecutive filtered readings below 250 mm.
  1. Alert siren on the glasses, then `EVT_PROX_ALERT`.
  2. The phone shows a red card, vibrates, announces to TalkBack, and asks "Something very close. Want to know what it is?"
  3. Once the question has finished, the glasses play the Listening earcon and stream the mic for 4 s (2–8 s in Settings). The phone recognises the answer:
     - "yes" (English / Hindi / Marathi words in `YesNoMatcher`), or a tap at any point = SHOW: photo + accurate ToF, described like a tap, also shown on the card
     - "no", silence, nothing recognised or a recogniser failure = IGNORE
     - triple tap = cancel + mode off
     - hold = cancel + question
  4. Next prompt only after the distance is back past 300 mm **and** 10 s since the last prompt.
- **Button map:**
  - single tap = describe, now ~400 ms later (multi-tap window, logged as `decided … ms after release`)
  - hold = question
  - triple tap = proximity on/off
  - single tap during a critical prompt = yes
  - double tap = nothing (0.7.0: ignore)

### How it's built
| Part | Where | Tested by |
|---|---|---|
| Zone logic: median-of-3, 50 mm hysteresis, approach speed over ~250 ms (> 1500 mm/s raises Slow/Medium one zone, never into Critical), debounce, critical latch (leave-zone AND cooldown), prompt phases (question, listen window, answer), sensor-fault counting (earcon at 5 failures, re-init every 10th) | `lib/glasses_core/src/proximity.c` | 17 native tests |
| Button gestures (tap / double / triple / hold, triple decided at the 3rd release) | `lib/glasses_core/src/button_seq.c` | 3 native tests (incl. triple tap, hold and double tap during a prompt) |
| Continuous ranging (33 ms budget), shared I2C lock with the tap's accurate 5 × 200 ms path (continuous paused and restarted around it), re-init | `src/tof.cpp` | hardware only |
| Ranging task, beeps, alert, prompt, console (`beeper`, `live`, `tap`/`tt`/`ttt`, `crit`, `set px…`) | `src/prox_mode.cpp`, `src/main.cpp`, `src/console.cpp` | hardware only |
| Protocol (still v2, capability-flagged): `CMD_PROXIMITY` 0x10, `CMD_PROX_CONFIG` 0x11, `EVT_PROX_STATE` 0x12, `EVT_PROX_ALERT` 0x13, `EVT_TOF_FAULT` 0x14, `EVT_PROX_ZONE` 0x15, `PARAM_TAP_GAP_MS` 7, `FEAT_PROXIMITY` 0x100, CAPS byte 24 = on, `IMG_FLAG_PROXIMITY` 0x10, `MODE_PROXIMITY` 3. 0.7.1: `CMD_PROX_ASKED` 0x12, `CMD_PROX_ANSWER` 0x13, `STREAM_PROX_ANSWER` 6, alert phases 5 (said no) and 6 (no answer), `FEAT_PROX_VOICE` 0x200, and the config's decision byte is now the listen window | `glasses_frames.h` ↔ `Frames.kt` | same byte strings in `test_core.cpp` and `ProximityTest.kt` |
| Phone: state mirror + alert flow | `assistant/ProximityTracker.kt` (pure), `ProximityMonitor.kt` | `ProximityTest.kt` |
| Yes / no keywords (whole words, both scripts, a refusal wins) | `ai/YesNoMatcher.kt` | `YesNoMatcherTest.kt` |
| Wording | `AnswerComposer.CRITICAL_PROMPT`, `proximityToggled`, `criticalAlertText` | `ProximityTest.proximityWording` |
| UI | Home quick switch + CRITICAL card, Settings → Proximity beeper, Diagnostics → Proximity beeper, History "proximity alert" / "proximity show" | manual |

**Compatibility:**
- Old app + new firmware: the extra events are ignored, CAPS byte 24 was reserved, and taps work (~0.4 s later).
- New app + old firmware: no `FEAT_PROXIMITY` flag, so the proximity controls are hidden.
- 0.7.0 with 0.7.1, either way round: the question can only be answered with a tap. Update both.

### Also changed
- **Resends keep their flags:** a resent photo keeps its question/proximity flag. Before this, a resent hold-to-talk photo lost `IMG_FLAG_QUESTION`.
- **`pio run` builds the board only** (`default_envs`). The test-only `native` env could never compile `src/`, and that was already true before this change.

### Decisions
| Topic | Decision | Why |
|---|---|---|
| Approach escalation | Stops at FAST; default 1500 mm/s | Only the real filtered distance may raise a critical prompt; 800 mm/s is below walking speed (user decision) |
| Re-prompt | Leave zone + hysteresis **AND** cooldown | An object that stays close keeps beeping but is never re-prompted (user decision) |
| Boot state | Always off, not stored | Battery; the wearer turns it on deliberately (user decision) |
| Who reports that the question has finished | The phone (`CMD_PROX_ASKED`); the board also waits for its own speaker to be silent | With Speak on = Phone the board can't know. The question contains "what", a yes word, so the mic must not hear it |
| Who decides the prompt | The board; the phone only reports what it heard | One source of truth, and a tap during recognition always wins |
| Beeps during a prompt | Silent from the siren until the mic closes, then they resume while the phone recognises the answer | The mic must not record beeps, but the object is still close |
| Console names | `beeper`, `live` (not `prox…`) | A line starting with `p` is the instant tap key |
| Thresholds over BLE | One atomic `CMD_PROX_CONFIG`, validated on both sides | Separate SET_PARAMs pass through invalid intermediate states |

### Known limits (state these in the report)
The full list is in [`TOF_TEST_PROTOCOL.md`](TOF_TEST_PROTOCOL.md), "Proximity mode":
- the sensor sees a narrow cone (about 25°) straight ahead
- glass, black and shiny surfaces may not be detected
- bright sunlight shortens the range
- low obstacles below the head-mounted sensor (kerbs, steps, chairs) are **not detected**
- silence is not a guarantee that the path is clear

### Not verified (everything that touches hardware)
- Triple-tap reliability.
- Tap latency with the multi-tap window.
- Zone accuracy at 33 ms against a tape measure.
- Flicker at boundaries.
- Alert, spoken yes / no, silence and tap on the glasses; recognition of quiet speech and in noise; that the mic never hears the question.
- How long recognising the answer takes on the phone: not measured. The phone gives up after 10 s (= no answer).
- Beeps pausing around speech and the mic.
- Fault detection and re-init when the sensor is unplugged.
- Beeper without the phone.
- 15 min soak.
- Current draw with the mode on vs off: not measured, and no number is claimed.

### v0.7.2 fixes
**Status:** hold-to-talk is **verified on hardware by Tanish** (2026-12-15). The other fixes below are implemented, awaiting hardware verification.
- **Hold-to-talk ended at once (tester's serial log, 0.7.1).** `pollButton()` read `now`, the hold handler then set `recordStartMs` to a later `millis()`, and `now - recordStartMs` underflowed, so the 10 s cap fired in the same loop. The simulated hold (`h`) skips that code. Fixed with a fresh `millis()` and `elapsed_ms()`, which is 0 when the start is later than `now`.
- **Same pattern elsewhere:** the beeper's re-prompt cooldown (a reading queued before a prompt ended could skip the 10 s) and the downlink throughput test's idle check (the last frame's time is set by the Bluetooth task). Both fixed. The mic, speaker, ToF and prompt-phase timers were checked and can't hit it.
- **Ceiling and mic gain:** both are saved in the app and sent on every connection, so flashing the merged .bin no longer loses them. Mic gain is new in Settings (default 1.0x). The ceiling is now a slider with a maximum of 70 % (default still 50 %): calculated as about 0.8 W into 8 Ω at the amp's 9 dB gain, not measured. A saved 100 % from an older app becomes 70 %.

---

## 11. Phase 5: text reading + preferred language (branch `kshant`, app 0.8.0, firmware 0.8.0)

**Status: implemented, awaiting hardware verification.** Tanish's first 0.8.0 test (2026-12-15) found Hindi working (speech and answers) and three problems, see v0.8.1 at the end of this section. No reading result counts yet, because the photos were mirrored. Plan, the owner's decisions and the original request: [`PHASE5_PLAN.md`](PHASE5_PLAN.md). Tests for Tanish: [`READING_TEST_TANISH.md`](READING_TEST_TANISH.md) (`HARDWARE_TESTS.md` R.1-R.12).

### What it does
- **Tap:** OCR runs first. Medicine label -> package, name, strength, form, expiry. Prescription -> doctor, date, medicines with schedules. Letter, bill, page -> what it is and the first lines. Otherwise the normal description. No new gestures.
- **Hold:** read / read all / what medicine / expiry / dose / change language, in English, Hindi and Marathi. Other questions go to Gemma as before.
- **High-res photo:** always for medicines and prescriptions, and when print is too small or uncertain. "Reading…" is spoken, then one photo (UXGA, falling back to SXGA).
- **Language:** English / Hindi / Marathi for phrases, speech recognition, voice and Gemma. Asked on the glasses at the first connection; also in the setup wizard, Settings and by voice.

### How it's built
| Part | Where | Tested by |
|---|---|---|
| Every fixed phrase, three languages side by side | `lang/Phrases.kt`; review list [`PHRASES_REVIEW.md`](PHRASES_REVIEW.md) (generated) | `PhrasesTest` |
| Which language each part can really use (voice, recognition, Gemma) | `lang/Languages.kt` | hardware only |
| Language question | `assistant/LanguageMenu.kt` (`LanguageDialog` is pure), firmware `menu_mode.c` | `LanguageTest`, native tests |
| Two recognisers, merge, reading order | `reading/OcrEngine.kt`, `OcrPage.kt` | `OcrPageTest` (pure part) |
| Page kind, framing advice | `reading/TextClassifier.kt` | `OcrPageTest` |
| Medicine fields, dates, number guard | `reading/MedicineParser.kt`, `Numbers.kt` | `MedicineTest` (incl. 4000 random labels) |
| Prescriptions and the fixed dosage table | `reading/PrescriptionParser.kt` | `PrescriptionTest` |
| What is spoken from print | `reading/ReadingComposer.kt` (pure), `Reader.kt` (photo, high-res, Gemma's two small jobs) | the tests above |
| Spoken requests | `reading/ReadIntent.kt` | `IntentTest` |
| Transcript and Gemma in parallel, who answers | `assistant/QuestionRouter.kt` | `QuestionRouterTest` |
| Dosing content in Gemma's answers | `reading/DosingText.kt`, `SpokenGuard.modelAnswer` | `DosingGuardTest` |
| High-res capture | firmware `camera.cpp`, `jpeg_size.c` | size reader: native; the rest hardware only |
| Protocol (still v2, capability-flagged): `CMD_CAPTURE_HIRES` 0x14, `CMD_MENU` 0x15, `CMD_MENU_LISTEN` 0x16, `EVT_MENU` 0x16, `STREAM_MENU` 7, `MODE_HIRES` 4, `IMG_FLAG_HIRES` 0x20, `FEAT_HIRES` 0x400, `FEAT_MENU` 0x800 | `glasses_frames.h` and `Frames.kt` | `test_core.cpp`, `FramesTest` |

### Safety rules for medicines
- A number, unit or date is only spoken if it is literally in the OCR text (`SpokenGuard`), checked again in the composer whatever the parser or the model said.
- The guard can't notice a misread (2.5 read as 25). So both recognisers must agree on a strength, schedule or direction ("Strict dose check", on by default). Every comparison is in Diagnostics and History.
- Strengths are all or nothing: if one stays doubtful, none is spoken.
- Look-alikes are corrected only for O/0 and l, I, |/1 and only inside a number. S/5 and B/8 never.
- Dose questions never reach the wearer from Gemma, even if Gemma is first. **Every answer and description from Gemma passes `SpokenGuard.modelAnswer` before it is spoken**: if it contains dosing content in any of the three languages (`DosingText`: an amount with a medicine unit, "times a day", "every N hours", "take N", dose words; digits and number words), the wearer hears "I can't give dosing advice. Hold and say 'read this'…" in their own language instead. With a medicine in view any number that isn't printed on it sends the question to the reader.
- Gemma contributes only the package's colour and kind (from a fixed word list) and a missing name or form that is letter for letter in the OCR text.
- The "never say it's safe" and "no distances from the model" rules now also cover Hindi and Marathi.

### Known limits
- Thresholds in `ReadingLimits` (print size, confidence, sharpness) are starting values, not tuned on real photos.
- Printed text only. Handwriting is recognised by low confidence, which is a guess.
- Both recognisers could make the same mistake; then a wrong strength would be spoken.
- The dosing check on Gemma's answers is a word pattern. It is strict on purpose, so it also refuses harmless answers that name an amount ("a 500 ml bottle", "a 500 g packet", "one tablet on the table"). Advice worded without any amount, frequency or dose word ("yes, that's fine") can still pass.
- Ordinary questions don't wait for the transcript. If Gemma answers first and mishears a dose question, the check above stops a dose, but the wearer isn't sent to the label automatically.
- A button press during a photo transfer may be missed; a high-res transfer is longer than a VGA one.
- Offline Hindi / Marathi recognition and voices depend on the phone; the app checks at run time.
- The Hindi and Marathi wording has not been checked by a native speaker.

### v0.8.1 fixes (implemented, awaiting hardware verification)
**Mirrored photos**
- The firmware set vflip 1 and hmirror 1 on every sensor since v0.3. In the camera driver the OV3660's native image is flipped vertically compared with the OV2640's, so on an OV3660 that setting gives a mirrored image (the phone's 90° turn makes it left-right). An OV2640 only gets turned.
- **The tester's sensor model isn't confirmed.** That it is an OV3660 is an inference from the symptom and the driver source. The `[CAM] sensor …` boot line settles it. *Update 2026-12-17: the tester reports the camera is an OV3660; the boot line has not been seen yet.*
- The driver source shows that neither sensor loses the flips when the size changes, and nothing re-initialises it, so the high-res code is not the cause. If the inference is right, photos were mirrored in older versions too, and left / right in earlier answers was swapped.
- Now `camera_flip.h` has one setting per model (OV3660: 0, 1; OV2640: 1, 1), and `setSize()` sets it again after every size change. The phone only turns the photo. An OV5640 is untested.
- Serial `cam` prints model, size and the flips read back from the sensor; `cam <vflip> <hmirror>` tries another setting until the next restart.

**Louder speech** (Settings → Speech loudness: normal / loud / extra loud, default loud; replaces the "Boost" switch; the firmware gain is unchanged)
- Ceiling 50 % → 70 % is +2.9 dB (20·log10(70/50)).
- "Normal" is the processing used until 0.8.0. Loud and extra loud compress more and add a look-ahead limiter. The peaks stay within full scale, so the ceiling still applies.

| Level | Average gain over normal | Average power at 70 % ceiling | Loudest half second |
|---|---|---|---|
| Normal | 0 dB | 0.08-0.10 W | 0.19 W |
| Loud | +4.5 dB | 0.21-0.30 W | 0.52 W |
| Extra loud | +5.8 dB | 0.28-0.41 W | 0.65 W |

- Measured by `SpeechLoudnessTest` on synthetic speech-like audio made from four sentences in three languages, not on the phone's voices. Power is calculated for 8 Ω and 9 dB amp gain from the datasheet, not measured.

**Offline Marathi voice**
- `speech/VoiceChooser` picks an offline voice per language: from the default engine if it has one, else from Google's engine if that is installed. Network voices and voices that aren't downloaded count as missing, also when the phone is online.
- `TtsEngine` runs Google's engine next to the default one only when a language needs it. A sentence whose parts need both is spoken part after part.
- No voice: steps and a button to the Text-to-speech settings in the app, English speech as before. The steps also say that commands work in English if the phone can't recognise the language offline.
- Diagnostics shows engine, offline voice and on-device recognition for each language.

**Hindi and Marathi with proximity on**
- **Yes / no was always taken down in English.** With the default recogniser (Gemma) the answer to a critical prompt was transcribed with the instruction "in English", whatever the language, so "हाँ" or "हो" could come back as something that isn't a yes: "ignored, no answer". Now the phone's own recogniser goes first, in the chosen language and then in English; Gemma is the backup and is told the language (`YesNoRecogniser`).
- **An answer cut off by a spoken "yes" blocked the glasses' speaker.** The new photo cancels the answer that is playing, but the glasses were never told the stream had ended. They waited for the rest (no beeps, no alerts), and when the next answer started, the old stream's "stopped" message was taken for the new one's, which moved that answer to the phone. A cancelled stream is now closed, messages from an older stream are ignored, and streams go out one at a time.
- **Two sentences waiting for a prompt** started together when it ended and broke each other. Fixed by the same change.
- Other speech is now held until the prompt is settled, not only until the mic closes: before, an answer could start and be cut off by the "yes" a moment later.
- "Change language" that was cut short by an alert kept the old language without a word. It now says which language stays.
- Checked and not the cause: `hold()` does get released; no code forces English or en-IN on normal questions; the check that falls back to English doesn't depend on proximity; the prompt's question was already in the chosen language. In 0.8.0 there was only one voice engine, so engines couldn't stop each other. Speaking on the phone could throw out a sentence still being rendered, so it is now rendered again.
- **What isn't proven:** the first two were reproduced in tests or read from the code, not seen in a log from the tester's phone. An answer in the wrong *language* on a normal tap or question could not be reproduced. If it happens again, History and the latency log show whether the AI's Hindi was rejected (`lang_fallback`).
- Tests: `ProximityLanguageTest` (a board that behaves like `speaker.cpp`), `ProximityTest`.

## 12. Battery level (branch `tanish`, app 0.9.0, firmware 0.9.0)

**Status: implemented, awaiting hardware verification.** Nothing below has been measured on the glasses.

### What it does
- When the glasses connect, one sentence: "Glasses connected. Battery 76 percent." (Settings → Announce status; with it off, only a low battery is said.)
- When the battery drops below 10 %: "Battery low, N percent. Please charge the glasses." once, on the glasses' speaker (or the phone, per Speak on). It is said again only after the battery has gone back above 13 % and dropped again.
- Home's Glasses chip shows "Connected · battery N %" (amber when low); its details show %, volts and when it was last updated. The glasses report every 5 minutes; these updates are never spoken.

### How it's built
| What | Where | Tests |
|---|---|---|
| Wiring: Bat+ → 100 kΩ → D2 (GPIO3) → 100 kΩ → GND; D2 removed from the unused-pin pull-downs | `pins.h` | |
| Percent (Li-Po curve, 4.20 V = 100 %, 3.69 V = 10 %, 3.27 V = 0 %, 5 % steps, interpolated), EMA smoothing, low latch 10 % / 13 %, report bytes; implausible readings (< 2.5 V or > 4.5 V at the battery) = unknown | `lib/glasses_core/src/battery.c` | `test_core.cpp` (3 tests) |
| Measuring: 16 `analogReadMilliVolts` (first discarded), 11 dB attenuation, every 30 s, skipped while the speaker plays or the mic records; report every 5 min while connected, at once when it becomes low, and on request | `src/battery_adc.cpp` | |
| Protocol (still v2, capability-flagged): `CMD_BATTERY_READ` 0x17, `EVT_BATTERY` 0x17 (u16 mV, u8 %, u8 flags: 1 = low, 2 = unknown), `FEAT_BATTERY` 0x1000 | `glasses_frames.h` and `Frames.kt` | `test_core.cpp`, `FramesTest` |
| What is spoken | `assistant/BatteryTracker` (pure) | `BatteryTrackerTest` |
| Asking once per connection, the connect sentence (waits up to 4 s for the capabilities and 3 s for the reading), the warning, the Home chip | `assistant/BatteryMonitor`, `StateAnnouncer` (now only "disconnected" and "AI ready"), `HomeScreen` | |
| Wording in three languages: `BATTERY`, `BATTERY_LOW` | `lang/Phrases.kt`, `docs/PHRASES_REVIEW.md` | `PhrasesTest` |
| Serial `bat`: pin mV, battery mV, smoothed mV, %, flags | `src/console.cpp` | |

### Known limits
- The curve is a typical Li-Po resting curve, not measured on this cell. Under load (speaker, camera, radio) the voltage sags, so the percentage can read low while busy; that is why readings are skipped while the speaker or mic is active and smoothed.
- The ESP32-S3 ADC is not exact. The divider's 50 kΩ source impedance may add error. Check `bat` against a multimeter (test 9.0.1); if it is consistently off, a fixed correction can be added.
- While on USB the battery is charging, so the level reads higher than at rest.
- 0.8.x firmware has no `FEAT_BATTERY`: the app then says only "Glasses connected." as before.
- The Hindi and Marathi wording has not been checked by a native speaker.

### App UI: Neo-Tokyo night HUD (2026-12-17)
The tester asked for a "modern and futuristic neo tokyo cyberpunk" look, UI only. All of it is visual:
one dark scheme (night ground, neon cyan primary, pink accents), Chakra Petch (bundled, SIL OFL) for titles,
labels and buttons, chamfered HUD panels with corner brackets for every section, chip and button, a press
scale on the main actions, and a Marathi / Hindi tag beside each screen title (hidden from TalkBack).
No text, content description, role or behaviour changed (checked by diffing every string literal in `ui/`).
Design record: `DESIGN.md`; product facts: `PRODUCT.md`. Checked on the Samsung (screenshots of Home,
History, Settings, Diagnostics); 222/222 unit tests, lint 0 errors. The end-to-end smoke run against the
restyled app is still to do (the phone was in use).

### v0.9.1: charging, robustness (implemented, awaiting hardware verification)
**What the tester saw (2026-12-17, app log):** 31 % (3774 mV) on connecting, then 78 % (4005 mV) at the next report, right after the charger went in; then 95 % (4151 mV), 93 % (4136 mV), 91 % (4120 mV) at 5-minute steps.
- The 78 % was the charger's voltage read through the resting-voltage curve. On a charger the cell's terminal voltage is lifted by the charge current, so the curve says nothing; that is a fault in 0.9.0's design, not in the measurement.
- **Fix:** the board tells charging two ways: a computer on USB (`HWCDC::isPlugged()`, start-of-frame packets), and a jump of 60 mV or more between two readings that a second reading 5 s later confirms (a load sag recovers; a charger doesn't). A wall charger sends no USB packets, so the jump is the only sign there. While charging: `BAT_FLAG_CHARGING` (0x04), no percent, the app shows "Connected · charging", the connect sentence says "Battery charging.", no low warning. Unplugged: a confirmed jump down, or 40 mV below the charging peak (a full cell drops only a little), and the smoothing starts again from the new reading. Charger in / out is reported at once (app only, nothing spoken).
- **Not explained:** the falling 4151 → 4120 mV after the charge. If the charger was unplugged at about 20:13, the cell stayed far above the 3.77 V it had before a 10-minute charge; that could be the voltage settling after charging (it can take a long time), but it is not measured. Test 9.1.3 measures it with a multimeter.
- Limits: booted already on a wall charger, the board can't tell (no jump) until it is unplugged; the first minutes after unplugging read high while the voltage settles.
- Also: the advertisement had no room for the service UUID next to the name (NimBLE printed `Cannot add UUID`, and moved it to the scan response); now the UUID is advertised and the name is in the scan response. The app logs the capabilities once per connection, not once per setting it pushes (6 times).
- `scripts/e2e_smoke.py`: end-to-end smoke test over serial + adb (see HARDWARE_TESTS.md).
- Tests: `test_core.cpp` (charger case from the tester's numbers, load sag, full-cell unplug, USB host, report bytes), `FramesTest`, `BatteryTrackerTest`.

### Hardware run, 2026-12-17 evening (firmware 0.9.1 + diagnostics, app 0.9.1, Galaxy S24, tester present)
Evidence: `e2e-results/` (not committed), phone logcat and serial output. Measured, not inferred, unless marked.

**Passed on the glasses (on battery):** connect + battery on connect + connect sentence on the glasses; taps (photo ~0.3-0.4 s transfer, distance 5/5 valid, answer in Marathi, spoken on the glasses without underruns, 10-14 s from tap to end of speech); double tap does nothing; hold-to-talk asked in Marathi ("हे काय आहे" heard) with the phone's microphone permission **not** granted; triple tap on / off; critical prompt answered "हो" -> YES -> photo + description with distance; Bluetooth reconnects in ~8 s (twice); no crash, no TTS failure, no underrun.

**Found and fixed in this round:**
- **Marathi answers redone in English** whenever the photo had English print: the model quoted it (as it should), and `OutputLanguage` counted the quote's Latin letters against the language. Quoted text no longer counts (`LanguageTest.quotedPrintDoesNotCountAgainstTheLanguage`, the tester's sentence). Seen fixed on the phone: 4 of 4 such descriptions stayed in Marathi.
- **False "charging" on battery, then 13 % instead of ~31 %** (21:08, after a hold-to-talk): 0.9.1 measured jumps from the last reading, so a reading taken under camera / radio load (accepted because it was under 60 mV) made the recovery look like a charger; the "unplugged" rule then took one sagging reading as the level. Now jumps are measured from the smoothed level, a charger needs 100 mV (the real ones jumped 230-300 mV today), and the unplug-from-full rule is confirmed by a second reading (`test_battery_load_sags_never_fake_a_charger_or_a_level`).
- Smoke test: phone-only mode; the proximity switch is found again after a critical card moves it, and a prompt is settled before switching off.

**Found, not fixed (needs a decision or more evidence):**
- **Distance sensor blind on USB / charger power.** Every reading on the laptop's USB and on a wall charger: no target (`tofraw`: range status 4 "MSRC no target" / 6 "range phase check", signal 0-2 Mcps, "ambient" ~6 Mcps that did not change with a hand at 15 cm or a finger on the windows). On battery the same sensor read 108-891 mm correctly, before and after. Two explanations fit and were **not** told apart: (A) USB / charging power disturbs the sensor (supply noise); (B) the sensor got stuck and only the power-on reset at unplugging (reset reason 1 at 20:57) cleared it. Test 9.1.7. Until then, proximity mode must not be trusted while the glasses are on a charger.
- **Battery reads high right after charging:** 78 % (4006 mV) just after unplugging at 20:57, 31 % (3775 mV) 8 minutes later. The voltage settles after charging. After a power-on reset the board can't know it was just charging.
- The model sometimes speaks from its own point of view ("it's in my hand") and once mixed a Hindi word into Marathi ("लिखा आहे"). Not a safety issue; not changed.
- A 4th press right after a triple tap is taken as a new tap (21:09:58: triple tap off, then a photo). Could be a 4th press or contact bounce; not seen in the board's own log.
- New serial command `tofraw [n]`: raw readings with the sensor's own range status (ST names), signal and ambient rates.