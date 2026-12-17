// Host tests for lib/glasses_core. Run: pio test -e native
#include <unity.h>
#include <string.h>
#include "crc32.h"
#include "ima_adpcm.h"
#include "tof_filter.h"
#include "adpcm_golden.h"
#include "glasses_frames.h"
#include "proximity.h"
#include "button_seq.h"
#include "camera_flip.h"
#include "elapsed.h"
#include "menu_mode.h"
#include "jpeg_size.h"
#include "battery.h"

void setUp() {}
void tearDown() {}

static void test_crc32_check_value() {
    const char* s = "123456789";
    TEST_ASSERT_EQUAL_HEX32(0xCBF43926u, crc32_update(0, (const uint8_t*)s, 9));
    // incremental == one-shot
    uint32_t c = crc32_update(0, (const uint8_t*)s, 4);
    TEST_ASSERT_EQUAL_HEX32(0xCBF43926u, crc32_update(c, (const uint8_t*)s + 4, 5));
    TEST_ASSERT_EQUAL_HEX32(0, crc32_update(0, NULL, 0));
}

static void test_adpcm_matches_golden_vectors() {
    ima_state_t enc = {0, 0};
    for (int b = 0; b < GOLDEN_BLOCKS; b++) {
        TEST_ASSERT_EQUAL_INT16(GOLDEN_START_PRED[b], enc.predictor);
        TEST_ASSERT_EQUAL_UINT8(GOLDEN_START_INDEX[b], enc.step_index);
        uint8_t out[GOLDEN_SPB / 2];
        size_t n = ima_encode(&enc, &GOLDEN_PCM[b * GOLDEN_SPB], GOLDEN_SPB, out);
        TEST_ASSERT_EQUAL(GOLDEN_SPB / 2, n);
        TEST_ASSERT_EQUAL_UINT8_ARRAY(&GOLDEN_ADPCM[b * GOLDEN_SPB / 2], out, GOLDEN_SPB / 2);

        ima_state_t dec = {GOLDEN_START_PRED[b], GOLDEN_START_INDEX[b]};
        int16_t pcm[GOLDEN_SPB];
        TEST_ASSERT_EQUAL(GOLDEN_SPB, ima_decode(&dec, out, GOLDEN_SPB / 2, pcm));
        TEST_ASSERT_EQUAL_INT16_ARRAY(&GOLDEN_DECODED[b * GOLDEN_SPB], pcm, GOLDEN_SPB);
    }
}

static void test_adpcm_lost_block_does_not_corrupt_next() {
    // Each block carries its own start state, so a receiver that skips block 1
    // still decodes block 2 exactly.
    ima_state_t dec = {GOLDEN_START_PRED[2], GOLDEN_START_INDEX[2]};
    int16_t pcm[GOLDEN_SPB];
    ima_decode(&dec, &GOLDEN_ADPCM[2 * GOLDEN_SPB / 2], GOLDEN_SPB / 2, pcm);
    TEST_ASSERT_EQUAL_INT16_ARRAY(&GOLDEN_DECODED[2 * GOLDEN_SPB], pcm, GOLDEN_SPB);
}

static void test_tof_median_spread_and_flags() {
    tof_sample_t s[7] = {
        tof_classify(362, 0), tof_classify(370, 0), tof_classify(8190, 0), tof_classify(355, 0),
        tof_classify(65535, 0), tof_classify(366, 0), tof_classify(359, 1),
    };
    tof_result_t r = tof_reduce(s, 7, 3);
    TEST_ASSERT_TRUE(r.flags & TOF_FLAG_VALID);
    TEST_ASSERT_TRUE(r.flags & TOF_FLAG_OUT_OF_RANGE);
    TEST_ASSERT_TRUE(r.flags & TOF_FLAG_TIMEOUT);
    TEST_ASSERT_EQUAL_UINT8(4, r.valid_count);   // 362 370 355 366
    TEST_ASSERT_EQUAL_UINT8(7, r.sample_count);
    TEST_ASSERT_EQUAL_UINT16(364, r.median_mm);  // (362 + 366) / 2
    TEST_ASSERT_EQUAL_UINT16(15, r.spread_mm);   // 370 - 355
}

static void test_tof_too_few_valid_is_invalid() {
    tof_sample_t s[5] = {tof_classify(8191, 0), tof_classify(8191, 0), tof_classify(8191, 0),
                         tof_classify(500, 0), tof_classify(510, 0)};
    tof_result_t r = tof_reduce(s, 5, 3);
    TEST_ASSERT_FALSE(r.flags & TOF_FLAG_VALID);
    TEST_ASSERT_EQUAL_UINT16(0, r.median_mm);
    TEST_ASSERT_EQUAL_UINT8(2, r.valid_count);
    TEST_ASSERT_TRUE(r.flags & TOF_FLAG_OUT_OF_RANGE);
}

static void test_tof_range_limits() {
    TEST_ASSERT_EQUAL(TOF_RAW_OUT_OF_RANGE, tof_classify(20, 0).status);
    TEST_ASSERT_EQUAL(TOF_RAW_OK, tof_classify(30, 0).status);
    TEST_ASSERT_EQUAL(TOF_RAW_OK, tof_classify(2000, 0).status);
    TEST_ASSERT_EQUAL(TOF_RAW_OUT_OF_RANGE, tof_classify(2001, 0).status);
}


// The same byte strings are asserted in android-app FramesTest.kt.
static void test_image_header_v2_bytes() {
    img_header_t h = {2, IMG_FLAG_QUESTION | IMG_FLAG_RETRIED, 0x1234, 30000, 0xCBF43926u, 640, 480};
    uint8_t b[IMG_HDR_V2_LEN];
    TEST_ASSERT_EQUAL(16, img_header_pack(&h, b));
    const uint8_t want[] = {0x02, 0x03, 0x34, 0x12, 0x30, 0x75, 0x00, 0x00, 0x26, 0x39, 0xF4, 0xCB, 0x80, 0x02, 0xE0, 0x01};
    TEST_ASSERT_EQUAL_UINT8_ARRAY(want, b, 16);
}

static void test_audio_header_roundtrip_and_bytes() {
    audio_header_t h = {STREAM_SPEECH, AUDIO_FLAG_START, 0xFFFE, -1234, 37, AUDIO_CODEC_ADPCM};
    uint8_t b[AUDIO_HDR_LEN];
    audio_header_pack(&h, b);
    const uint8_t want[] = {0x02, 0x01, 0xFE, 0xFF, 0x2E, 0xFB, 0x25, 0x01};
    TEST_ASSERT_EQUAL_UINT8_ARRAY(want, b, 8);
    audio_header_t u;
    TEST_ASSERT_EQUAL(0, audio_header_unpack(b, 8, &u));
    TEST_ASSERT_EQUAL_INT16(-1234, u.predictor);
    TEST_ASSERT_EQUAL_UINT16(0xFFFE, u.seq);
    TEST_ASSERT_EQUAL(-1, audio_header_unpack(b, 7, &u));
}

