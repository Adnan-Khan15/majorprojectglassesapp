// Proximity mode (Phase 4): turns a stream of fast VL53L0X readings into a beep zone,
// a critical-alert latch and sensor-fault decisions. Pure C, no hardware: the board's
// src/proximity.cpp feeds it samples and acts on the result; test/test_core tests it.
//
//   filtered  = median of the last 3 readings ("no target" counts as far away)
//   zone      = thresholds with hysteresis (closer at the threshold, back out only past
//               threshold + hyst), so a reading sitting on a boundary can't flicker
//   approach  = closing speed over the last ~250 ms; above approach_mm_s a SLOW or MEDIUM
//               zone is raised one step (never beyond FAST: only the real filtered distance
//               can enter CRITICAL)
//   critical  = debounce_n consecutive filtered readings below critical_mm -> one prompt.
//               After the wearer's choice the next prompt needs BOTH the distance back past
//               critical_mm + hyst AND cooldown_ms since the last prompt began.
//   faults    = consecutive timeouts / I2C errors: fault once at fault_after, sensor
//               re-init at every reinit_after-th failure, "recovered" at the next good reading.
#pragma once
#include <stdint.h>
#include "tof_filter.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    PROX_ZONE_CLEAR = 0,     // silent
    PROX_ZONE_SLOW = 1,      // ~1 beep/s
    PROX_ZONE_MEDIUM = 2,    // ~3 beeps/s
    PROX_ZONE_FAST = 3,      // ~6 beeps/s, higher pitch
    PROX_ZONE_CRITICAL = 4,  // fastest beeps; may raise a critical prompt
} prox_zone_t;

/** Latch for the critical prompt. */
typedef enum {
    PROX_LATCH_ARMED = 0,    // a critical approach will raise a prompt
    PROX_LATCH_PENDING = 1,  // critical reached; alert not played yet (waits for speech / recording)
    PROX_LATCH_PROMPT = 2,   // alert played; decision window running
    PROX_LATCH_WAIT = 3,     // choice made; waits for leave-zone AND cooldown
} prox_latch_t;

/** How a prompt ended (also the EVT_PROX_ALERT phase numbers 1-4). */
typedef enum {
    PROX_CHOICE_SHOW = 1,     // single tap: photo + distance, described
    PROX_CHOICE_IGNORE = 2,   // double tap
    PROX_CHOICE_TIMEOUT = 3,  // decision window ran out
    PROX_CHOICE_CANCEL = 4,   // triple tap (mode toggled off), hold (question), or the object left before the alert
} prox_choice_t;

/** Button gestures, from button_seq.h, as the prompt sees them. */
typedef enum { PROX_BTN_TAP = 1, PROX_BTN_DOUBLE = 2, PROX_BTN_TRIPLE = 3, PROX_BTN_HOLD = 4 } prox_btn_t;

#define PROX_FAR_MM 8190            // "no target": what the VL53L0X reports, and how the filter stores it
#define PROX_PROMPT_MAX_FACTOR 3    // a prompt never lasts longer than 3 x decision_ms, even with speech
#define PROX_SPEED_SPAN_MIN_MS 150  // closing speed is measured over at least this much time
#define PROX_HISTORY 8

typedef struct {
    uint16_t slow_mm;        // closer than this: SLOW (default 1200)
    uint16_t medium_mm;      // MEDIUM (700)
    uint16_t fast_mm;        // FAST (400)
    uint16_t critical_mm;    // CRITICAL (250)
    uint16_t hyst_mm;        // 50
    uint8_t debounce_n;      // consecutive filtered readings below critical_mm (3)
    uint16_t cooldown_ms;    // 10000
    uint16_t approach_mm_s;  // 1500; 0 = no approach escalation
    uint16_t decision_ms;    // 5000: decision window (counts only time without speech)
    uint8_t fault_after;     // 5 consecutive failures -> fault
    uint8_t reinit_after;    // every 10th consecutive failure -> re-init the sensor
} prox_config_t;

typedef struct {
    uint16_t win[3];
    uint8_t win_n, win_pos;
    uint16_t filtered_mm;
    prox_zone_t dist_zone;   // from the filtered distance only (with hysteresis)
    prox_zone_t zone;        // after approach escalation (what the beeper uses)
    int32_t speed_mm_s;      // closing speed, positive = getting closer; 0 when unknown
    uint16_t hist_mm[PROX_HISTORY];
    uint32_t hist_ms[PROX_HISTORY];
    uint8_t hist_n, hist_pos;
    uint8_t below_count;
    prox_latch_t latch;
    uint32_t prompt_at_ms;   // when the current / last prompt began
    uint32_t window_used_ms; // decision time used (paused time not counted)
    uint32_t window_last_ms;
    uint8_t left_zone;       // since the last choice: was the distance past critical + hyst?
    uint16_t fail_count;     // consecutive timeouts / I2C errors (saturates at 60000)
    uint8_t faulted;
    uint8_t beeping;         // a beep zone is active (first beep plays at once)
    uint32_t last_beep_ms;
} prox_state_t;

typedef struct {
    prox_zone_t zone;
    uint16_t filtered_mm;    // PROX_FAR_MM = clear path / no target
    int32_t speed_mm_s;
    uint8_t zone_changed;
    uint8_t enter_critical;  // one-shot: a prompt is now PENDING
    uint8_t fault;           // one-shot: play the fault earcon, tell the phone
    uint8_t recovered;       // one-shot: good readings again after a fault
    uint8_t reinit;          // re-initialise the sensor now
} prox_out_t;

typedef struct { uint16_t interval_ms, hz, ms; } prox_beep_t;

void prox_default_config(prox_config_t* c);
/** 1 if usable: slow > medium > fast > critical, gaps wider than hyst, values in range. */
int prox_config_valid(const prox_config_t* c);

void prox_init(prox_state_t* s);
/** One reading (as classified by tof_classify) at board time now_ms. */
prox_out_t prox_update(prox_state_t* s, const prox_config_t* c, tof_sample_t sample, uint32_t now_ms);

/** The alert has been played: start the decision window. Only from PENDING. */
void prox_prompt_begin(prox_state_t* s, uint32_t now_ms);
/** Advances the decision window. paused = speech playing. Returns 1 when it timed out. */
int prox_prompt_tick(prox_state_t* s, const prox_config_t* c, uint32_t now_ms, int paused);
/** Ends a PENDING / PROMPT prompt with this choice (-> WAIT). No-op otherwise. */
void prox_resolve(prox_state_t* s, prox_choice_t choice, uint32_t now_ms);
/** 1 while a prompt is PENDING or PROMPT. */
int prox_prompt_active(const prox_state_t* s);
/** What a button gesture means while a prompt is active; 0 if it isn't one of the prompt's gestures. */
prox_choice_t prox_choice_for(prox_btn_t b);

/** Beep pattern for a zone (interval 0 = silent). */
prox_beep_t prox_beep_for(prox_zone_t z);
/** 1 if a beep should start now (records it). Call only when beeps are allowed (not paused). */
int prox_beep_due(prox_state_t* s, uint32_t now_ms);

#ifdef __cplusplus
}
#endif
