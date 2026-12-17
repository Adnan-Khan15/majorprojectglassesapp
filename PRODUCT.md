# Product

<!-- impeccable:product-schema 1 -->

> Inferred from the repository (CLAUDE.md, docs/PROGRESS.md, the app and firmware) and the tester's brief on 2026-12-17; no interview round was held. Correct anything that is wrong.

## Platform

android

## Users
- People with low vision or blindness wearing the glasses: they press the glasses' button and listen; they rarely look at the phone, and when they do it is often through TalkBack or at large text sizes.
- A sighted helper or tester (family member, student developer) who sets the app up, changes settings, reads the history and runs diagnostics.

## Product Purpose
Assistive glasses: a tap on the glasses takes a photo and a distance reading, and the phone speaks a short description; a hold asks a spoken question; a proximity beeper warns about close objects; printed text (including medicine labels) is read aloud. All AI runs on the phone, offline. Success is a correct, safe, quickly spoken answer without the user touching the phone.

## Positioning
Everything stays on the phone (Gemma 4 E2B via LiteRT-LM, ML Kit OCR), with no cloud and no network permission in the offline build, paired with a low-cost ESP32-S3 glasses board. Nothing about a medicine is spoken that isn't printed.

## Operating Context
The phone sits in a pocket or on a table while the glasses do the work; the app is opened to connect, check status (glasses, AI model, speech, battery), toggle the proximity beeper, try a gallery photo, read the latest result, review history, change settings and run hardware diagnostics. Used indoors and outdoors, at any light level.

## Capabilities and Constraints
- Four tabs: Home, History, Settings, Diagnostics; a first-run setup wizard.
- All spoken wording lives outside the UI (AnswerComposer, Phrases); UI copy is the helper's, in English.
- Offline APK: no network permission, so no downloadable fonts or remote assets.
- The end-to-end smoke test (scripts/e2e_smoke.py) drives the UI by visible text and content descriptions; those strings are part of the contract.
- Three spoken languages (English, Hindi, Marathi); UI text is English.

## Brand Commitments
- Name: "Glasses" (app label).
- Visual direction pinned by the tester (2026-12-17): "modern and futuristic neo tokyo cyberpunk aesthetic", UI only, no functional changes.

## Evidence on Hand
Real device: Samsung SM-S921B. No photographs, logos or brand assets beyond the app icon (res/drawable/ic_glasses.xml). No testimonials or metrics to show.

## Product Principles
1. The glasses do the work; the phone screen is for status and setup.
2. Meaning is never carried by colour alone: every state has words (and usually an icon).
3. Safety wording is fixed and never loosened for style.
4. Offline, always.

## Accessibility & Inclusion
TalkBack users and low-vision helpers: large type (one step above Material defaults), touch targets of at least 48 dp (primary actions 64-72 dp), live regions for status and results, haptics on connection changes, WCAG AA contrast at minimum.
