// SmartGlasses firmware: button -> camera JPEG + VL53L0X distance -> BLE -> phone,
// which describes it and answers. Protocol: include/glasses_protocol.h and
// lib/glasses_core/src/glasses_frames.h. Pins: include/pins.h.
// Modules: camera, tof, speaker (I2S1), mic (I2S0 PDM), link (BLE), console
// (serial test commands), settings (NVS), throughput (BLE spike), prox_mode (proximity beeper),
// battery_adc (battery level from the divider on D2).
#include <Arduino.h>
#include "battery_adc.h"
#include "button_seq.h"
#include "camera.h"
#include "console.h"
#include "elapsed.h"
#include "glasses_frames.h"
#include "glasses_protocol.h"
#include "ima_adpcm.h"
#include "menu_mode.h"
#include "ble_link.h"
#include "mic.h"
#include "pins.h"
#include "prox_mode.h"
#include "settings.h"
#include "speaker.h"
#include "throughput.h"
#include "tof.h"

static constexpr uint32_t DEBOUNCE_MS = 40;
static constexpr uint32_t TOF_WAIT_MS = 4000;  // after the image; N x 200 ms budget fits easily

static uint32_t pressedAtMs = 0;
static uint8_t lastImageFlags = 0;  // so a resend keeps the question / proximity meaning
// Set by the phone after connecting (PARAM_IMAGE_MODE); old apps never set it, so photos stay on indications.
static volatile bool imageViaNotify = false;

// ============================ Events ============================

static void sendCaps() {
    const Settings& s = settings::get();
    caps_t c = {};
    c.protocol = PROTOCOL_VERSION;
    c.fw_major = FW_MAJOR; c.fw_minor = FW_MINOR; c.fw_patch = FW_PATCH;
    c.features = (camera::ok() ? FEAT_CAMERA : 0) | (tof::ok() ? FEAT_TOF : 0) | (speaker::ok() ? FEAT_SPEAKER : 0) |
                 (mic::ok() ? FEAT_MIC : 0) | (psramFound() ? FEAT_PSRAM : 0) | FEAT_IMG_NOTIFY | (speaker::ok() ? FEAT_SPEECH_STREAM : 0) | (mic::ok() ? FEAT_HOLD_TO_TALK : 0) |
                 FEAT_PROXIMITY | (mic::ok() ? FEAT_PROX_VOICE : 0) | (camera::hiresAvailable() ? FEAT_HIRES : 0) | FEAT_MENU |
                 FEAT_BATTERY;
    c.audio_rate = speaker::SAMPLE_RATE;
    c.samples_per_frame = mic::BLOCK_SAMPLES;
    c.codec = AUDIO_CODEC_ADPCM;
    c.tof_type = tof::ok() ? TOF_TYPE_VL53L0X : TOF_TYPE_NONE;
    c.reset_reason = (uint8_t)esp_reset_reason();
    c.volume = s.volume;
    c.ceiling = s.ceilingPct;
    c.hold_ms = s.holdMs;
    c.ring_frames = speaker::RING_FRAMES;          // phone's initial credit window
    c.prebuffer_frames = speaker::PREBUFFER_FRAMES;
    c.tof_samples = s.tofSamples;
    c.prox_on = prox::on();
    uint8_t b[CAPS_LEN];
    caps_pack(&c, b);
    ble::sendEvent(EVT_CAPS, b, sizeof b);
}

static void sendTof(uint16_t imageId, const tof_result_t& r) {
    uint8_t p[9];
    put_u16(p, imageId);
    put_u16(p + 2, r.median_mm);
    p[4] = r.flags;
    p[5] = r.valid_count;
    p[6] = r.sample_count;
    put_u16(p + 7, r.spread_mm);
    ble::sendEvent(EVT_TOF_RESULT, p, sizeof p);
}

static void sendError(uint8_t code, const char* text) {
    uint8_t p[40];
    p[0] = code;
    size_t n = strnlen(text, sizeof p - 1);
    memcpy(p + 1, text, n);
    ble::sendEvent(EVT_ERROR, p, n + 1);
    Serial.printf("[ERR] %u: %s\n", code, text);
}

// ============================ Capture ============================

