# Phase 5 plan: text reading + preferred language (v0.8.0)

Branch `kshant` (never `main`). Approved 2026-12-15. Status of everything here: **implemented, awaiting
hardware verification** once coded; nothing in this file is a measurement.
Latency work is out of scope. Commit locally only, after the owner has seen the results; no push until
Tanish has tested.

## The request (condensed from the owner's message)

1. **Gestures: no new ones.** Single tap = photo, OCR runs by itself, then (a) medicine label -> medicine
   summary + short description ("A white medicine box. Paracetamol 500 mg tablets. Expires March 2027."),
   (b) lots of other print -> say what it is, read ~3 lines / ~25 words, then "Hold and say 'read all' for
   the rest.", (c) no meaningful text -> normal description. Hold = the question decides: "read this",
   "what medicine is this", "when does it expire", "how many times a day" (only if printed), "read all",
   "ye kya likha hai", "kya likha hai", "padho", "he kay lihila aahe", "vacha", "sagla vacha". "Read all"
   reads the LAST photo if it is < ~2 min old, otherwise a new one. Other questions -> Gemma as now. Triple
   tap, proximity and the critical prompt are unchanged.
2. **Adaptive photo.** VGA normally; if text is too small / low confidence, ONE high-res photo (UXGA, else
   SXGA, better JPEG quality), OCR again, after a spoken "Reading…". Log size, bytes, transfer time.
3. **OCR.** Devanagari recognizer next to Latin, merged, top-to-bottom / left-to-right; largest-first text
   only as Gemma's hint. ML Kit language-id tags blocks. One framing instruction at a time, in the user's
   language (no text / cut off / too blurry / turn the bottle). Handwriting -> "This looks handwritten. I
   can't read handwriting reliably."
4. **Medicine summary.** Detect label words (EN/HI/MR). Name, strength, form, expiry, printed directions by
   patterns first; Gemma only fills gaps, only from OCR text. Guard: every number, unit and date spoken must be
   in the OCR text; a failing field is dropped and "I couldn't read the <dose/expiry> clearly. Please ask
   someone to check." Never dosing advice. Expiry vs today ("Expires…" / "This expired in…"). Printed text
   is never translated.
4b. **Printed prescriptions.** "A printed prescription", doctor/clinic, date, medicine lines with strength and
   schedule, then the read-all hint. FIXED dosage table only (1-0-1, ½-0-½, OD, BD, TDS, QID, HS, SOS, AC,
   PC, "x 5 days"); unknown codes as printed. Handwritten medicines: say so, never guess. Page cut off ->
   "Hold the paper further away, about an arm's half length."
5. **Language** English (default) / Hindi / Marathi, kept on the phone. First connection with none chosen: the
   glasses ask in all three; listen ~5 s, or 1/2/3 taps; repeat once, then English; confirm in the chosen
   language; taps must not take photos or toggle proximity meanwhile. Also in SetupWizard and Settings. Change
   by voice: "change language" / "भाषा बदलो" / "भाषा बदला". Applies to: all fixed phrases (ONE table, tested
   complete), speech recognition (English keywords always accepted), TTS voice, Gemma output (language-id
   check, redo in English if wrong, per-language toggle "Descriptions in my language (experimental)", default
   ON). Missing voice/recogniser: that part falls back to English with one spoken note, plus helper steps.
   Label text is read in the voice of its own script.
6. **UI.** History "Read" entries with full text; Settings (language, experimental toggle, reading summary,
   voice + recognition status); Diagnostics (raw OCR per recognizer, tags, photo size, timings).
7. **Protocol** copies in sync, versions 0.8.0.
8. **Tests and docs**: unit tests for all of it; 0.8.0 section in HARDWARE_TESTS.md; READING_TEST_TANISH.md.
9. **Finish**: all checks, STOP and show before committing. Then commit locally as "Phase 5: text reading +
   preferred language (implemented, awaiting hardware verification)" and build
   `Desktop\release_for_tanish_0.8.0.zip` (merged .bin named with the commit, separate .bins,
   FLASH_README.txt with SHA256s, test sheet); report zip path, merged SHA256, APK path.

## Findings that shaped the plan

- The safety filter in `AnswerComposer` was English-only, so Hindi/Marathi answers would have bypassed it.
- The number guard cannot catch an OCR misread ("2.5 mg" read as "25 mg"): hence answers 1 and 2 below.
- "How many should I take?" used to go to Gemma.
- Camera frame buffers are sized at init: allocate for the large size, then run at VGA.
- `camera.cpp` kept only 8 bits of the sensor PID (OV3660 is 0x3660).
- Offline Hindi/Marathi recognition on Tanish's phone is unknown; checked at runtime.

## Design

**Firmware.** `CMD_CAPTURE_HIRES` + capability flag; UXGA -> SXGA -> VGA; always returns to VGA; real size read
from the JPEG. `CMD_MENU` (on + timeout / off) + `EVT_MENU` (taps 1-3, or ended): while on, taps only select,
hold is ignored; ends on selection, timeout, disconnect, or a critical alert. New mic stream for the answer.
Decisions in host-tested C.

**Reading.** `OcrEngine` + pure classes `LineOrder`, `TextClassifier`, `FramingAdvisor`, `ReadIntent`,
`MedicineParser`, `PrescriptionParser`, `DosageCodes`, `SpokenGuard`. A tap whose VGA photo shows no text at all
does not ask for high-res; a "read this" question does.

**Languages.** `Phrases.kt` holds every fixed phrase side by side; a review table is generated for the
teammate. Speech is split into parts, one voice each. Safety filter extended to Hindi and Marathi.

**Medicine safety.** O/0 and l/1 normalised only inside something that is already a number; S/5 and B/8 never.
Gemma's short description is dropped if it has any number or unit. Expiry only next to an Exp label; valid to
the end of that month. Codes translated only inside a medicine line; OD on eye medicines is read as printed.

## Owner's answers (2026-12-15)

1. **Always high-res** for medicine and prescriptions.
2. **The two recognizers must agree on a strength**, and every disagreement (both values + confidence) is logged
   to Diagnostics and History; Settings toggle **"Strict dose check"**, default ON. The test sheet records how
   often "couldn't read the dose clearly" happens on clear labels.
3. **Transcript in PARALLEL with Gemma**, not before it. A reading / medicine / dose intent cancels or ignores
   Gemma's answer. Normal questions must not get slower. **Dose questions must never be answered by Gemma,
   even if Gemma finishes first.**

## Order of work

1. Protocol and firmware  2. Phrase table and language plumbing  3. OCR and reading pipeline
4. Medicine and prescription logic  5. Language menu and Gemma language check  6. Screens, docs, test sheet
7. All checks, then STOP.