static void test_caps_bytes() {
    caps_t c = {2, 0, 4, 0, FEAT_CAMERA | FEAT_SPEAKER | FEAT_MIC, 16000, 400, AUDIO_CODEC_ADPCM, TOF_TYPE_VL53L0X,
                9, 60, 50, 500, 80, 16, 5, 0};
    uint8_t b[CAPS_LEN];
    TEST_ASSERT_EQUAL(25, caps_pack(&c, b));
    const uint8_t want[] = {2, 0, 4, 0, 0x0D, 0, 0, 0, 0x80, 0x3E, 0x90, 0x01, 1, 1, 9, 60, 50, 0xF4, 0x01, 80, 0, 16, 0, 5, 0};
    TEST_ASSERT_EQUAL_UINT8_ARRAY(want, b, 25);
    // Firmware 0.7.0: FEAT_PROXIMITY (0x100) and the proximity state in byte 24.
    c.features |= FEAT_PROXIMITY;
    c.prox_on = 1;
    caps_pack(&c, b);
    TEST_ASSERT_EQUAL_HEX8(0x01, b[5]);
    TEST_ASSERT_EQUAL_UINT8(1, b[24]);
    // Firmware 0.7.1: FEAT_PROX_VOICE (0x200).
    c.features |= FEAT_PROX_VOICE;
    caps_pack(&c, b);
    TEST_ASSERT_EQUAL_HEX8(0x03, b[5]);
    // Firmware 0.8.0: FEAT_HIRES (0x400) and FEAT_MENU (0x800).
    c.features |= FEAT_HIRES | FEAT_MENU;
    caps_pack(&c, b);
    TEST_ASSERT_EQUAL_HEX8(0x0F, b[5]);
}

static void test_seq_wraparound() {
    TEST_ASSERT_TRUE(seq_before(10, 20));
    TEST_ASSERT_FALSE(seq_before(20, 20));
    TEST_ASSERT_TRUE(seq_before(65530, 5));   // wrapped
    TEST_ASSERT_FALSE(seq_before(5, 65530));
}

// ============================ proximity (Phase 4) ============================
// The same byte string is asserted in android-app FramesTest.kt.
static void test_prox_wire_bytes() {
    prox_wire_t w = {1200, 700, 400, 250, 50, 3, 10, 1500, 4, 33};
    uint8_t b[PROX_CONFIG_LEN];
    TEST_ASSERT_EQUAL(16, prox_wire_pack(&w, b));
    const uint8_t want[] = {0xB0, 0x04, 0xBC, 0x02, 0x90, 0x01, 0xFA, 0x00, 0x32, 0x00, 3, 10, 0xDC, 0x05, 4, 33};
    TEST_ASSERT_EQUAL_UINT8_ARRAY(want, b, 16);
    prox_wire_t u;
    TEST_ASSERT_EQUAL(0, prox_wire_unpack(b, 16, &u));
    TEST_ASSERT_EQUAL_UINT16(250, u.critical_mm);
    TEST_ASSERT_EQUAL_UINT16(1500, u.approach_mm_s);
    TEST_ASSERT_EQUAL_UINT8(4, u.listen_s);
    TEST_ASSERT_EQUAL(-1, prox_wire_unpack(b, 15, &u));
}

static prox_config_t cfg;
static prox_state_t ps;
static uint32_t clk;
static prox_out_t last;

static void prox_reset() { prox_default_config(&cfg); prox_init(&ps); clk = 1000; }
/** n readings of mm (8190 = no target), 35 ms apart (~33 ms budget). Returns how many raised a prompt. */
static int feed(uint16_t mm, int n, uint32_t step = 35) {
    int prompts = 0;
    for (int i = 0; i < n; i++) {
        clk += step;
        last = prox_update(&ps, &cfg, tof_classify(mm, 0), clk);
        prompts += last.enter_critical;
    }
    return prompts;
}

static void test_prox_config_validity() {
    prox_config_t c;
    prox_default_config(&c);
    TEST_ASSERT_TRUE(prox_config_valid(&c));
    TEST_ASSERT_EQUAL_UINT16(1500, c.approach_mm_s);
    c.fast_mm = 290;  // 290 - 250 = 40 < 50 mm hysteresis: bands overlap
    TEST_ASSERT_FALSE(prox_config_valid(&c));
    prox_default_config(&c);
    c.medium_mm = 1300;  // not descending
    TEST_ASSERT_FALSE(prox_config_valid(&c));
    prox_default_config(&c);
    c.approach_mm_s = 0;  // escalation off is allowed
    TEST_ASSERT_TRUE(prox_config_valid(&c));
    TEST_ASSERT_EQUAL_UINT16(4000, c.listen_ms);
    c.listen_ms = 2000; TEST_ASSERT_TRUE(prox_config_valid(&c));
    c.listen_ms = 8000; TEST_ASSERT_TRUE(prox_config_valid(&c));
    c.listen_ms = 1000; TEST_ASSERT_FALSE(prox_config_valid(&c));
    c.listen_ms = 9000; TEST_ASSERT_FALSE(prox_config_valid(&c));
}

static void test_prox_zones_default_thresholds() {
    prox_reset();
    // Each step is a sudden jump (= a fast approach), so let the speed settle before checking.
    feed(1500, 12); TEST_ASSERT_EQUAL(PROX_ZONE_CLEAR, last.zone);
    feed(1000, 12); TEST_ASSERT_EQUAL(PROX_ZONE_SLOW, last.zone);
    feed(500, 12);  TEST_ASSERT_EQUAL(PROX_ZONE_MEDIUM, last.zone);
    feed(300, 12);  TEST_ASSERT_EQUAL(PROX_ZONE_FAST, last.zone);
    feed(200, 12);  TEST_ASSERT_EQUAL(PROX_ZONE_CRITICAL, last.zone);
}

static void test_prox_hysteresis_no_flicker() {
    prox_reset();
    feed(690, 5);
    TEST_ASSERT_EQUAL(PROX_ZONE_MEDIUM, last.zone);
    feed(740, 5);  // past 700 but not past 750: stays MEDIUM
    TEST_ASSERT_EQUAL(PROX_ZONE_MEDIUM, last.zone);
    // Sitting on the boundary with +-15 mm noise: no zone changes at all.
    int changes = 0;
    for (int i = 0; i < 100; i++) { feed(i & 1 ? 715 : 685, 1); changes += last.zone_changed; }
    TEST_ASSERT_EQUAL(0, changes);
    feed(760, 5);
    TEST_ASSERT_EQUAL(PROX_ZONE_SLOW, last.zone);
}

static void test_prox_median_ignores_single_spike() {
    prox_reset();
    feed(1000, 5);
    feed(150, 1);  // one bad reading
    TEST_ASSERT_EQUAL(PROX_ZONE_SLOW, last.zone);
    TEST_ASSERT_EQUAL_UINT16(1000, last.filtered_mm);
    feed(1000, 1);
    TEST_ASSERT_EQUAL(0, ps.below_count);
}

static void test_prox_no_target_is_clear_not_fault() {
    prox_reset();
    feed(500, 5);
    int faults = 0;
    for (int i = 0; i < 50; i++) { feed(8190, 1); faults += last.fault; }
    TEST_ASSERT_EQUAL(PROX_ZONE_CLEAR, last.zone);
    TEST_ASSERT_EQUAL_UINT16(PROX_FAR_MM, last.filtered_mm);
    TEST_ASSERT_EQUAL(0, faults);
    TEST_ASSERT_FALSE(prox_beep_due(&ps, clk));
}

