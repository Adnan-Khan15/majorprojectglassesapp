# VL53L0X distance test protocol

**Purpose:** measure how accurate and repeatable the glasses' distance reading is, on different surfaces, so the app's spoken distances can be calibrated and their limits stated honestly.

**What the sensor is specified to do** (ST datasheet, default mode): about 50 mm to 1.2 m; accuracy 3–12 % depending on ambient light and target reflectance; a narrow cone straight ahead. Dark or absorbing surfaces may give poor readings or none. This test checks what *our* unit does.

## Setup
- Firmware flashed, serial monitor open at 115200 baud (`pio device monitor`).
- Glasses fixed on a stand (books / clamp) so the sensor faces the target squarely. **Don't hold them by hand.**
- Tape measure from the **front face of the VL53L0X** (not the frame) to the target surface.
- Indoor light, no direct sunlight on the target. Note the lighting in the table.
- Targets:
  - **White card**: A4 paper on cardboard
  - **Dark cloth**: black T-shirt or similar, flat
  - **Shiny**: a mirror-finish or glossy surface (steel tray, glossy book cover), facing the sensor squarely
- Each target must be at least 20 × 20 cm, so it fills the sensor's cone at every distance.

## Procedure (for each target × distance)
1. Place the target at the distance.
2. Type `tof 10` and Enter. The board prints 10 single readings, then a line like:
   `[TOF] over 10 readings: median 362 mm, 10 valid, spread 6 mm, flags 0x01`
3. Copy the 10 readings and the summary into the sheet. Out-of-range readings show as invalid (flags `0x02`), timeouts as `0x04`.

Distances: **100, 200, 300, 500, 800, 1000, 1200 mm**, plus **50 mm** for the white card only.

## Record sheet
Mean error = mean of the valid readings − true distance. Spread = max − min of the valid readings.

| Target | True (mm) | Valid / 10 | Median (mm) | Mean (mm) | Mean error (mm) | Error % | Spread (mm) | Out-of-range | Timeouts | Lighting |
|---|---|---|---|---|---|---|---|---|---|---|
| White card | 50 | | | | | | | | | |
| White card | 100 | | | | | | | | | |
| White card | 200 | | | | | | | | | |
| White card | 300 | | | | | | | | | |
| White card | 500 | | | | | | | | | |
| White card | 800 | | | | | | | | | |
| White card | 1000 | | | | | | | | | |
| White card | 1200 | | | | | | | | | |
| Dark cloth | 100 | | | | | | | | | |
| Dark cloth | 200 | | | | | | | | | |
| Dark cloth | 300 | | | | | | | | | |
| Dark cloth | 500 | | | | | | | | | |
| Dark cloth | 800 | | | | | | | | | |
| Dark cloth | 1000 | | | | | | | | | |
| Dark cloth | 1200 | | | | | | | | | |
| Shiny | 100 | | | | | | | | | |
| Shiny | 200 | | | | | | | | | |
| Shiny | 300 | | | | | | | | | |
| Shiny | 500 | | | | | | | | | |
| Shiny | 800 | | | | | | | | | |
| Shiny | 1000 | | | | | | | | | |
| Shiny | 1200 | | | | | | | | | |

## What to conclude
- **Offset:** if the white-card mean error is roughly constant across distances (e.g. always +12 mm), enter that offset in the app's ToF calibration (Diagnostics → ToF calibration). If it grows with distance, use the two-point calibration (scale + offset).
- **Usable range:** the largest distance where the white card still gives ≥ 8/10 valid readings with error under 10 %. The app says "I couldn't get a reliable distance" beyond about 1.2 m regardless.
- **Surfaces:** note where the dark cloth or the shiny surface stop giving valid readings. These limits go in the project report as stated limitations.

## Camera/ToF alignment (centre region)
The ToF cone covers only a small patch in the middle of the camera's view. To size that patch:
1. Put a small white card (5 × 5 cm) at 50 cm, in the centre of the camera view (check with a capture in the app).
2. Move it sideways in 1 cm steps, running `tof 5` each time, until the reading jumps to the background.
3. Note how far off-centre (in cm) the card could go on each side, and where the card edge sits in the captured photo (as a fraction of image width).
4. Set **Central region** in the app's Settings to about that fraction (default 0.33, the middle third).

| Direction | Card offset where ToF lost it (cm) | Fraction of image width from centre |
|---|---|---|
| Left | | |
| Right | | |
| Up | | |
| Down | | |

## Proximity mode (firmware 0.7.0): what the beeper can and can't do

The beeper uses the same VL53L0X, ranging continuously with a **33 ms** timing budget (about 30 readings a second) instead of the 200 ms budget used for a tap's distance. A shorter budget means noisier readings; the beeper smooths them (median of 3) and uses 50 mm of hysteresis between zones. Whether that is enough is what tests P.5 and P.6 in `HARDWARE_TESTS.md` measure. A tap's spoken distance still uses the accurate path (5 × 200 ms): continuous ranging is paused for it and restarted afterwards.

**Honest limits** (from the datasheet and the sensor's physics; to be confirmed for our unit by the tests above, and stated in the project report):
- **Narrow cone, straight ahead.** The VL53L0X sees roughly a **25° cone** in the direction the head faces. Anything to the side, or a thin object (pole edge, branch) that only partly fills the cone, may be missed or read as farther away.
- **Glass and mirrors:** usually not detected (the light passes through or reflects away), so a glass door can read as "clear".
- **Black, dark or absorbing surfaces** (dark clothing, matte black furniture): weaker returns, shorter range, more "no target" readings.
- **Shiny surfaces at an angle** (polished floor, steel): can reflect the beam away, or give wrong distances.
- **Bright sunlight** (outdoors): infrared background shortens the range and adds noise; expect the 1.2 m zone to fail first.
- **Low obstacles below the head-mounted sensor** (kerbs, steps down, chairs, open drawers, low tables) are outside the cone and are **not detected**. Neither are overhangs above the cone.
- **Range:** about 50 mm to 1.2 m in the default mode. Beyond that, or with no target, the beeper is silent ("clear"), which is **not a guarantee the path is clear**.

The beeper is an aid on top of a cane or guide, not a replacement.

### Proximity zone record sheet (test P.5)
Glasses on a stand at head height; `live 30` running; move the target slowly towards the sensor and note the tape distance (front face of the VL53L0X to the target) at which the zone changes.

| Target | Clear→Slow (want 1200 ± 50) | Slow→Medium (700 ± 50) | Medium→Fast (400 ± 50) | Fast→Critical (250 ± 50) | Lighting | Notes |
|---|---|---|---|---|---|---|
| Wall (painted) | | | | | | |
| Person (clothing colour: ) | | | | | | |
| Door (material: ) | | | | | | |
| Optional: glass door / dark cloth | | | | | | |
