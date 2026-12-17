---
version: 1
slug: "app-src-main-java-com-smartglasses-app-ui-a3a66da6"
primary_target: "android-app/app/src/main/java/com/smartglasses/app/ui"
related_targets: []
---

Scope: every screen of the Android app (setup wizard, Home, History, Settings, Diagnostics, dialogs, bottom navigation). Visual layer only.
Mode: Operate.
Audience and job: a helper/tester checks glasses, AI model, speech and battery status, starts a description, reads the latest result, changes settings, runs diagnostics; TalkBack users hear the same tree as before.
Constraints: no text, contentDescription, behaviour or layout-order changes (the e2e smoke test taps by text); 48 dp targets; AA contrast; offline build, so fonts are bundled; colour never carries meaning alone.

## Direction contract

THESIS: A Neo-Tokyo night HUD over an assistive tool: the screen reads like the glasses' own heads-up overlay seen from outside, with precise neon on deep night instead of the stock Material blue-on-white settings app.

OWN-WORLD: Night ground #07080D with a faint cyan street grid; panels in deep ink #10141F with a 1 dp neon edge and chamfered opposite corners (top-end, bottom-start); neon cyan #00E5FF as the primary, Shinjuku pink #FF2A6D as the second role, sodium yellow #FFC400 for busy, signal green #2BFF88 for OK, alarm red for critical. Chakra Petch for titles, labels and buttons; Roboto stays for body text. A small pink Marathi / Hindi tag (Devanagari, untracked) rides beside each screen title, hidden from TalkBack (the tester replaced the first build's katakana, 2026-12-17).

STORY: The helper opens the app, sees in one glance whether the glasses are linked and charged, whether the model is ready and where speech goes, presses the glowing Describe slab or waits for the glasses' tap, and reads the result panel; settings and diagnostics share the same panels.

FIRST VIEWPORT: Home: screen title "Glasses" with its tag "चष्मा · चश्मा"; the critical-alert panel when present; three status chips as chamfered HUD readouts; proximity switch row; the Describe slab (72 dp, full width, cyan with a soft glow, chamfered) as the primary action; the pink-edged hold-to-ask pad; the gallery button; the Latest result panel. Bottom navigation bar on a night strip with a hairline top edge.

FORM: Native Material 3 controls themed into the world (colour roles, type scale, chamfer shapes); signature move: the chamfered HUD panel with corner brackets, used for every section, chip, button and dialog. seed: none (pinned) "make it modern and futuristic neo tokyo cyberpunk aesthetic", "just make the ui no changes to the functionality".

FINISH: "unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance"