static void test_prox_critical_needs_n_consecutive_filtered() {
    prox_reset();
    feed(1000, 5);
    // 200 mm readings: the median-of-3 drops below 250 at the 2nd one, so the 3rd
    // consecutive filtered reading below the threshold is the 4th raw reading.
    TEST_ASSERT_EQUAL(0, feed(200, 3));
    TEST_ASSERT_EQUAL(1, feed(200, 1));
    TEST_ASSERT_EQUAL(PROX_LATCH_PENDING, ps.latch);
    TEST_ASSERT_TRUE(prox_prompt_active(&ps));
    TEST_ASSERT_EQUAL(0, feed(200, 50));  // one prompt only
    // Interrupted runs don't count: 2 below, 1 above, 2 below.
    prox_reset();
    feed(1000, 5);
    feed(200, 3);
    TEST_ASSERT_EQUAL(2, ps.below_count);
    feed(300, 2);
    TEST_ASSERT_EQUAL(0, ps.below_count);
    TEST_ASSERT_EQUAL(0, feed(200, 3));
}

static void test_prox_reprompt_needs_leave_zone_and_cooldown() {
    prox_reset();
    feed(200, 6);
    TEST_ASSERT_TRUE(prox_prompt_active(&ps));
    prox_prompt_begin(&ps, 1, clk);
    uint32_t promptAt = clk;
    prox_resolve(&ps, PROX_CHOICE_NO, clk + 1000);
    TEST_ASSERT_EQUAL(PROX_LATCH_WAIT, ps.latch);
    // Stays close for 30 s: keeps beeping, never re-prompted.
    TEST_ASSERT_EQUAL(0, feed(200, 860));
    TEST_ASSERT_EQUAL(PROX_ZONE_CRITICAL, last.zone);
    TEST_ASSERT_TRUE(clk - promptAt > 30000);

    // Leaves the zone (past 250 + 50) but comes back within the cooldown: no prompt.
    prox_reset();
    feed(200, 6);
    prox_prompt_begin(&ps, 1, clk);
    promptAt = clk;
    prox_resolve(&ps, PROX_CHOICE_SHOW, clk);
    feed(350, 5);   // left
    TEST_ASSERT_EQUAL(0, feed(200, 10));
    TEST_ASSERT_TRUE(clk - promptAt < 10000);
    // Only past 250 mm but not past 300 mm, even after the cooldown: still no prompt.
    prox_reset();
    feed(200, 6);
    prox_prompt_begin(&ps, 1, clk);
    prox_resolve(&ps, PROX_CHOICE_NO_ANSWER, clk);
    feed(280, 400);  // 14 s inside the hysteresis band
    TEST_ASSERT_EQUAL(0, feed(200, 10));
    // Left the zone AND cooldown passed: the next approach prompts again.
    feed(400, 10);
    TEST_ASSERT_EQUAL(PROX_LATCH_ARMED, ps.latch);
    TEST_ASSERT_EQUAL(1, feed(200, 10));
}

static void test_prox_approach_escalates_but_never_to_critical() {
    prox_reset();
    // Closing at ~2.9 m/s (100 mm per 35 ms), from 1190 mm.
    int sawEscalation = 0, criticalAbove250 = 0;
    for (int mm = 1190; mm >= 260; mm -= 100) {
        feed((uint16_t)mm, 1);
        if (last.zone > ps.dist_zone) sawEscalation = 1;
        if (last.zone == PROX_ZONE_CRITICAL && last.filtered_mm >= 250) criticalAbove250 = 1;
        TEST_ASSERT_FALSE(last.enter_critical);
    }
    TEST_ASSERT_TRUE(sawEscalation);
    TEST_ASSERT_FALSE(criticalAbove250);
    TEST_ASSERT_TRUE(last.speed_mm_s > 1500);
    // FAST stays FAST however fast the approach.
    TEST_ASSERT_EQUAL(PROX_ZONE_FAST, ps.dist_zone);
    TEST_ASSERT_EQUAL(PROX_ZONE_FAST, last.zone);

    // Normal walking speed (~1.2 m/s, 42 mm per 35 ms): below 1500 mm/s, no escalation.
    prox_reset();
    for (int mm = 1190; mm >= 760; mm -= 42) {
        feed((uint16_t)mm, 1);
        TEST_ASSERT_EQUAL(ps.dist_zone, last.zone);
    }
}

static void test_prox_faults_reinit_and_recovery() {
    prox_reset();
    feed(500, 3);
    int faults = 0, reinits = 0;
    for (int i = 1; i <= 25; i++) {
        clk += 150;
        last = prox_update(&ps, &cfg, tof_classify(65535, 1), clk);
        faults += last.fault;
        reinits += last.reinit;
        if (i == 4) TEST_ASSERT_EQUAL(0, faults);
        if (i == 5) TEST_ASSERT_EQUAL(1, faults);
        if (i == 10) TEST_ASSERT_EQUAL(1, reinits);
    }
    TEST_ASSERT_EQUAL(1, faults);   // earcon only once
    TEST_ASSERT_EQUAL(2, reinits);  // at failures 10 and 20
    TEST_ASSERT_EQUAL(PROX_ZONE_CLEAR, last.zone);  // a dead sensor doesn't beep
    feed(500, 1);
    TEST_ASSERT_TRUE(last.recovered);
    feed(500, 1);
    TEST_ASSERT_FALSE(last.recovered);
    TEST_ASSERT_EQUAL(0, ps.fail_count);
}

// ---- the critical prompt: siren -> question -> listen window -> answer ----
/** Runs the prompt for ms (2 ms loop, like the board); returns the first action that isn't NONE. */
static prox_act_t run_prompt(uint32_t ms, int speaking, int quiet, int gesture = 0, int connected = 1) {
    for (uint32_t i = 0; i < ms; i += 2) {
        clk += 2;
        prox_prompt_in_t in = {(uint8_t)connected, (uint8_t)speaking, (uint8_t)quiet, (uint8_t)gesture};
        prox_act_t a = prox_prompt_step(&ps, &cfg, clk, in);
        if (a != PROX_ACT_NONE) return a;
    }
    return PROX_ACT_NONE;
}
static void prompt_up(int with_phone = 1) {
    prox_reset();
    feed(200, 6);
    prox_prompt_begin(&ps, with_phone, clk);
}
/** Up to the open mic. */
static void prompt_listening() {
    prompt_up();
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(2500, 1, 0));
    prox_prompt_asked(&ps);
    TEST_ASSERT_EQUAL(PROX_ACT_EARCON, run_prompt(10, 0, 1));
    TEST_ASSERT_EQUAL(PROX_ACT_OPEN_MIC, run_prompt(10, 0, 1));
    prox_listen_begin(&ps, clk);
    TEST_ASSERT_EQUAL(PROX_LATCH_LISTEN, ps.latch);
}
/** Up to waiting for the phone's answer. */
static void prompt_answering() {
    prompt_listening();
    TEST_ASSERT_EQUAL(PROX_ACT_CLOSE_MIC, run_prompt(5000, 0, 1));
    TEST_ASSERT_EQUAL(PROX_LATCH_ANSWER, ps.latch);
}