/** Photo now, ToF sampled in parallel with the image transfer, then a TOF_RESULT event. */
static void captureAndSend(uint8_t mode) {
    digitalWrite(PIN_LED, LED_ON);
    if (!ble::imagesReady()) {
        Serial.printf("[CAP] not sent: phone not connected/subscribed (connected=%d)\n", ble::connected());
        if (mode == MODE_PROXIMITY) speaker::earcon(speaker::Earcon::Error);  // SHOW needs the phone
        digitalWrite(PIN_LED, LED_OFF);
        return;
    }
    camera::Shot shot;
    if (!camera::capture(shot)) {
        sendError(ERR_CAMERA, "camera capture failed");
        digitalWrite(PIN_LED, LED_OFF);
        return;
    }
    tof::startAsync(settings::get().tofSamples);

    uint8_t p[11];
    put_u16(p, shot.id);
    put_u32(p + 2, shot.len);
    put_u16(p + 6, (uint16_t)min<uint32_t>(shot.takenAtMs - pressedAtMs, 65535));
    put_u16(p + 8, (uint16_t)min<size_t>(shot.firstLen, 65535));
    p[10] = mode;
    ble::sendEvent(EVT_PHOTO_CAPTURED, p, sizeof p);

    uint8_t flags = (mode == MODE_QUESTION ? IMG_FLAG_QUESTION : 0) | (shot.firstLen ? IMG_FLAG_RETRIED : 0) |
                    (mode == MODE_PROXIMITY ? IMG_FLAG_PROXIMITY : 0);
    lastImageFlags = flags;
    bool ok = ble::sendImage(shot, flags, imageViaNotify);

    tof_result_t r;
    tof::waitAsync(r, TOF_WAIT_MS);
    sendTof(shot.id, r);
    Serial.printf("[CAP] image %u %s; ToF %u mm (flags 0x%02x); press -> done %lu ms\n", shot.id, ok ? "sent" : "NOT sent",
                  r.median_mm, r.flags, (unsigned long)(millis() - pressedAtMs));
    if (!ok && ble::connected()) ble::reset();
    digitalWrite(PIN_LED, LED_OFF);
}

/**
 * CMD_CAPTURE_HIRES: one large photo for reading small print. It continues the interaction of the
 * VGA photo before it, so no ToF reading is taken (the phone already has that one).
 */
static void captureHiresAndSend() {
    if (!ble::imagesReady()) return;
    digitalWrite(PIN_LED, LED_ON);
    uint32_t t0 = millis();
    camera::Shot shot;
    if (!camera::captureHires(shot)) {
        sendError(ERR_CAMERA, "no high-res photo");
        digitalWrite(PIN_LED, LED_OFF);
        return;
    }
    uint32_t tookMs = millis() - t0;
    uint8_t p[11];
    put_u16(p, shot.id);
    put_u32(p + 2, shot.len);
    put_u16(p + 6, (uint16_t)min<uint32_t>(tookMs, 65535));
    put_u16(p + 8, 0);
    p[10] = MODE_HIRES;
    ble::sendEvent(EVT_PHOTO_CAPTURED, p, sizeof p);
    lastImageFlags = IMG_FLAG_HIRES;
    uint32_t t1 = millis();
    bool ok = ble::sendImage(shot, IMG_FLAG_HIRES, imageViaNotify);
    Serial.printf("[CAP] high-res image %u %s: %ux%u, %u bytes, capture %lu ms, transfer %lu ms\n", shot.id, ok ? "sent" : "NOT sent",
                  shot.width, shot.height, (unsigned)shot.len, (unsigned long)tookMs, (unsigned long)(millis() - t1));
    if (!ok && ble::connected()) ble::reset();
    digitalWrite(PIN_LED, LED_OFF);
}

static void resendLast(uint16_t imageId) {
    const camera::Shot& s = camera::last();
    if (!s.jpeg || s.id != imageId) { sendError(ERR_CAMERA, "image no longer available"); return; }
    Serial.printf("[CAP] resending image %u\n", imageId);
    // Resends always use ACKed indications: slower but no gaps possible.
    uint8_t keep = lastImageFlags & (IMG_FLAG_QUESTION | IMG_FLAG_PROXIMITY | IMG_FLAG_HIRES);
    if (!ble::sendImage(s, IMG_FLAG_RESEND | keep, false) && ble::connected()) ble::reset();
}

