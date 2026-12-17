# Design: Neo-Tokyo night HUD (Android app)

The phone app's look since 2026-12-17 (tester's brief: "modern and futuristic neo tokyo cyberpunk", UI only).
Code: `android-app/.../ui/Theme.kt` (tokens) and `ui/Components.kt` (HUD plate, chips, primary action, titles, backdrop).
Product facts: `PRODUCT.md`.

## Rules
- **Visual layer only.** Wording, content descriptions, live regions, roles and screen order are part of the
  behaviour (TalkBack, `scripts/e2e_smoke.py` taps by text); a restyle never changes them.
- **One dark scheme**, whatever the phone's theme; system bars always use light icons (`MainActivity`).
- **Colour never carries meaning alone:** every status has words and usually an icon.
- **Material 3 controls only**, themed through colour roles, the type scale and shapes. No custom controls.

## Colour
| Token | Value | Use |
|---|---|---|
| `Neon.night` | #07080D | ground, `background`, `surface` |
| `Neon.ink` | #0E121C | panels (`surfaceContainer`) |
| `Neon.inkHigh` | #151B29 | chips, raised (`surfaceContainerHigh`, `surfaceVariant`) |
| `Neon.inkTop` | #1C2436 | highest |
| `Neon.edge` | #2A3550 | hairlines (`outlineVariant`); `outline` #4A5B7D |
| `Neon.cyan` | #00E5FF | `primary`: the main action, selection, section titles |
| `Neon.pink` | #FF2A6D | `secondary`: accents, hold-to-ask pad, title tags, bracket ends |
| `secondaryContainer` | #0F3A44 | selected chips, unfilled slider track (cyan family: "selected" is always cyan) |
| `Neon.text` / `Neon.dim` | #E6F1FF / #93A6C2 | text / secondary text (7:1 on ink) |
| `StatusColors` | ok #2BFF88, busy #FFC400, bad #FF5468 | status; tuned for the dark ground |
| critical alert (open) | #B00020 with white | unchanged: highest salience |

No violet anywhere.

## Type
- **Chakra Petch** (SIL OFL, bundled in `res/font`, licence in `android-app/third_party/chakra-petch/`; the offline
  build can't download fonts) for display, headline, title and label roles, with light tracking.
- **Roboto** (system) for body text; Devanagari and other scripts fall back to the system fonts.
- Sizes stay one step above Material defaults (low-vision helpers); always `sp`.

## Shape: the HUD plate (signature)
`Hud.plate(cut)`: top-end and bottom-start corners chamfered, the other two square. Panels 14 dp, chips 10 dp,
buttons 10 dp, the primary action 18 dp, photos 8 dp; Material `Shapes` use the same plate (4-18 dp).
`Modifier.hudPanel()`: ink fill, 1 dp edge running cyan to pink, and targeting brackets on the two square corners
(cyan top-start, pink bottom-end). Every `Section`, chip, row and pad is one.

## Screen furniture
- `nightGround()`: night ground, pink spill top-right, cyan spill bottom-left, 28 dp cyan grid at 4 % alpha.
- `ScreenTitle(text, tag)`: Chakra Petch headline, a pink Marathi / Hindi tag (Devanagari, no letter spacing,
  hidden from TalkBack and UI automation), and a 56 x 2 dp cyan-to-pink rule.
- Bottom navigation on a 95 % night strip with a cyan-to-pink hairline on top; selected item cyan.

## Motion
- Press feedback: scale 0.97 in 140 ms, ease-out (0.23, 1, 0.32, 1), on the primary action and the hold-to-ask pad.
- Status chips change colour in 220 ms with the same curve.
- Nothing moves on its own. Compose follows the system animator scale, so "Remove animations" switches it off.
- The primary action carries the only glow (cyan shadow, 18 dp), and only while enabled.