static void test_prompt_mic_never_opens_while_the_speaker_plays() {
    prompt_up();
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(750, 0, 0));   // siren
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(3000, 1, 0));  // the question
    prox_prompt_asked(&ps);                                     // reported, but the tail is still playing
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(100, 1, 0));
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(100, 0, 0));
    TEST_ASSERT_EQUAL(PROX_ACT_EARCON, run_prompt(10, 0, 1));
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(250, 0, 0));   // the Listening earcon itself
    TEST_ASSERT_EQUAL(PROX_LATCH_OPENING, ps.latch);
    TEST_ASSERT_EQUAL(PROX_ACT_OPEN_MIC, run_prompt(10, 0, 1));
    // A quiet speaker alone isn't enough: the question may be playing on the PHONE.
    prompt_up();
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(3000, 0, 1));
    prox_prompt_asked(&ps);
    TEST_ASSERT_EQUAL(PROX_ACT_EARCON, run_prompt(10, 0, 1));
}

static void test_prompt_listen_window_length() {
    prompt_listening();
    uint32_t opened = clk;
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(3990, 0, 1));
    TEST_ASSERT_EQUAL(PROX_ACT_CLOSE_MIC, run_prompt(20, 0, 1));
    TEST_ASSERT_UINT32_WITHIN(4, 4000, clk - opened);
    // The setting is followed.
    prompt_listening();
    cfg.listen_ms = 8000;
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(7990, 0, 1));
    TEST_ASSERT_EQUAL(PROX_ACT_CLOSE_MIC, run_prompt(20, 0, 1));
    // Any speech that starts during the window closes the mic at once.
    prompt_listening();
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(1000, 0, 1));
    TEST_ASSERT_EQUAL(PROX_ACT_CLOSE_MIC, run_prompt(2, 1, 0));
    TEST_ASSERT_EQUAL(PROX_LATCH_ANSWER, ps.latch);
}

static void test_prompt_answers() {
    const struct { prox_answer_t a; prox_act_t act; } cases[] = {
        {PROX_ANSWER_YES, PROX_ACT_SHOW}, {PROX_ANSWER_NO, PROX_ACT_NO}, {PROX_ANSWER_NONE, PROX_ACT_NO_ANSWER}};
    for (auto& k : cases) {
        prompt_answering();
        TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(1500, 0, 1));  // the phone is recognising
        prox_prompt_answer(&ps, k.a);
        TEST_ASSERT_EQUAL(k.act, run_prompt(10, 0, 1));
    }
    // An answer is only taken while one is awaited, and doesn't leak into the next prompt.
    prompt_up();
    prox_prompt_answer(&ps, PROX_ANSWER_YES);
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(1000, 0, 1));
    prompt_answering();
    prox_prompt_answer(&ps, PROX_ANSWER_YES);
    prox_resolve(&ps, PROX_CHOICE_SHOW, clk);
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(1000, 0, 1));
    ps.latch = PROX_LATCH_PENDING;
    prox_prompt_begin(&ps, 1, clk);
    TEST_ASSERT_FALSE(ps.answered);
    TEST_ASSERT_FALSE(ps.asked);
}

static void test_prompt_silent_phone_times_out() {
    // The phone never reports the question (e.g. an older app): 6 s without speech.
    prompt_up();
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(3000, 1, 0));
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(5990, 0, 1));
    TEST_ASSERT_EQUAL(PROX_ACT_NO_ANSWER, run_prompt(20, 0, 1));
    // Speech that never ends: hard cap.
    prompt_up();
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(14990, 1, 0));
    TEST_ASSERT_EQUAL(PROX_ACT_NO_ANSWER, run_prompt(20, 1, 0));
    // The phone never answers.
    prompt_answering();
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(11990, 0, 1));
    TEST_ASSERT_EQUAL(PROX_ACT_NO_ANSWER, run_prompt(20, 0, 1));
}

static void test_prompt_tap_is_yes_in_every_phase() {
    TEST_ASSERT_EQUAL(PROX_CHOICE_SHOW, prox_choice_for(PROX_BTN_TAP));
    prox_reset();
    feed(200, 6);
    TEST_ASSERT_FALSE(prox_prompt_shown(&ps));  // siren not played yet: a tap is an ordinary tap
    prompt_up();          TEST_ASSERT_TRUE(prox_prompt_shown(&ps));
    prompt_listening();   TEST_ASSERT_TRUE(prox_prompt_shown(&ps));
    prompt_answering();   TEST_ASSERT_TRUE(prox_prompt_shown(&ps));
    prox_resolve(&ps, PROX_CHOICE_SHOW, clk);
    TEST_ASSERT_FALSE(prox_prompt_shown(&ps));
    TEST_ASSERT_EQUAL(PROX_LATCH_WAIT, ps.latch);

    // While the press waits for the multi-tap window, nothing else may decide the prompt:
    // the mic doesn't open...
    prompt_up();
    prox_prompt_asked(&ps);
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(500, 0, 1, 1));
    TEST_ASSERT_TRUE(prox_prompt_shown(&ps));
    // ...and a "no" or a timeout arriving meanwhile doesn't beat the tap.
    prompt_answering();
    prox_prompt_answer(&ps, PROX_ANSWER_NO);
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(500, 0, 1, 1));
    TEST_ASSERT_TRUE(prox_prompt_shown(&ps));
    // The listen window still ends on time during a press (the mic closes, nothing is decided).
    prompt_listening();
    TEST_ASSERT_EQUAL(PROX_ACT_CLOSE_MIC, run_prompt(4100, 0, 1, 1));
    TEST_ASSERT_TRUE(prox_prompt_shown(&ps));
}

static void test_prompt_without_phone_is_siren_only() {
    prompt_up(0);
    TEST_ASSERT_TRUE(prox_prompt_shown(&ps));   // a tap gives the error earcon
    TEST_ASSERT_FALSE(prox_beeps_held(&ps));    // beeping goes on
    prox_prompt_asked(&ps);
    TEST_ASSERT_EQUAL(PROX_ACT_NONE, run_prompt(4990, 0, 1, 0, 0));  // never EARCON / OPEN_MIC
    TEST_ASSERT_EQUAL(PROX_ACT_NO_ANSWER, run_prompt(20, 0, 1, 0, 0));
    // Disconnecting during the window closes the mic and falls back to siren-only.
    prompt_listening();
    TEST_ASSERT_EQUAL(PROX_ACT_CLOSE_MIC, run_prompt(2, 0, 1, 0, 0));
    TEST_ASSERT_FALSE(prox_beeps_held(&ps));
    TEST_ASSERT_EQUAL(PROX_ACT_NO_ANSWER, run_prompt(5100, 0, 1, 0, 0));
    prompt_answering();
    TEST_ASSERT_EQUAL(PROX_ACT_NO_ANSWER, run_prompt(5100, 0, 1, 0, 0));
}

static void test_prompt_holds_beeps_until_the_mic_has_closed() {
    prox_reset();
    TEST_ASSERT_FALSE(prox_beeps_held(&ps));
    feed(200, 6);         TEST_ASSERT_TRUE(prox_beeps_held(&ps));   // PENDING
    prompt_up();          TEST_ASSERT_TRUE(prox_beeps_held(&ps));
    prompt_listening();   TEST_ASSERT_TRUE(prox_beeps_held(&ps));
    prompt_answering();   TEST_ASSERT_FALSE(prox_beeps_held(&ps));  // still close: warn again
    prox_resolve(&ps, PROX_CHOICE_NO, clk);
    TEST_ASSERT_FALSE(prox_beeps_held(&ps));
}

