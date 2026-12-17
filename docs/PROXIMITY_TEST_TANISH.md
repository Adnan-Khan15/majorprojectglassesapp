# Proximity mode: hardware test sheet (firmware 0.7.2 + app 0.7.2)

> ## New in 0.7.2: test this first
> In 0.7.1 a real button hold stopped recording at once. Install **both** the new firmware and the new app, keep the serial log running, then:
> - [ ] **H1. Hold the real button** (not the serial `h` command), wait for the rising tone, ask "What is in front of me?", release after about 3 seconds. Do it 5 times. Pass: the recording lasts as long as you hold, the question is answered, and the log does **not** say `question hit the 10 s cap`. Write down the `[MIC] stopped after … ms` values.
> - [ ] **H2. Keep holding for more than 10 seconds.** Pass: this time the log does say `question hit the 10 s cap`, about 10 seconds in, and the question is still answered.
> - [ ] **H3. Saved loudness and microphone gain.** In Settings set the loudness ceiling to 60 % and the glasses microphone gain to 1.5x. Restart the glasses and let the app reconnect, then type `caps` in the serial monitor. Pass: `ceiling 60%` and `mic gain 1.5x`.
> - [ ] **H4. Loudness.** Raise the ceiling in steps up to 70 % (the most the app allows) and play the test sentence from Diagnostics. Write down the highest setting that sounds clean. If the sound rattles or the glasses restart, go back down.
>
> If you set a microphone gain over serial before, set it again in the app: the app's value (1.0x unless you change it) now replaces the one on the glasses at every connection.

> ## What to retest for 0.7.1 (skip what you have already done)
> Only the critical alert changed: the glasses now **ask, then listen for "yes" or "no"**. Install **both** the new firmware and the new app, then run only these:
> - [ ] **Tests 7–12** (rewritten for the new flow)
> - [ ] **Tests 18–23** (new: quiet "yes", "yes" in noise, "no", silence, tap while listening, mic must not hear the question)
> - [ ] **Test 15** (phone disconnected: siren only, no question, a tap gives the error sound)
> - [ ] **Quick check that nothing else broke:** one single tap still describes (test 3), one triple tap on and one off (test 2), and the beeping still speeds up as you walk towards a wall (test 5a, no tape measure needed)
>
> Keep the serial log running throughout.

For: whoever has the glasses (Tanish). You don't need to know the code. Work top to bottom, fill in the **Result** column (Pass / Fail) and **Notes**, and send back this file plus the serial log. None of the new 0.7.1 behaviour has been tested on the glasses yet: your results are the first.

**Never measure "by feel" and write a number.** If you can't measure something, write "not measured".

What's new, in one minute:
- **Triple tap** the glasses button (3 quick presses) = proximity beeper on/off. It is **always off** when the glasses start.
- While on, the glasses **beep faster as things get closer**:
  - Silent beyond 1.2 m.
  - Slow from 1.2 m.
  - Medium from 70 cm.
  - Fast and higher-pitched from 40 cm.
- Closer than **25 cm**, a two-tone **siren** plays and you hear "Something very close. Want to know what it is?" Then a short rising tone: the glasses listen for 4 seconds.
  - say **"yes"** (or ok, sure, show, what, describe, haan, ho…) = the glasses take a photo and describe it
  - say **"no"** (or ignore, leave it, nahi, nako…) = ignore
  - silence = ignore
  - **one tap** at any moment = yes (for noisy places)
  - double tap no longer does anything
- **Single tap** still describes, but now answers ~0.4 s later (the glasses wait to see whether a 2nd or 3rd press is coming).
- **Hold** = question, unchanged.

---

## 1. Get the code

```bash
git clone https://github.com/Adnan-Khan15/majorprojectglassesapp.git   # first time only
cd majorprojectglassesapp
git fetch origin
git checkout kshant
git pull origin kshant
git log --oneline -1      # note this commit id in the results below
```

Work only on `kshant`. Don't push anything.

**If you were sent `release_for_tanish_0.7.2.zip`:** you don't need the code. Follow its `FLASH_README.txt`, then skip to the **Check** at the end of section 2.

