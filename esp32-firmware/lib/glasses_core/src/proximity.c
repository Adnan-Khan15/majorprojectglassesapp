#include "proximity.h"
#include <string.h>

void prox_default_config(prox_config_t* c) {
    c->slow_mm = 1200;
    c->medium_mm = 700;
    c->fast_mm = 400;
    c->critical_mm = 250;
    c->hyst_mm = 50;
    c->debounce_n = 3;
    c->cooldown_ms = 10000;
    c->approach_mm_s = 1500;
    c->decision_ms = 5000;
    c->fault_after = 5;
    c->reinit_after = 10;
}

int prox_config_valid(const prox_config_t* c) {
    if (c->hyst_mm > 200) return 0;
    if (c->critical_mm < 50 || c->slow_mm > TOF_MAX_MM) return 0;
    // Each band must be wider than the hysteresis, or two boundaries' hysteresis overlap.
    if (c->slow_mm <= c->medium_mm + c->hyst_mm) return 0;
    if (c->medium_mm <= c->fast_mm + c->hyst_mm) return 0;
    if (c->fast_mm <= c->critical_mm + c->hyst_mm) return 0;
    if (c->debounce_n < 1 || c->debounce_n > 10) return 0;
    if (c->cooldown_ms < 1000 || c->cooldown_ms > 60000) return 0;
    if (c->approach_mm_s != 0 && (c->approach_mm_s < 300 || c->approach_mm_s > 5000)) return 0;
    if (c->decision_ms < 2000 || c->decision_ms > 30000) return 0;
    if (c->fault_after < 1 || c->reinit_after < 1) return 0;
    return 1;
}

void prox_init(prox_state_t* s) {
    memset(s, 0, sizeof *s);
    s->filtered_mm = PROX_FAR_MM;
    s->dist_zone = PROX_ZONE_CLEAR;
    s->zone = PROX_ZONE_CLEAR;
    s->latch = PROX_LATCH_ARMED;
}

static uint16_t median3(const uint16_t* w, uint8_t n) {
    if (n == 1) return w[0];
    if (n == 2) return w[0] > w[1] ? w[0] : w[1];  // the farther one: never alarm on a single reading
    uint16_t a = w[0], b = w[1], c = w[2];
    if (a > b) { uint16_t t = a; a = b; b = t; }
    if (b > c) { uint16_t t = b; b = c; c = t; }
    if (a > b) { uint16_t t = a; a = b; b = t; }
    return b;
}

/** Zone from distance with hysteresis around the current zone. */
static prox_zone_t zone_for(const prox_config_t* c, prox_zone_t cur, uint16_t mm) {
    const uint16_t th[4] = {c->slow_mm, c->medium_mm, c->fast_mm, c->critical_mm};  // entry into zone 1..4
    prox_zone_t z = PROX_ZONE_CLEAR;
    for (int i = 0; i < 4; i++) {
        // Entering a closer zone than the current one: strictly below its threshold.
        // Staying in (or above) the current zone: until past threshold + hyst.
        uint32_t limit = (i + 1 <= (int)cur) ? (uint32_t)th[i] + c->hyst_mm : th[i];
        if (mm < limit) z = (prox_zone_t)(i + 1);
        else break;
    }
    return z;
}

static void reset_speed(prox_state_t* s) {
    s->hist_n = 0;
    s->hist_pos = 0;
    s->speed_mm_s = 0;
}

static void update_speed(prox_state_t* s, uint16_t mm, uint32_t now) {
    if (mm >= PROX_FAR_MM) { reset_speed(s); return; }
    s->hist_mm[s->hist_pos] = mm;
    s->hist_ms[s->hist_pos] = now;
    s->hist_pos = (uint8_t)((s->hist_pos + 1) % PROX_HISTORY);
    if (s->hist_n < PROX_HISTORY) s->hist_n++;
    // oldest entry still in the ring
    uint8_t oldest = (uint8_t)((s->hist_pos + PROX_HISTORY - s->hist_n) % PROX_HISTORY);
    uint32_t span = now - s->hist_ms[oldest];
    if (span > 2000) { reset_speed(s); return; }  // stale history (e.g. after a long capture)
    if (span < PROX_SPEED_SPAN_MIN_MS) { s->speed_mm_s = 0; return; }
    s->speed_mm_s = ((int32_t)s->hist_mm[oldest] - (int32_t)mm) * 1000 / (int32_t)span;
}