static void test_prox_beep_rates() {
    TEST_ASSERT_EQUAL(0, prox_beep_for(PROX_ZONE_CLEAR).interval_ms);
    TEST_ASSERT_EQUAL(1000, prox_beep_for(PROX_ZONE_SLOW).interval_ms);
    TEST_ASSERT_EQUAL(333, prox_beep_for(PROX_ZONE_MEDIUM).interval_ms);
    TEST_ASSERT_EQUAL(167, prox_beep_for(PROX_ZONE_FAST).interval_ms);
    TEST_ASSERT_TRUE(prox_beep_for(PROX_ZONE_FAST).hz > prox_beep_for(PROX_ZONE_MEDIUM).hz);
    prox_reset();
    feed(1000, 5);
    uint32_t t = clk;
    TEST_ASSERT_TRUE(prox_beep_due(&ps, t));        // first beep at once
    TEST_ASSERT_FALSE(prox_beep_due(&ps, t + 999));
    TEST_ASSERT_TRUE(prox_beep_due(&ps, t + 1000));
}

// ---- button gestures ----
static btn_seq_t bs;
static uint32_t bt;
/** Holds the level for ms (polled every 2 ms); returns the last non-NONE action. */
static btn_action_t level(int down, uint32_t ms, btn_event_t* got = nullptr) {
    btn_action_t a = BTN_NONE;
    for (uint32_t i = 0; i < ms; i += 2) {
        bt += 2;
        btn_event_t e = btn_seq_update(&bs, down, bt, 500, 400);
        if (e.action != BTN_NONE) { a = e.action; if (got) *got = e; }
    }
    return a;
}

static void test_button_tap_double_triple_hold() {
    btn_seq_init(&bs); bt = 0;
    btn_event_t e = {};
    TEST_ASSERT_EQUAL(BTN_NONE, level(1, 100));
    TEST_ASSERT_EQUAL(BTN_NONE, level(0, 398));     // still inside the multi-tap window
    TEST_ASSERT_EQUAL(BTN_TAP, level(0, 10, &e));
    TEST_ASSERT_TRUE(e.wait_ms >= 400 && e.wait_ms < 410);  // the added single-tap latency

    TEST_ASSERT_EQUAL(BTN_NONE, level(1, 80)); TEST_ASSERT_EQUAL(BTN_NONE, level(0, 150));
    TEST_ASSERT_EQUAL(BTN_NONE, level(1, 80));
    TEST_ASSERT_EQUAL(BTN_DOUBLE, level(0, 500));

    TEST_ASSERT_EQUAL(BTN_NONE, level(1, 80)); TEST_ASSERT_EQUAL(BTN_NONE, level(0, 150));
    TEST_ASSERT_EQUAL(BTN_NONE, level(1, 80)); TEST_ASSERT_EQUAL(BTN_NONE, level(0, 150));
    TEST_ASSERT_EQUAL(BTN_NONE, level(1, 80));
    TEST_ASSERT_EQUAL(BTN_TRIPLE, level(0, 4));     // decided at the third release
    TEST_ASSERT_EQUAL(BTN_NONE, level(0, 600));     // and nothing after it

    TEST_ASSERT_EQUAL(BTN_HOLD, level(1, 600));
    TEST_ASSERT_EQUAL(BTN_HOLD_RELEASE, level(0, 4));
    TEST_ASSERT_EQUAL(BTN_NONE, level(0, 600));

    // Taps further apart than the window are separate single taps.
    TEST_ASSERT_EQUAL(BTN_TAP, (level(1, 80), level(0, 450)));
    TEST_ASSERT_EQUAL(BTN_TAP, (level(1, 80), level(0, 450)));
    // A hold after a tap drops the tap and starts the question.
    level(1, 80); level(0, 150);
    TEST_ASSERT_EQUAL(BTN_HOLD, level(1, 600));
    TEST_ASSERT_EQUAL(BTN_HOLD_RELEASE, level(0, 500));
}

static void test_triple_tap_and_hold_cancel_the_prompt() {
    void (*const phases[])() = {[] { prompt_up(); }, prompt_listening, prompt_answering};
    for (auto setup : phases) {
        setup();
        btn_seq_init(&bs); bt = 0;
        level(1, 80); level(0, 150); level(1, 80); level(0, 150); level(1, 80);
        btn_action_t a = level(0, 4);
        TEST_ASSERT_EQUAL(BTN_TRIPLE, a);
        TEST_ASSERT_EQUAL(PROX_CHOICE_CANCEL, prox_choice_for((prox_btn_t)a));
        prox_resolve(&ps, prox_choice_for((prox_btn_t)a), clk);  // the board then turns the mode off
        TEST_ASSERT_FALSE(prox_prompt_active(&ps));

        setup();
        btn_seq_init(&bs); bt = 0;
        a = level(1, 600);
        TEST_ASSERT_EQUAL(BTN_HOLD, a);
        TEST_ASSERT_EQUAL(PROX_CHOICE_CANCEL, prox_choice_for((prox_btn_t)a));
        prox_resolve(&ps, prox_choice_for((prox_btn_t)a), clk);
        TEST_ASSERT_FALSE(prox_prompt_active(&ps));
    }
}

static void test_double_tap_means_nothing_to_the_prompt() {
    btn_seq_init(&bs); bt = 0;
    level(1, 80); level(0, 150); level(1, 80);
    btn_action_t a = level(0, 500);
    TEST_ASSERT_EQUAL(BTN_DOUBLE, a);  // recognised, so it isn't taken for a tap (= yes)...
    TEST_ASSERT_EQUAL(0, prox_choice_for((prox_btn_t)a));  // ...but it is no choice
}

/** 0.7.1 bug: the loop read `now`, the hold then started the recording (later), and the 10 s cap fired at once. */
static void test_hold_does_not_hit_the_question_cap_at_once() {
    const uint32_t CAP = 10000;
    const uint32_t starts[] = {5000, 0xFFFFFF00u};  // the second one wraps millis() during the question
    for (uint32_t t : starts) {
        btn_seq_init(&bs);
        uint32_t recordStart = 0;
        bool recording = false;
        uint32_t endedAfter = 0;
        for (int i = 0; i < 6000 && !endedAfter; i++, t += 2) {
            uint32_t now = t;  // read at the top of the loop, as pollButton() does
            if (btn_seq_update(&bs, 1, now, 500, 400).action == BTN_HOLD) {
                t += 163;      // the "listening" earcon plays and the mic starts
                recordStart = t;
                recording = true;
                TEST_ASSERT_EQUAL_UINT32(0, elapsed_ms(now, recordStart));  // even with the stale `now`
            }
            if (recording && elapsed_ms(now, recordStart) >= CAP) endedAfter = now - recordStart;
        }
        TEST_ASSERT_TRUE(recording);
        TEST_ASSERT_TRUE(endedAfter >= CAP && endedAfter < CAP + 10);  // the cap still works
    }
}

/** Same pattern in the beeper: a reading queued before the prompt ended must not skip the 10 s cooldown. */
static void test_prox_old_reading_does_not_skip_the_cooldown() {
    prox_reset();
    feed(200, 6);
    TEST_ASSERT_EQUAL(PROX_LATCH_PENDING, ps.latch);
    prox_resolve(&ps, PROX_CHOICE_CANCEL, clk + 500);  // 500 ms later, with older readings still queued
    feed(600, 6);                                      // the object has gone; readings older than the cancel
    TEST_ASSERT_EQUAL(PROX_LATCH_WAIT, ps.latch);
    TEST_ASSERT_EQUAL(0, feed(200, 20));
    feed(600, 300);                                    // over 10 s later
    TEST_ASSERT_EQUAL(PROX_LATCH_ARMED, ps.latch);
}