// ============================ Mic audio streaming (questions, prompt answers, mic test) ============================

static constexpr uint32_t MAX_QUESTION_MS = 10000;   // hard cap on a hold-to-talk question

struct MicStream {
    uint8_t stream = STREAM_QUESTION;
    ima_state_t enc = {0, 0};
    uint16_t seq = 0;
    uint16_t sent = 0, failed = 0, retries = 0;
};
static MicStream micStream;

/** Mic task: one 400-sample block -> one AUDIO_UP frame (state of the encoder at frame start). */
static void streamBlock(const int16_t* pcm, size_t n, void*) {
    uint8_t frame[AUDIO_HDR_LEN + mic::BLOCK_SAMPLES / 2];
    audio_header_t h = {micStream.stream, (uint8_t)(micStream.seq == 0 ? AUDIO_FLAG_START : 0), micStream.seq,
                        micStream.enc.predictor, micStream.enc.step_index, AUDIO_CODEC_ADPCM};
    audio_header_pack(&h, frame);
    size_t bytes = ima_encode(&micStream.enc, pcm, n, frame + AUDIO_HDR_LEN);
    if (ble::notifyAudio(frame, AUDIO_HDR_LEN + bytes, &micStream.retries)) micStream.sent++;
    else micStream.failed++;  // the phone sees the sequence gap and fills silence
    micStream.seq++;
}

static bool startMicStream(uint8_t stream) {
    if (!mic::ok()) return false;
    speaker::waitIdle(1500);  // never record while the speaker is playing (mic and speaker are inches apart)
    micStream = MicStream();
    micStream.stream = stream;
    if (!mic::start(streamBlock, nullptr)) return false;
    uint8_t p = stream;
    ble::sendEvent(EVT_RECORD_START, &p, 1);
    return true;
}

/** Stops the mic, sends a header-only END frame and RECORD_STOP. reason: 0 released, 1 time cap, 2 error, 3 cancelled. */
static void stopMicStream(uint8_t reason) {
    mic::stop();
    uint8_t end[AUDIO_HDR_LEN];
    audio_header_t h = {micStream.stream, AUDIO_FLAG_END, micStream.seq, micStream.enc.predictor, micStream.enc.step_index, AUDIO_CODEC_ADPCM};
    audio_header_pack(&h, end);
    ble::notifyAudio(end, sizeof end);
    uint8_t p[4];
    p[0] = micStream.stream;
    put_u16(p + 1, micStream.sent);
    p[3] = reason;
    ble::sendEvent(EVT_RECORD_STOP, p, 4);
    Serial.printf("[MIC] stream %u: %u frames sent, %u failed, %u buffer retries (reason %u)\n",
                  micStream.stream, micStream.sent, micStream.failed, micStream.retries, reason);
}

// ---- critical prompt: the yes / no listen window ----
static bool answerMicOn = false;

/** The question and the earcon have finished and the speaker is idle (prox::poll checked). */
static void openAnswerMic() {
    if (startMicStream(STREAM_PROX_ANSWER)) {
        answerMicOn = true;
        prox::listenBegin();
    } else {
        sendError(ERR_MIC, "microphone unavailable");
        prox::resolve(PROX_CHOICE_NO_ANSWER);
    }
}

static void closeAnswerMic(uint8_t reason) {
    if (!answerMicOn) return;
    answerMicOn = false;
    stopMicStream(reason);
}

/** A button gesture ends the prompt: the mic closes (audio not used) and any rest of the question stops. */
static void endPrompt(prox_choice_t choice) {
    closeAnswerMic(3);
    if (prox::promptShown() && speaker::busy()) speaker::stop();
    prox::resolve(choice);
}

// ============================ Language menu ============================
static menu_state_t menu;
static bool menuMicOn = false;

static void sendMenu(uint8_t phase, uint8_t value) {
    uint8_t p[2] = {phase, value};
    ble::sendEvent(EVT_MENU, p, 2);
}

static void closeMenuMic(uint8_t reason) {
    if (!menuMicOn) return;
    menuMicOn = false;
    stopMicStream(reason);
}