## 2. Flash the firmware

Plug the XIAO ESP32S3 into the PC with a **data** USB-C cable. If the PC doesn't see it: unplug it, hold the **BOOT** button on the board, plug it back in, then release.

### Option A: PlatformIO (command line)
```bash
pip install platformio
cd esp32-firmware
pio run -t upload            # builds and flashes; picks the port itself
pio device monitor           # serial console, 115200 baud (Ctrl+C to quit)
```
If there are several serial ports, add `--upload-port COM5` to the first command and `--port COM5` to the second (Windows: Device Manager → Ports; macOS/Linux: `/dev/cu.usbmodem…` / `/dev/ttyACM0`). The first build downloads ~500 MB of tools.

### Option B: Arduino IDE 2.x
1. **Install the board package:** Tools → Board → Boards Manager → **esp32 by Espressif Systems**, version **2.0.17** exactly. Version 3.x will not compile.
2. **Install the libraries** (Sketch → Include Library → Manage Libraries):
   - **NimBLE-Arduino** by h2zero, 2.3.0 or newer
   - **VL53L0X** by **Pololu**, 1.3.1 (not the Adafruit one)
3. **Open the sketch:** File → Open → `esp32-firmware/arduino/SmartGlasses/SmartGlasses.ino`.
4. **Tools menu settings:**

   | Setting | Value |
   |---|---|
   | Board | **XIAO_ESP32S3** |
   | Port | the board's COM / ttyACM port |
   | PSRAM | **OPI PSRAM** |
   | USB CDC On Boot | **Enabled** |
   | Flash Size | 8MB |
   | Partition Scheme | Default 4MB with spiffs (or the 8MB default) |
   | Core Debug Level | None or Error |

5. **Upload**, then Tools → Serial Monitor at **115200** baud, line ending **Newline**.

**Check:** the first lines after a reset must include:
- `[SYS] SmartGlasses firmware 0.7.2, protocol v2`
- `[PROX] proximity mode OFF (always off at boot)`

If it says 0.7.1 or older, the old firmware is still on the board.

## 3. Install the app (offline flavour, version 0.7.2)

**Use the APK you were sent** (`SmartGlasses-0.7.2.apk`), or build it yourself:
```bash
cd android-app
./gradlew assembleOfflineDebug        # needs JDK 17 and the Android SDK (platform 35)
# -> app/build/outputs/apk/offline/debug/app-offline-debug.apk
```
**Install it:**
- With a cable: `adb install -r SmartGlasses-0.7.2.apk` (or `app-offline-debug.apk` if you built it)
- Or copy the file to the phone, open it, and allow "Install unknown apps" for your file manager.

**If Android says "App not installed" or "conflicts with an existing package":** the old app was signed on a different computer. Uninstall the old app first. This deletes its settings and the imported AI model (2.6 GB), so you'll have to import the model again from Settings → AI model. Then install the new one.

**Check:** open the app, let it connect, and go to Home → tap the **Glasses** chip. It must say **Firmware 0.7.2**. A **Proximity beeper** switch must appear on Home, and it must be **off**.

## 4. Before you start testing

- Phone: note the model and Android version: ____________________
- App Settings → Speak on: **Glasses**. Volume as you normally use it.
- Keep the serial monitor open the whole time and **save the full log** at the end (copy-paste into a text file).
- Useful serial commands (type them, then press Enter):

  | Command | What it does |
  |---|---|
  | `beeper` / `beeper on` / `beeper off` / `beeper ?` | toggle / on / off / status |
  | `live 30` | prints distance, zone and closing speed 10 times a second for 30 s |
  | `tap`, `tt`, `ttt` | pretend single / double / triple tap (`tap` also answers an alert with yes) |
  | `crit` | pretend something is very close (to test the alert without a wall) |
  | `caps` | versions and settings |

  `p` and `h` at the start of a line act instantly (tap / hold) as before.
- **Tape measure:** measure from the **front of the small distance sensor** on the glasses to the object.
- **For the distance tests, put the glasses on a stand** (books, box) at about head height, sensor pointing straight ahead. Move the object, not the glasses.

## 5. The tests