// ---- 0.8.0: language menu and high-res photos ----

static void test_protocol_0_8_numbers() {  // same numbers in FramesTest.kt
    TEST_ASSERT_EQUAL_HEX8(0x14, CMD_CAPTURE_HIRES);
    TEST_ASSERT_EQUAL_HEX8(0x15, CMD_MENU);
    TEST_ASSERT_EQUAL_HEX8(0x16, CMD_MENU_LISTEN);
    TEST_ASSERT_EQUAL_HEX8(0x16, EVT_MENU);
    TEST_ASSERT_EQUAL_HEX8(0x20, IMG_FLAG_HIRES);
    TEST_ASSERT_EQUAL(7, STREAM_MENU);
    TEST_ASSERT_EQUAL(4, MODE_HIRES);
}

static void test_menu_taps_select_and_hold_does_nothing() {
    TEST_ASSERT_EQUAL(1, menu_taps(BTN_TAP));
    TEST_ASSERT_EQUAL(2, menu_taps(BTN_DOUBLE));
    TEST_ASSERT_EQUAL(3, menu_taps(BTN_TRIPLE));
    TEST_ASSERT_EQUAL(0, menu_taps(BTN_HOLD));
    TEST_ASSERT_EQUAL(0, menu_taps(BTN_HOLD_RELEASE));
}

static void test_menu_always_ends() {
    menu_state_t m;
    menu_init(&m);
    TEST_ASSERT_EQUAL(MENU_END_NONE, menu_should_end(&m, 999999, 0, 1));  // off: nothing to end
    uint32_t t = 0xFFFFFF00u;  // across the millis() wrap
    menu_start(&m, t, 30);
    TEST_ASSERT_EQUAL(MENU_END_NONE, menu_should_end(&m, t + 29999, 1, 0));
    TEST_ASSERT_EQUAL(MENU_END_TIMEOUT, menu_should_end(&m, t + 30000, 1, 0));
    TEST_ASSERT_EQUAL(MENU_END_LINK, menu_should_end(&m, t + 5, 0, 0));
    TEST_ASSERT_EQUAL(MENU_END_ALERT, menu_should_end(&m, t + 5, 1, 1));
    menu_start(&m, 0, 255);  // clamped
    TEST_ASSERT_EQUAL(MENU_END_TIMEOUT, menu_should_end(&m, MENU_MAX_S * 1000u, 1, 0));
    menu_start(&m, 0, 0);
    TEST_ASSERT_EQUAL(MENU_END_TIMEOUT, menu_should_end(&m, 1000, 1, 0));
}

static void test_menu_mic_waits_for_a_silent_speaker() {
    menu_state_t m;
    menu_init(&m);
    menu_listen(&m, 5);  // menu off: ignored
    TEST_ASSERT_EQUAL(MENU_ACT_NONE, menu_step(&m, 0, 1, 0));
    menu_start(&m, 0, 60);
    TEST_ASSERT_EQUAL(MENU_ACT_NONE, menu_step(&m, 10, 1, 0));  // nobody asked yet
    menu_listen(&m, 5);
    TEST_ASSERT_EQUAL(MENU_ACT_NONE, menu_step(&m, 20, 0, 0));  // the question is still playing
    TEST_ASSERT_EQUAL(MENU_ACT_NONE, menu_step(&m, 30, 1, 1));  // a press is being decided
    TEST_ASSERT_EQUAL(MENU_ACT_OPEN_MIC, menu_step(&m, 40, 1, 0));
    menu_listen_begin(&m, 40);
    TEST_ASSERT_EQUAL(MENU_ACT_NONE, menu_step(&m, 5039, 1, 0));
    TEST_ASSERT_EQUAL(MENU_ACT_CLOSE_MIC, menu_step(&m, 5040, 1, 0));
    TEST_ASSERT_EQUAL(MENU_ACT_NONE, menu_step(&m, 5050, 1, 0));
    // A press closes an open window at once.
    menu_listen(&m, 5);
    TEST_ASSERT_EQUAL(MENU_ACT_OPEN_MIC, menu_step(&m, 6000, 1, 0));
    menu_listen_begin(&m, 6000);
    TEST_ASSERT_EQUAL(MENU_ACT_CLOSE_MIC, menu_step(&m, 6100, 1, 1));
}

static void test_jpeg_size_from_the_picture() {
    const uint8_t j[] = {0xFF, 0xD8, 0xFF, 0xE0, 0, 4, 1, 2, 0xFF, 0xDB, 0, 3, 9,
                         0xFF, 0xC0, 0, 17, 8, 0x04, 0xB0, 0x06, 0x40, 3, 0xFF, 0xDA};
    uint16_t w = 0, h = 0;
    TEST_ASSERT_TRUE(jpeg_size(j, sizeof j, &w, &h));
    TEST_ASSERT_EQUAL(1600, w);
    TEST_ASSERT_EQUAL(1200, h);
    TEST_ASSERT_FALSE(jpeg_size(j, 15, &w, &h));   // cut before the size
    TEST_ASSERT_FALSE(jpeg_size(j + 1, 20, &w, &h));
    const uint8_t noSof[] = {0xFF, 0xD8, 0xFF, 0xDA, 0, 4, 1, 2, 3, 4, 5, 6};
    TEST_ASSERT_FALSE(jpeg_size(noSof, sizeof noSof, &w, &h));
}

// ---- 0.8.1: photos must be turned, never mirrored ----

/** The sensor's own picture of a 3 x 3 scene whose cells are numbered 0-8, after its flips. */
static void sensor_photo(uint16_t pid, cam_flip_t f, int out[3][3]) {
    for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) {
        // The wearer's upright scene seen by a camera mounted 90 degrees off: undone by [sensor turned 180] + [phone 90 clockwise].
        bool v = f.vflip != (pid == CAM_PID_OV3660);  // the OV3660 starts out flipped vertically
        int sr = v ? 2 - r : r, sc = f.hmirror ? 2 - c : c;
        out[r][c] = (2 - sc) * 3 + sr;                // scene turned 90 degrees clockwise on the bare OV2640
    }
}

static void phone_turns_90_clockwise(const int in[3][3], int out[3][3]) {
    for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) out[r][c] = in[2 - c][r];
}

static bool upright(uint16_t pid, cam_flip_t f, int& topLeft, int& topRight) {
    int raw[3][3], seen[3][3];
    sensor_photo(pid, f, raw);
    phone_turns_90_clockwise(raw, seen);
    topLeft = seen[0][0]; topRight = seen[0][2];
    for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) if (seen[r][c] != r * 3 + c) return false;
    return true;
}

static void test_photos_are_not_mirrored_on_either_sensor() {
    int l, r;
    TEST_ASSERT_TRUE(upright(CAM_PID_OV2640, cam_flip_for(CAM_PID_OV2640), l, r));
    TEST_ASSERT_TRUE(upright(CAM_PID_OV3660, cam_flip_for(CAM_PID_OV3660), l, r));
    // 0.8.0 and older set both flips on every sensor: on an OV3660 left and right are swapped, the top stays on top.
    TEST_ASSERT_FALSE(upright(CAM_PID_OV3660, (cam_flip_t){1, 1}, l, r));
    TEST_ASSERT_EQUAL(2, l);
    TEST_ASSERT_EQUAL(0, r);
}