static void endMenu(menu_end_t why) {
    static const char* names[] = {"-", "phone", "timeout", "phone disconnected", "critical alert"};
    closeMenuMic(3);
    menu_stop(&menu);
    Serial.printf("[MENU] ended (%s)\n", names[why]);
    sendMenu(MENU_PHASE_ENDED, why);
}

static void startMenu(uint8_t timeoutS) {
    if (prox::promptActive()) { sendMenu(MENU_PHASE_ENDED, MENU_END_ALERT); return; }  // the alert has priority
    closeMenuMic(3);
    menu_start(&menu, millis(), timeoutS);
    Serial.printf("[MENU] on for up to %u s: taps select, nothing else\n", timeoutS);
    sendMenu(MENU_PHASE_OPEN, 0);
}

static void pollMenu(bool gesture) {
    if (!menu.on) return;
    if (menu_end_t why = menu_should_end(&menu, millis(), ble::connected(), prox::promptActive())) { endMenu(why); return; }
    switch (menu_step(&menu, millis(), !speaker::busy(), gesture)) {
        case MENU_ACT_OPEN_MIC:
            speaker::earcon(speaker::Earcon::Listening);  // same cue as for a question
            if (startMicStream(STREAM_MENU)) {
                menuMicOn = true;
            } else {
                sendError(ERR_MIC, "microphone unavailable");  // taps still work
            }
            menu_listen_begin(&menu, millis());
            break;
        case MENU_ACT_CLOSE_MIC: closeMenuMic(gesture ? 3 : 1); break;
        default: break;
    }
}

// ============================ Button gestures ============================
//   while the language menu is on: 1 / 2 / 3 taps select, everything else is ignored
//   tap        (1 press, decided tap_gap_ms after release): photo + ToF -> describe     (MODE_TAP)
//              during a shown critical prompt: SHOW, the same capture                (MODE_PROXIMITY)
//              (said "yes" does the same; the phone recognises it, see prox_mode)
//   double tap nothing (it only keeps two quick presses from counting as a tap)
//   triple tap proximity mode on/off, always (cancels a prompt; decided at the 3rd release)
//   hold       (>= hold_ms): "listening" earcon, mic streams while held (max 10 s);
//              on release: photo + ToF at release, "thinking" earcon                 (MODE_QUESTION)
//              cancels a critical prompt first
//   press while speaking: speech stops at once (barge-in), then as above.

enum class BtnState { Idle, Recording };
static BtnState btnState = BtnState::Idle;
static uint32_t recordStartMs = 0;
static btn_seq_t btnSeq;

static void sendButtonUp(uint32_t heldMs) {
    uint8_t p[2];
    put_u16(p, (uint16_t)min<uint32_t>(heldMs, 65535));
    ble::sendEvent(EVT_BUTTON_UP, p, 2);
}

static void onPress() {
    pressedAtMs = millis();
    if (speaker::busy()) {
        // Speech: barge-in. Otherwise only a beep or earcon is cut short.
        if (speaker::speaking()) Serial.println("[BTN] press during speech: barge-in, stopping playback");
        speaker::stop();
    }
    Serial.printf("\n[BTN] down at %lu ms\n", (unsigned long)pressedAtMs);
    ble::sendEvent(EVT_BUTTON_DOWN);
}

static void beginQuestion() {
    ble::sendEvent(EVT_HOLD_DETECTED);
    Serial.println("[BTN] hold: recording question");
    if (!ble::connected()) { speaker::earcon(speaker::Earcon::Error); btnState = BtnState::Idle; return; }
    speaker::earcon(speaker::Earcon::Listening);
    if (!startMicStream(STREAM_QUESTION)) {
        sendError(ERR_MIC, "microphone unavailable");
        speaker::earcon(speaker::Earcon::Error);
        btnState = BtnState::Idle;
        return;
    }
    recordStartMs = millis();
    btnState = BtnState::Recording;
}

static void endQuestion(uint8_t reason) {
    stopMicStream(reason);
    sendButtonUp(millis() - pressedAtMs);
    btnState = BtnState::Idle;
    speaker::earcon(speaker::Earcon::Thinking);
    captureAndSend(MODE_QUESTION);  // photo at release: the camera points where the wearer now faces
}