prox_out_t prox_update(prox_state_t* s, const prox_config_t* c, tof_sample_t sample, uint32_t now) {
    prox_out_t o;
    memset(&o, 0, sizeof o);
    prox_zone_t before = s->zone;

    if (sample.status == TOF_RAW_TIMEOUT) {
        if (s->fail_count < 60000) s->fail_count++;
        if (s->fail_count == c->fault_after && !s->faulted) {
            s->faulted = 1;
            o.fault = 1;
        }
        if (s->fail_count >= c->reinit_after && (s->fail_count - c->reinit_after) % c->reinit_after == 0) o.reinit = 1;
        if (s->faulted) {
            // A broken sensor can't say anything about the path: no beeps, no new prompts.
            s->win_n = 0;
            s->filtered_mm = PROX_FAR_MM;
            s->dist_zone = s->zone = PROX_ZONE_CLEAR;
            s->below_count = 0;
            reset_speed(s);
        }
    } else {
        if (s->faulted) o.recovered = 1;
        s->faulted = 0;
        s->fail_count = 0;
        // Out of range / no target = clear path, not an error.
        uint16_t mm = sample.status == TOF_RAW_OK ? sample.mm : PROX_FAR_MM;
        if (mm > PROX_FAR_MM) mm = PROX_FAR_MM;
        s->win[s->win_pos] = mm;
        s->win_pos = (uint8_t)((s->win_pos + 1) % 3);
        if (s->win_n < 3) s->win_n++;
        uint16_t w[3];
        for (uint8_t i = 0; i < s->win_n; i++) w[i] = s->win[i];
        s->filtered_mm = median3(w, s->win_n);
        update_speed(s, s->filtered_mm, now);

        s->dist_zone = zone_for(c, s->dist_zone, s->filtered_mm);
        prox_zone_t z = s->dist_zone;
        // Fast approach: one zone up, but never into CRITICAL (only the real distance enters it).
        if (c->approach_mm_s && s->speed_mm_s > (int32_t)c->approach_mm_s &&
            (z == PROX_ZONE_SLOW || z == PROX_ZONE_MEDIUM)) {
            z = (prox_zone_t)(z + 1);
        }
        s->zone = z;

        if (s->filtered_mm < c->critical_mm) {
            if (s->below_count < 255) s->below_count++;
        } else {
            s->below_count = 0;
        }
        if (s->latch == PROX_LATCH_WAIT) {
            if (s->filtered_mm > (uint32_t)c->critical_mm + c->hyst_mm) s->left_zone = 1;
            if (s->left_zone && now - s->prompt_at_ms >= c->cooldown_ms) {
                s->latch = PROX_LATCH_ARMED;
                s->left_zone = 0;
            }
        }
        if (s->latch == PROX_LATCH_ARMED && s->below_count >= c->debounce_n) {
            s->latch = PROX_LATCH_PENDING;
            s->prompt_at_ms = now;
            o.enter_critical = 1;
        }
    }

    o.zone = s->zone;
    o.filtered_mm = s->filtered_mm;
    o.speed_mm_s = s->speed_mm_s;
    o.zone_changed = s->zone != before;
    return o;
}

void prox_prompt_begin(prox_state_t* s, uint32_t now) {
    if (s->latch != PROX_LATCH_PENDING) return;
    s->latch = PROX_LATCH_PROMPT;
    s->prompt_at_ms = now;
    s->window_used_ms = 0;
    s->window_last_ms = now;
}

int prox_prompt_tick(prox_state_t* s, const prox_config_t* c, uint32_t now, int paused) {
    if (s->latch != PROX_LATCH_PROMPT) return 0;
    if (!paused) s->window_used_ms += now - s->window_last_ms;
    s->window_last_ms = now;
    if (s->window_used_ms >= c->decision_ms) return 1;
    return now - s->prompt_at_ms >= (uint32_t)c->decision_ms * PROX_PROMPT_MAX_FACTOR;
}

void prox_resolve(prox_state_t* s, prox_choice_t choice, uint32_t now) {
    (void)choice;
    if (s->latch != PROX_LATCH_PENDING && s->latch != PROX_LATCH_PROMPT) return;
    if (s->latch == PROX_LATCH_PENDING) s->prompt_at_ms = now;  // never played: cooldown from now
    s->latch = PROX_LATCH_WAIT;
    s->left_zone = 0;
}

int prox_prompt_active(const prox_state_t* s) {
    return s->latch == PROX_LATCH_PENDING || s->latch == PROX_LATCH_PROMPT;
}

prox_choice_t prox_choice_for(prox_btn_t b) {
    switch (b) {
        case PROX_BTN_TAP: return PROX_CHOICE_SHOW;
        case PROX_BTN_DOUBLE: return PROX_CHOICE_IGNORE;
        case PROX_BTN_TRIPLE: return PROX_CHOICE_CANCEL;  // and the mode toggles (off)
        case PROX_BTN_HOLD: return PROX_CHOICE_CANCEL;    // and the question starts
    }
    return (prox_choice_t)0;
}

prox_beep_t prox_beep_for(prox_zone_t z) {
    prox_beep_t b = {0, 0, 0};
    switch (z) {
        case PROX_ZONE_CLEAR: break;
        case PROX_ZONE_SLOW: b.interval_ms = 1000; b.hz = 880; b.ms = 40; break;
        case PROX_ZONE_MEDIUM: b.interval_ms = 333; b.hz = 880; b.ms = 40; break;
        case PROX_ZONE_FAST: b.interval_ms = 167; b.hz = 1320; b.ms = 35; break;
        case PROX_ZONE_CRITICAL: b.interval_ms = 125; b.hz = 1760; b.ms = 30; break;
    }
    return b;
}

int prox_beep_due(prox_state_t* s, uint32_t now) {
    prox_beep_t b = prox_beep_for(s->zone);
    if (!b.interval_ms) { s->beeping = 0; return 0; }
    if (!s->beeping || now - s->last_beep_ms >= b.interval_ms) {
        s->beeping = 1;
        s->last_beep_ms = now;
        return 1;
    }
    return 0;
}