// ---- 0.9.0: battery level ----

static void test_battery_percent_curve() {
    TEST_ASSERT_EQUAL(100, bat_percent(4200));
    TEST_ASSERT_EQUAL(100, bat_percent(4350));   // charging can read above a full cell
    TEST_ASSERT_EQUAL(50, bat_percent(3840));
    TEST_ASSERT_EQUAL(10, bat_percent(3690));
    TEST_ASSERT_EQUAL(13, bat_percent(3700));    // between 3690 (10 %) and 3710 (15 %), rounded
    TEST_ASSERT_EQUAL(0, bat_percent(3270));
    TEST_ASSERT_EQUAL(0, bat_percent(3000));
    uint8_t prev = 0;
    for (uint16_t mv = 3000; mv <= 4300; mv++) {  // never goes down as the voltage goes up
        uint8_t p = bat_percent(mv);
        TEST_ASSERT_TRUE(p >= prev && p <= 100);
        prev = p;
    }
}

static void test_battery_low_once_with_hysteresis() {
    bat_state_t s;
    bat_init(&s);
    TEST_ASSERT_EQUAL_HEX8(BAT_PCT_UNKNOWN, bat_state_percent(&s));
    TEST_ASSERT_EQUAL_HEX8(BAT_FLAG_UNKNOWN, bat_state_flags(&s));
    TEST_ASSERT_EQUAL(0, bat_update(&s, 3850, 0));  // first reading is taken as it is
    TEST_ASSERT_EQUAL(55, bat_state_percent(&s));
    TEST_ASSERT_EQUAL(0, bat_update(&s, 3820, 0));  // one reading only moves the average a quarter of the way
    TEST_ASSERT_EQUAL(3843, s.mv);
    int became = 0;
    for (int v = 3810; v >= 3650; v -= 10) became += bat_update(&s, (uint16_t)v, 0) & BAT_EV_LOW;
    for (int i = 0; i < 40; i++) became += bat_update(&s, 3650, 0) & BAT_EV_LOW;
    TEST_ASSERT_EQUAL(1, became);                   // reported once, not on every reading
    TEST_ASSERT_EQUAL_HEX8(BAT_FLAG_LOW, bat_state_flags(&s));
    for (int i = 0; i < 40; i++) bat_update(&s, 3700, 0);  // settles at 12 %: above 10, below 13, so still low
    TEST_ASSERT_EQUAL(12, bat_state_percent(&s));
    TEST_ASSERT_EQUAL(1, s.low);
    for (int i = 0; i < 40; i++) bat_update(&s, 3750, 0);  // 25 %: charged a little
    TEST_ASSERT_EQUAL(0, s.low);
    TEST_ASSERT_EQUAL(0, bat_update(&s, 1000, 0));  // unplugged: unknown, not low
    TEST_ASSERT_EQUAL_HEX8(BAT_FLAG_UNKNOWN, bat_state_flags(&s));
    TEST_ASSERT_EQUAL(0, bat_update(&s, 5000, 0));
    TEST_ASSERT_EQUAL_HEX8(BAT_FLAG_UNKNOWN, bat_state_flags(&s));
    TEST_ASSERT_EQUAL(BAT_EV_LOW, bat_update(&s, 3500, 0));  // back with an empty cell: low at once
}

// 0.9.1: the tester's glasses read 31 % (3774 mV), then 78 % (4005 mV) right after the charger went in.
static void test_battery_charger_is_charging_not_a_level() {
    bat_state_t s;
    bat_init(&s);
    for (int i = 0; i < 10; i++) bat_update(&s, 3774, 0);
    TEST_ASSERT_EQUAL(31, bat_state_percent(&s));
    TEST_ASSERT_EQUAL(BAT_EV_RECHECK, bat_update(&s, 4005, 0));  // a jump: held back, nothing changes yet
    TEST_ASSERT_EQUAL(31, bat_state_percent(&s));
    TEST_ASSERT_EQUAL_HEX8(0, bat_state_flags(&s));
    TEST_ASSERT_EQUAL(BAT_EV_CHARGING, bat_update(&s, 4010, 0));  // confirmed 5 s later: a charger
    TEST_ASSERT_TRUE(bat_charging(&s));
    TEST_ASSERT_EQUAL_HEX8(BAT_PCT_UNKNOWN, bat_state_percent(&s));  // never "78 %"
    TEST_ASSERT_EQUAL_HEX8(BAT_FLAG_CHARGING, bat_state_flags(&s));
    for (int v = 4020; v <= 4150; v += 10) TEST_ASSERT_EQUAL(0, bat_update(&s, (uint16_t)v, 0));
    TEST_ASSERT_EQUAL(BAT_EV_RECHECK, bat_update(&s, 3800, 0));  // unplugged: a jump down
    TEST_ASSERT_TRUE(bat_charging(&s));
    TEST_ASSERT_EQUAL(BAT_EV_CHARGING, bat_update(&s, 3795, 0));
    TEST_ASSERT_FALSE(bat_charging(&s));
    TEST_ASSERT_EQUAL(3795, s.mv);                  // starts again from the reading, not from 4.15 V
    TEST_ASSERT_EQUAL(38, bat_state_percent(&s));
}

static void test_battery_load_sag_is_not_a_charger() {
    bat_state_t s;
    bat_init(&s);
    bat_update(&s, 3850, 0);
    TEST_ASSERT_EQUAL(BAT_EV_RECHECK, bat_update(&s, 3700, 0));  // a reading during a camera / radio burst
    TEST_ASSERT_EQUAL(0, bat_update(&s, 3848, 0));               // gone 5 s later: ignored
    TEST_ASSERT_EQUAL(3850, s.mv);
    TEST_ASSERT_FALSE(bat_charging(&s));
    TEST_ASSERT_EQUAL(BAT_EV_RECHECK, bat_update(&s, 3990, 0));  // a spike up that doesn't last
    TEST_ASSERT_EQUAL(0, bat_update(&s, 3852, 0));
    TEST_ASSERT_FALSE(bat_charging(&s));
    TEST_ASSERT_EQUAL(55, bat_state_percent(&s));
}

// 0.9.1 on the tester's glasses (21:08, on battery): "charging" after a hold-to-talk, then 13 % instead of ~31 %.
// A reading during camera / radio load was accepted, so the recovery looked like a charger.
static void test_battery_load_sags_never_fake_a_charger_or_a_level() {
    bat_state_t s;
    bat_init(&s);
    for (int i = 0; i < 10; i++) bat_update(&s, 3780, 0);
    for (int round = 0; round < 3; round++) {
        TEST_ASSERT_EQUAL(0, bat_update(&s, 3725, 0) & BAT_EV_CHARGING);  // sags of every size, then back
        TEST_ASSERT_EQUAL(0, bat_update(&s, 3786, 0) & BAT_EV_CHARGING);
        TEST_ASSERT_EQUAL(0, bat_update(&s, 3786, 0) & BAT_EV_CHARGING);
        bat_update(&s, 3660, 0);
        bat_update(&s, 3784, 0);
        TEST_ASSERT_FALSE(bat_charging(&s));
    }
    TEST_ASSERT_TRUE(bat_state_percent(&s) >= 30);  // never pulled down to a sag
    // Really charging: one sagging reading doesn't end it.
    bat_update(&s, 4000, 0);
    TEST_ASSERT_EQUAL(BAT_EV_CHARGING, bat_update(&s, 4005, 0));
    for (int v = 4010; v <= 4150; v += 10) bat_update(&s, (uint16_t)v, 0);
    TEST_ASSERT_EQUAL(BAT_EV_RECHECK, bat_update(&s, 4100, 0));  // 50 mV under the peak: check again
    TEST_ASSERT_EQUAL(0, bat_update(&s, 4150, 0));               // back: still on the charger
    TEST_ASSERT_TRUE(bat_charging(&s));
}