/** Debounced level. */
static bool buttonDown() {
    static bool stable = LOW, lastRead = LOW;
    static uint32_t changedAt = 0;
    bool r = digitalRead(PIN_BUTTON);
    if (r != lastRead) { lastRead = r; changedAt = millis(); }
    if (millis() - changedAt > DEBOUNCE_MS) stable = r;
    return stable == HIGH;
}

/** Acts on one gesture (from the button, or simulated on the console). waitMs = multi-tap wait before a tap. */
static void onGesture(uint8_t a, uint32_t waitMs) {
    if (menu.on) {
        uint8_t taps = menu_taps((btn_action_t)a);
        Serial.printf("[BTN] language menu: %u tap(s)%s\n", taps, taps ? "" : ", ignored");
        if (taps) sendMenu(MENU_PHASE_TAPS, taps);
        return;
    }
    switch (a) {
        case BTN_TAP:
            if (prox::promptShown()) {
                Serial.println("[BTN] tap during the critical prompt: SHOW");
                endPrompt(PROX_CHOICE_SHOW);
                captureAndSend(MODE_PROXIMITY);
            } else {
                Serial.printf("[BTN] tap: describe (decided %lu ms after release: multi-tap window)\n", (unsigned long)waitMs);
                captureAndSend(MODE_TAP);
            }
            break;
        case BTN_DOUBLE:
            Serial.println("[BTN] double tap: not used");
            break;
        case BTN_TRIPLE:
            Serial.println("[BTN] triple tap: proximity mode toggle");
            if (prox::promptActive()) endPrompt(PROX_CHOICE_CANCEL);
            prox::setOn(!prox::on(), PROX_SRC_TRIPLE_TAP);
            break;
        case BTN_HOLD:
            if (prox::promptActive()) {
                Serial.println("[BTN] hold during the critical prompt: cancelled, starting the question");
                endPrompt(PROX_CHOICE_CANCEL);
            }
            beginQuestion();
            break;
        case BTN_HOLD_RELEASE:
            if (btnState == BtnState::Recording) endQuestion(0);
            break;
    }
}

static void pollButton() {
    const Settings& s = settings::get();
    uint32_t now = millis();
    btn_event_t e = btn_seq_update(&btnSeq, buttonDown(), now, s.holdMs, s.tapGapMs);
    if (e.pressed) onPress();
    if (e.released && e.action != BTN_HOLD_RELEASE) sendButtonUp(e.held_ms);
    if (e.action != BTN_NONE) onGesture(e.action, e.wait_ms);
    // A fresh millis(): onGesture() may just have started the recording, so recordStartMs can be later than `now`.
    if (btnState == BtnState::Recording && elapsed_ms(millis(), recordStartMs) >= MAX_QUESTION_MS) {
        Serial.println("[BTN] question hit the 10 s cap");
        endQuestion(1);  // the later release is ignored (no longer recording)
    }
}

/** Serial 'p': a tap without the button (at once, no multi-tap wait). */
static void tap() {
    onPress();
    sendButtonUp(0);
    onGesture(BTN_TAP, 0);
}

/** Serial `tap` / `tt` / `ttt`: a gesture as if from the button (goes through the prompt logic). */
static void simulateGesture(uint8_t a) {
    onPress();
    sendButtonUp(0);
    onGesture(a, 0);
}

/** Serial 'h': a 2 s hold-to-talk without the button. */
static void simulateHold() {
    onPress();
    onGesture(BTN_HOLD, 0);
    if (btnState != BtnState::Recording) return;
    Serial.println("[BTN] (simulated) speak now, 2 s");
    delay(2000);
    endQuestion(0);
}

/** Diagnostics: record N s and stream it (STREAM_MIC_TEST) for playback on the phone. */
static void micTest(uint8_t seconds) {
    if (mic::recording()) return;
    if (!startMicStream(STREAM_MIC_TEST)) { sendError(ERR_MIC, "microphone unavailable"); return; }
    delay(min<uint32_t>(seconds, 10) * 1000);
    stopMicStream(0);
}

// ============================ Mic level monitor (Diagnostics) ============================

static volatile bool micMonitorOn = false;