Commit tested: `__________`  Date: `__________`  Tester: Tanish

| # | Test | How | Pass if | Result | Notes |
|---|---|---|---|---|---|
| 1 | **Boot = off** | Reset the board (unplug/replug). Connect the app | No beeps. Serial `[PROX] proximity mode OFF (always off at boot)`. App switch off. Then: switch it ON, reset the board again → it comes back OFF, and the app does **not** switch it back on | | |
| 2 | **Triple tap on/off** | Triple-tap 10 times (3 quick presses each time), pausing between | **10/10** toggle. On = rising 3-note sound + "Proximity on.". Off = falling sound + "Proximity off." | | toggles: __/10 |
| 3 | **Single tap still describes** | 10 single taps with the beeper off, then 10 with it on | **10/10** each: photo described with a distance. Note one `decided … ms after release` value from serial | | off: __/10, on: __/10, decided after ___ ms |
| 4 | **App switch** | Home switch on/off; Settings → Proximity beeper switch on/off | Glasses play the on/off sound each time; app switch follows | | |
| 5a | **Zones: wall** | Beeper on, `live 60`. Slowly walk a flat wall (or a big board) towards the sensor from 1.5 m. Note the tape distance when the beeping changes | Each change within **±50 mm** of 1200 / 700 / 400 / 250 mm | | 1200: ___ 700: ___ 400: ___ 250: ___ |
| 5b | **Zones: person** | Same, a person walking slowly towards the sensor (note clothing colour) | Same ±50 mm | | 1200: ___ 700: ___ 400: ___ 250: ___ |
| 5c | **Zones: door** | Same, a door (note material) | Same ±50 mm | | 1200: ___ 700: ___ 400: ___ 250: ___ |
| 6 | **No flicker** | Hold the wall still at exactly 700 mm for 30 s, then at 400 mm for 30 s | The beep speed does not change back and forth; no `[PROX] zone` lines in serial during those 30 s | | |
| 7 | **Critical → say "yes"** | Phone connected, quiet room. Bring a wall closer than 25 cm and keep it there. Wait for the question to finish and the short rising tone, then say "yes" in a normal voice | Siren, then "Something very close. Want to know what it is?", then the tone. Phone: red CRITICAL card + vibration. After "yes": description with distance spoken on the glasses **and** shown on the red card. Serial: `listening for yes / no`, `phone heard: YES`, `critical prompt SHOW`. History: a "proximity alert" and a "proximity show" entry | | time from "yes" to the description: ___ s (or "not measured") |
| 8 | **Tap during the question** | Trigger again (move away past 40 cm, wait 10 s, come back). **Tap once while the question is being spoken** | Speech stops at once, then the same photo + description as test 7. No listening tone | | |
| 9 | **Double tap does nothing** | Trigger again, double-tap during the question, then say nothing | The question stops, the listening tone still comes, and it ends as "Ignored (no answer)". Serial `[BTN] double tap: not used`. No photo | | |
| 10 | **No re-prompt spam** | (a) After an ignored prompt (say "no"), keep the wall at < 25 cm for 60 s. (b) Trigger, say "no", step back to ~40 cm and come straight back, within 10 s of the siren. (c) Step back to ~40 cm, wait until 10 s have passed, come back | (a) and (b): **no** new siren, beeping continues. (c): **one** new siren | | |
| 11 | **Triple tap cancels** | (a) Trigger, triple-tap during the question. (b) Beeper on again, trigger, triple-tap **after the listening tone** | Both: card "Cancelled.", beeper **off**, "Proximity off.", no photo | | |
| 12 | **Hold cancels** | (a) Trigger, then press and hold during the question and ask "What is this?" (b) The same **after the listening tone** | Both: prompt cancelled, then the normal question and answer | | |
| 13 | **Beeps pause** | Beeper on at ~50 cm (medium beeps). (a) Tap: listen during the spoken answer. (b) Hold and ask a question. (c) App Diagnostics → Mic test | No beeps while speech plays, while the button is held or recording, or in the mic test recording (play it back). Beeps come back afterwards. Pressing during speech still stops the speech at once | | |
| 14 | **Sensor unplugged** | Beeper on. Unplug the distance sensor's SDA wire (D10) | Within ~1 s: one low "fault" sound, serial `[PROX] !! ToF sensor fault`, app Diagnostics → Proximity beeper shows the fault. Plug it back in: serial `[TOF] re-init OK` and `[PROX] ToF sensor recovered`, beeping works again | | |
| 15 | **Phone disconnected** | Turn the phone's Bluetooth off | Beeper still works by itself; at < 25 cm the siren plays (no spoken prompt); a tap then gives the short error sound; no crash | | |
| 16 | **15 min soak** | Beeper on, phone connected, walk around a room for 15 minutes; a few taps and questions | No restart (`caps` reset reason 1 or 3, not 9/BROWNOUT), no Bluetooth disconnect (app stays "Connected") | | started ___ ended ___ |
| 17 | **Current draw** | USB power meter between the power source and the board, phone connected, standing still. Read the mA: beeper off; beeper on facing open space (silent); beeper on at ~50 cm (beeping) | Just report the numbers | | off ___ mA, on/silent ___ mA, on/beeping ___ mA (or "not measured") |
| 18 | **Quiet "yes"** | Trigger 5 times (40 cm and 10 s between). After the tone say "yes" **quietly**, as you would in a library | Report how many of 5 gave the description. For each miss, copy what the app heard (see below the table) | | quiet yes: __/5 |
| 19 | **"Yes" with background noise** | Play a TV or a traffic video at normal loudness about 2 m away. (a) Trigger 5 times and say "yes" normally. (b) Trigger 3 times and say **nothing** | (a) Report how many of 5 worked. (b) Should end "Ignored (no answer)"; report every time the noise alone started a photo, and what was heard | | (a) __/5, (b) false yes: __/3. Noise: ____ |
| 20 | **Say "no"** | Trigger, say "no" after the tone. Then once each with "nahi", "nako" and "leave it" | Card "Ignored (said no)"; serial `phone heard: NO` and `IGNORED (said no)`; no photo; beeping continues | | no __, nahi __, nako __, leave it __ |
| 21 | **Stay silent** | Trigger, say nothing. Then App Settings → Proximity beeper → "After an alert, listen for yes / no for" = 8 s, and trigger again. Put it back to 4 s | Both: card "Ignored (no answer)"; no photo. **No beeps** from the siren until the mic closes, then beeping returns. Serial shows `listening for yes / no (4 s)`, then `(8 s)` | | |
| 22 | **Tap during the listening window** | Trigger, wait for the tone, then tap once without speaking | Photo + description, like test 7 | | |
| 23 | **The mic must not hear the question** | Quiet room, glasses volume at 100 %. Trigger 5 times and say **nothing**. Then set Speak on: **Phone**, hold the phone next to the glasses at full volume, and do 3 more. Set it back to **Glasses** | Every time: "Ignored (no answer)" and **no photo**. The tone comes only after the question has completely finished. Any photo, or any of the question's words in what was heard, is a **fail**: copy the text | | glasses: __/5 ok, phone: __/3 ok |

**What did the app hear?** Open History → the "proximity alert" entry → **Heard**. Or look in Diagnostics → Bluetooth log for lines like `Proximity: heard "yes" -> YES`. `UNKNOWN` means silence or no yes/no word.

## 6. What to send back

1. This file with the Result and Notes columns filled in.
2. **The serial log**, the whole session. If it's too long, at least every line containing:
   - `[PROX]`: mode on/off, zone changes, critical prompts, `listening`, `phone heard`, faults, `live` output
   - `[MIC]`: frames sent in each listening window
   - `[BTN]`: taps, double/triple taps, holds and the `decided … ms after release` delay
   - `[TOF]`: sensor start/stop, re-init, readings
   - `[CAP]` and `[SYS]` / `[CAPS]`: captures, version, reset reason
3. Screenshots of:
   - the red CRITICAL card during test 7, and after the description arrives
   - Diagnostics → Proximity beeper during test 14
4. History → **Export CSV** at the end.
5. Anything odd, even if it isn't in the table: false alarms, missed obstacles, sounds that are hard to tell apart.