static void test_battery_unplugging_a_full_cell() {
    bat_state_t s;
    bat_init(&s);
    bat_update(&s, 3900, 0);
    bat_update(&s, 4150, 0);
    TEST_ASSERT_EQUAL(BAT_EV_CHARGING, bat_update(&s, 4180, 0));
    for (int i = 0; i < 5; i++) bat_update(&s, 4200, 0);       // full: the charger holds 4.20 V
    TEST_ASSERT_EQUAL(0, bat_update(&s, 4170, 0));              // off the charger: only 30 mV lower
    TEST_ASSERT_TRUE(bat_charging(&s));
    TEST_ASSERT_EQUAL(BAT_EV_RECHECK, bat_update(&s, 4155, 0));  // 45 mV under the peak: check again
    TEST_ASSERT_EQUAL(BAT_EV_CHARGING, bat_update(&s, 4150, 0));  // still down: unplugged
    TEST_ASSERT_FALSE(bat_charging(&s));
    TEST_ASSERT_EQUAL(95, bat_state_percent(&s));
}

static void test_battery_usb_host_is_external_power() {
    bat_state_t s;
    bat_init(&s);
    TEST_ASSERT_EQUAL(BAT_EV_CHARGING, bat_update(&s, 3300, 1));  // booted on a computer's USB
    TEST_ASSERT_EQUAL_HEX8(BAT_FLAG_CHARGING, bat_state_flags(&s));  // nearly empty, but on power: not "low"
    TEST_ASSERT_EQUAL(0, s.low);
    for (int v = 3320; v <= 3500; v += 20) bat_update(&s, (uint16_t)v, 1);
    TEST_ASSERT_EQUAL(BAT_EV_CHARGING | BAT_EV_LOW, bat_update(&s, 3480, 0));  // USB out, still nearly empty
    TEST_ASSERT_EQUAL(3480, s.mv);
    TEST_ASSERT_EQUAL_HEX8(BAT_FLAG_LOW, bat_state_flags(&s));
}
static void test_battery_report_bytes() {  // same bytes in FramesTest.kt
    TEST_ASSERT_EQUAL_HEX8(0x17, EVT_BATTERY);
    TEST_ASSERT_EQUAL_HEX8(0x17, CMD_BATTERY_READ);
    TEST_ASSERT_EQUAL_HEX32(0x1000, FEAT_BATTERY);
    bat_state_t s;
    bat_init(&s);
    bat_update(&s, 3850, 0);
    uint8_t out[BAT_REPORT_LEN];
    TEST_ASSERT_EQUAL(BAT_REPORT_LEN, bat_pack(&s, out));
    const uint8_t want[] = {0x0A, 0x0F, 55, 0};
    TEST_ASSERT_EQUAL_HEX8_ARRAY(want, out, sizeof want);
    bat_init(&s);
    bat_pack(&s, out);
    const uint8_t unknown[] = {0, 0, 0xFF, BAT_FLAG_UNKNOWN};
    TEST_ASSERT_EQUAL_HEX8_ARRAY(unknown, out, sizeof unknown);
    bat_update(&s, 4005, 1);  // charging: the voltage is sent, the percent isn't
    bat_pack(&s, out);
    const uint8_t charging[] = {0xA5, 0x0F, 0xFF, BAT_FLAG_CHARGING};
    TEST_ASSERT_EQUAL_HEX8_ARRAY(charging, out, sizeof charging);
    TEST_ASSERT_EQUAL_HEX8(0x04, BAT_FLAG_CHARGING);
}

int main(int, char**) {
    UNITY_BEGIN();
    RUN_TEST(test_crc32_check_value);
    RUN_TEST(test_adpcm_matches_golden_vectors);
    RUN_TEST(test_adpcm_lost_block_does_not_corrupt_next);
    RUN_TEST(test_tof_median_spread_and_flags);
    RUN_TEST(test_tof_too_few_valid_is_invalid);
    RUN_TEST(test_tof_range_limits);
    RUN_TEST(test_image_header_v2_bytes);
    RUN_TEST(test_audio_header_roundtrip_and_bytes);
    RUN_TEST(test_caps_bytes);
    RUN_TEST(test_seq_wraparound);
    RUN_TEST(test_prox_wire_bytes);
    RUN_TEST(test_prox_config_validity);
    RUN_TEST(test_prox_zones_default_thresholds);
    RUN_TEST(test_prox_hysteresis_no_flicker);
    RUN_TEST(test_prox_median_ignores_single_spike);
    RUN_TEST(test_prox_no_target_is_clear_not_fault);
    RUN_TEST(test_prox_critical_needs_n_consecutive_filtered);
    RUN_TEST(test_prox_reprompt_needs_leave_zone_and_cooldown);
    RUN_TEST(test_prox_approach_escalates_but_never_to_critical);
    RUN_TEST(test_prox_faults_reinit_and_recovery);
    RUN_TEST(test_prompt_mic_never_opens_while_the_speaker_plays);
    RUN_TEST(test_prompt_listen_window_length);
    RUN_TEST(test_prompt_answers);
    RUN_TEST(test_prompt_silent_phone_times_out);
    RUN_TEST(test_prompt_tap_is_yes_in_every_phase);
    RUN_TEST(test_prompt_without_phone_is_siren_only);
    RUN_TEST(test_prompt_holds_beeps_until_the_mic_has_closed);
    RUN_TEST(test_prox_beep_rates);
    RUN_TEST(test_button_tap_double_triple_hold);
    RUN_TEST(test_triple_tap_and_hold_cancel_the_prompt);
    RUN_TEST(test_double_tap_means_nothing_to_the_prompt);
    RUN_TEST(test_hold_does_not_hit_the_question_cap_at_once);
    RUN_TEST(test_prox_old_reading_does_not_skip_the_cooldown);
    RUN_TEST(test_protocol_0_8_numbers);
    RUN_TEST(test_menu_taps_select_and_hold_does_nothing);
    RUN_TEST(test_menu_always_ends);
    RUN_TEST(test_menu_mic_waits_for_a_silent_speaker);
    RUN_TEST(test_jpeg_size_from_the_picture);
    RUN_TEST(test_photos_are_not_mirrored_on_either_sensor);
    RUN_TEST(test_battery_percent_curve);
    RUN_TEST(test_battery_low_once_with_hysteresis);
    RUN_TEST(test_battery_charger_is_charging_not_a_level);
    RUN_TEST(test_battery_load_sag_is_not_a_charger);
    RUN_TEST(test_battery_load_sags_never_fake_a_charger_or_a_level);
    RUN_TEST(test_battery_unplugging_a_full_cell);
    RUN_TEST(test_battery_usb_host_is_external_power);
    RUN_TEST(test_battery_report_bytes);
    return UNITY_END();
}