static void monitorBlock(const int16_t* pcm, size_t n, void*) {
    static double sum = 0;
    static int peak = 0, blocks = 0;
    for (size_t i = 0; i < n; i++) { sum += (double)pcm[i] * pcm[i]; peak = max(peak, abs((int)pcm[i])); }
    if (++blocks < 10) return;  // 10 x 25 ms = report 4 times a second
    float rms = sqrt(sum / (n * blocks));
    auto db = [](float v) { return v <= 1 ? -9600 : (int)(2000.0f * log10f(v / 32768.0f)); };
    uint8_t p[4];
    put_u16(p, (uint16_t)(int16_t)db(rms));
    put_u16(p + 2, (uint16_t)(int16_t)db(peak));
    ble::sendEvent(EVT_MIC_LEVEL, p, 4);
    sum = 0; peak = 0; blocks = 0;
}

// ============================ Commands ============================

static void handleCommand(const uint8_t* c, size_t n) {
    switch (c[0]) {
        case CMD_CAPTURE:
            pressedAtMs = millis();
            if (prox::listening()) endPrompt(PROX_CHOICE_CANCEL);  // never a photo transfer on top of the open mic
            captureAndSend(MODE_PHONE);
            break;
        case CMD_STOP_PLAYBACK: speaker::stop(); break;
        case CMD_SET_VOLUME:
            if (n >= 2) { settings::get().volume = min<uint8_t>(c[1], 100); settings::save(); speaker::applyVolume(); }
            break;
        case CMD_PLAY_TONE:
            if (n >= 5 && !mic::recording()) speaker::tone(min<uint16_t>(get_u16(c + 1), 8000), min<uint16_t>(get_u16(c + 3), 5000));
            break;
        case CMD_GET_CAPS: sendCaps(); break;
        case CMD_PING:
            if (n >= 5) ble::sendEvent(EVT_PONG, c + 1, 4);
            break;
        case CMD_RESEND_IMAGE:
            if (n >= 3) resendLast(get_u16(c + 1));
            break;
        case CMD_ABORT_IMAGE: break;  // handled immediately in the BLE callback
        case CMD_THROUGHPUT_UP:
            if (n >= 5) throughput::runUp(min<uint32_t>(get_u32(c + 1), 1024 * 1024));
            break;
        case CMD_THROUGHPUT_DOWN:
            if (n >= 5) throughput::armDown(get_u32(c + 1));
            break;
        case CMD_SET_PARAM: {
            if (n < 4) break;
            uint16_t v = get_u16(c + 2);
            Settings& s = settings::get();
            switch (c[1]) {
                case PARAM_HOLD_MS: if (v >= 200 && v <= 2000) s.holdMs = v; break;
                case PARAM_TOF_SAMPLES: if (v >= 1 && v <= 15) s.tofSamples = v; break;
                case PARAM_MIC_GAIN_X10: if (v >= 1 && v <= 160) s.micGainX10 = v; break;
                case PARAM_CEILING: if (v >= 1 && v <= 100) { s.ceilingPct = v; speaker::applyVolume(); } break;
                case PARAM_DATA_LEN: ble::setDataLength(v); break;  // experiments, not saved
                case PARAM_TAP_GAP_MS: if (v >= 200 && v <= 800) s.tapGapMs = v; break;
                case PARAM_IMAGE_MODE:
                    imageViaNotify = v == 1;
                    Serial.printf("[BLE] photo transfer mode: %s\n", imageViaNotify ? "notify (fast)" : "indicate");
                    break;
            }
            settings::save();
            sendCaps();
            break;
        }
        case CMD_MIC_MONITOR:
            if (n >= 2 && c[1] && !mic::recording() && !speaker::busy()) micMonitorOn = mic::start(monitorBlock, nullptr);
            else if (n >= 2 && !c[1] && micMonitorOn) { mic::stop(); micMonitorOn = false; }
            break;
        case CMD_TOF_READ:
            if (n >= 2) sendTof(TOF_LIVE_IMAGE_ID, tof::measure(c[1]));
            break;
        case CMD_MIC_TEST:
            if (n >= 2) micTest(c[1]);
            break;
        case CMD_PROXIMITY:
            if (n >= 2 && c[1] <= 1) prox::setOn(c[1] == 1, PROX_SRC_PHONE);
            else prox::sendState();
            break;
        case CMD_PROX_CONFIG:
            if (!prox::applyWire(c + 1, n - 1)) sendError(ERR_BAD_VALUE, "proximity settings rejected");
            break;
        case CMD_PROX_ASKED: prox::asked(); break;
        case CMD_PROX_ANSWER:
            if (n >= 2) prox::answer(c[1]);
            break;
        case CMD_CAPTURE_HIRES:
            // Never on top of a press, an open mic or a critical prompt: the phone carries on with the VGA photo.
            if (btnSeq.down || btnSeq.count || mic::recording() || prox::promptActive()) sendError(ERR_BUSY, "busy");
            else captureHiresAndSend();
            break;
        case CMD_MENU:
            if (n >= 3 && c[1]) startMenu(c[2]);
            else if (menu.on) endMenu(MENU_END_PHONE);
            break;
        case CMD_MENU_LISTEN:
            if (n >= 2) menu_listen(&menu, c[1]);
            break;
        case CMD_EARCON:
            if (n >= 2 && c[1] <= 3 && !mic::recording()) speaker::earcon((speaker::Earcon)c[1]);
            break;
        case CMD_BATTERY_READ: battery::report(); break;
        default:
            sendError(ERR_BAD_COMMAND, "unknown command");
    }
}

static void onAudioDown(const uint8_t* d, size_t len) {
    if (len < AUDIO_HDR_LEN) return;
    if (d[0] == STREAM_THROUGHPUT) throughput::onDownFrame(d, len);
    else if (d[0] == STREAM_SPEECH) speaker::onSpeechFrame(d, len);
}

// ============================ Arduino ============================

void setup() {
    Serial.begin(115200);
    delay(1500);  // let USB CDC enumerate so early logs aren't lost
    Serial.printf("\n[SYS] SmartGlasses firmware %s, protocol v%d\n", FW_VERSION_STR, PROTOCOL_VERSION);
    // Brownouts (e.g. speaker current spikes) show up here as reason 9 (ESP_RST_BROWNOUT).
    Serial.printf("[SYS] reset reason %d (1=power-on, 3=software, 4=panic, 9=brownout)\n", (int)esp_reset_reason());
    settings::load();

    pinMode(PIN_BUTTON, INPUT_PULLDOWN);
    for (int pin : UNUSED_PULLDOWN_PINS) pinMode(pin, INPUT_PULLDOWN);
    pinMode(PIN_LED, OUTPUT);
    digitalWrite(PIN_LED, LED_OFF);
    battery::begin();  // before anything plays: speaker current would pull the first reading down

    Serial.println(camera::begin() ? "[CAM] camera OK" : "[CAM] !! camera FAILED - captures disabled");
    tof::begin();     // logs its own result; captures work without it (no distance)
    speaker::begin();
    mic::begin();
    ble::begin(onAudioDown);
    prox::begin();    // mode OFF: sensor idle, ranging task asleep
    btn_seq_init(&btnSeq);
    menu_init(&menu);
    console::begin(tap, simulateHold, simulateGesture);
    if (speaker::ok()) speaker::earcon(speaker::Earcon::Ready);
}

void loop() {
    if (!ble::connected()) imageViaNotify = false;  // each app session opts in again
    pollButton();
    bool gesture = btnSeq.down || btnSeq.count > 0;  // a press whose meaning isn't decided yet
    switch (prox::poll(btnSeq.down, gesture, btnState == BtnState::Recording || mic::recording())) {
        case PROX_ACT_OPEN_MIC: openAnswerMic(); break;
        case PROX_ACT_CLOSE_MIC: closeAnswerMic(1); break;
        case PROX_ACT_SHOW:
            pressedAtMs = millis();  // no button: timings count from the answer
            captureAndSend(MODE_PROXIMITY);
            break;
        default: break;
    }
    pollMenu(gesture);
    battery::poll();
    if (answerMicOn && !prox::listening()) closeAnswerMic(3);  // mode switched off by the app or the console
    uint8_t cmd[24];
    if (size_t n = ble::pollCommand(cmd, sizeof cmd)) handleCommand(cmd, n);
    throughput::poll();
    console::poll();
    delay(2);
}
