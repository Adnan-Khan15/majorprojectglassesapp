#include "prox_mode.h"
#include <Arduino.h>
#include "ble_link.h"
#include "glasses_frames.h"
#include "settings.h"
#include "speaker.h"
#include "tof.h"

namespace prox {

struct Reading { tof_sample_t s; uint32_t t; };

static QueueHandle_t q = nullptr;
static TaskHandle_t task = nullptr;
static volatile bool active = false;      // mode on: the task ranges
static volatile bool reinitWanted = false;
static uint8_t lastSource = PROX_SRC_BOOT;
static prox_config_t cfg;
static prox_state_t st;
static uint16_t reinits = 0;
static uint32_t simUntil = 0;
static uint16_t simMm = 0;
static uint32_t liveUntil = 0, lastLivePrint = 0;

static const char* zoneName(prox_zone_t z) {
    static const char* n[] = {"CLEAR", "SLOW", "MEDIUM", "FAST", "CRITICAL"};
    return z <= PROX_ZONE_CRITICAL ? n[z] : "?";
}

static void rangingTask(void*) {
    for (;;) {
        if (!active) { ulTaskNotifyTake(pdTRUE, portMAX_DELAY); continue; }
        if (reinitWanted) { reinitWanted = false; tof::reinit(); }
        uint16_t budget = settings::get().proxBudgetMs;
        vTaskDelay(pdMS_TO_TICKS(budget > 8 ? budget - 5 : 3));  // sleep through most of the measurement
        tof_sample_t s = tof::readContinuous(budget * 3u + 30);
        if (!active) continue;
        Reading r = {s, millis()};
        if (xQueueSend(q, &r, 0) != pdTRUE) {  // main loop busy (e.g. a photo): keep the newest
            Reading old;
            xQueueReceive(q, &old, 0);
            xQueueSend(q, &r, 0);
        }
        if (s.status == TOF_RAW_TIMEOUT) vTaskDelay(pdMS_TO_TICKS(100));  // dead sensor: don't spin
    }
}

void begin() {
    settings::toProxConfig(settings::get(), &cfg);
    prox_init(&st);
    q = xQueueCreate(16, sizeof(Reading));
    xTaskCreatePinnedToCore(rangingTask, "prox", 4096, nullptr, 2, &task, 1);
    Serial.printf("[PROX] proximity mode OFF (always off at boot). Zones <%u/<%u/<%u/<%u mm, hyst %u mm, N=%u, "
                  "cooldown %u s, approach %u mm/s, budget %u ms\n",
                  cfg.slow_mm, cfg.medium_mm, cfg.fast_mm, cfg.critical_mm, cfg.hyst_mm, cfg.debounce_n,
                  cfg.cooldown_ms / 1000, cfg.approach_mm_s, settings::get().proxBudgetMs);
}

bool on() { return active; }

void sendState() {
    uint8_t p[2] = {(uint8_t)(active ? 1 : 0), lastSource};
    ble::sendEvent(EVT_PROX_STATE, p, 2);
}

static void sendAlert(uint8_t phase, uint16_t mm) {
    uint8_t p[3];
    p[0] = phase;
    put_u16(p + 1, mm);
    ble::sendEvent(EVT_PROX_ALERT, p, 3);
}

static void sendZone(const prox_out_t& o) {
    uint8_t p[5];
    p[0] = (uint8_t)o.zone;
    put_u16(p + 1, o.filtered_mm);
    int32_t v = o.speed_mm_s < -32768 ? -32768 : (o.speed_mm_s > 32767 ? 32767 : o.speed_mm_s);
    put_u16(p + 3, (uint16_t)(int16_t)v);
    ble::sendEvent(EVT_PROX_ZONE, p, 5);
}

static void sendFault(bool fault) {
    uint8_t p[5];
    p[0] = fault ? 1 : 0;
    put_u16(p + 1, st.fail_count);
    put_u16(p + 3, reinits);
    ble::sendEvent(EVT_TOF_FAULT, p, 5);
}

void setOn(bool want, uint8_t source) {
    if (want == active) { lastSource = source; sendState(); return; }
    if (!want && promptActive()) resolve(PROX_CHOICE_CANCEL);
    lastSource = source;
    if (want) {
        settings::toProxConfig(settings::get(), &cfg);
        prox_init(&st);
        xQueueReset(q);
        active = true;
        tof::startContinuous(settings::get().proxBudgetMs);
        xTaskNotifyGive(task);
        speaker::earcon(speaker::Earcon::ProxOn);
    } else {
        active = false;
        tof::stopContinuous();  // the sensor stops ranging: no power spent on it
        xQueueReset(q);
        prox_init(&st);
        simUntil = 0;
        speaker::earcon(speaker::Earcon::ProxOff);
    }
    static const char* src[] = {"boot", "triple tap", "phone", "console"};
    Serial.printf("[PROX] proximity mode %s (%s)\n", active ? "ON" : "OFF", source <= 3 ? src[source] : "?");
    sendState();
}

bool promptActive() { return prox_prompt_active(&st); }
bool promptShown() { return prox_prompt_shown(&st); }
bool listening() { return st.latch == PROX_LATCH_LISTEN; }

void listenBegin() {
    prox_listen_begin(&st, millis());
    Serial.printf("[PROX] listening for yes / no (%u s)\n", cfg.listen_ms / 1000);
}

void asked() {
    Serial.printf("[PROX] phone: question finished%s\n", st.latch == PROX_LATCH_PROMPT ? "" : " (no prompt open: ignored)");
    prox_prompt_asked(&st);
}

void answer(uint8_t a) {
    static const char* names[] = {"nothing recognised", "YES", "NO"};
    Serial.printf("[PROX] phone heard: %s%s\n", a <= PROX_ANSWER_NO ? names[a] : "?",
                  st.latch == PROX_LATCH_ANSWER ? "" : " (no answer awaited: ignored)");
    prox_prompt_answer(&st, a <= PROX_ANSWER_NO ? (prox_answer_t)a : PROX_ANSWER_NONE);
}

static const char* choiceName(prox_choice_t c) {
    switch (c) {
        case PROX_CHOICE_SHOW: return "SHOW";
        case PROX_CHOICE_CANCEL: return "CANCELLED";
        case PROX_CHOICE_NO: return "IGNORED (said no)";
        case PROX_CHOICE_NO_ANSWER: return "IGNORED (no answer)";
    }
    return "?";
}

void resolve(prox_choice_t choice) {
    if (!prox_prompt_active(&st)) return;
    bool shown = prox_prompt_shown(&st);
    prox_resolve(&st, choice, millis());
    if (shown) {
        Serial.printf("[PROX] critical prompt %s at %u mm, %lu ms after the alert\n", choiceName(choice), st.filtered_mm,
                      (unsigned long)(millis() - st.prompt_at_ms));
    } else {
        Serial.printf("[PROX] critical prompt %s at %u mm (before the alert)\n", choiceName(choice), st.filtered_mm);
    }
    if (shown) sendAlert((uint8_t)choice, st.filtered_mm);
}

prox_act_t poll(bool buttonDown, bool gesture, bool recording) {
    if (!q) return PROX_ACT_NONE;
    uint32_t now = millis();
    Reading r;
    while (xQueueReceive(q, &r, 0) == pdTRUE) {
        if (simUntil && (int32_t)(r.t - simUntil) < 0) r.s = tof_classify(simMm, 0);
        prox_out_t o = prox_update(&st, &cfg, r.s, r.t);
        if (o.zone_changed) {
            Serial.printf("[PROX] zone %s (%u mm, closing %ld mm/s)\n", zoneName(o.zone), o.filtered_mm, (long)o.speed_mm_s);
            sendZone(o);
        }
        if (liveUntil && (int32_t)(now - liveUntil) < 0 && r.t - lastLivePrint >= 100) {
            lastLivePrint = r.t;
            Serial.printf("[PROX] live: raw %u (%s)  filtered %u mm  zone %s  closing %ld mm/s  latch %d\n", r.s.mm,
                          r.s.status == TOF_RAW_OK ? "ok" : (r.s.status == TOF_RAW_TIMEOUT ? "TIMEOUT" : "no target"),
                          o.filtered_mm, zoneName(o.zone), (long)o.speed_mm_s, (int)st.latch);
        }
        if (o.fault) {
            Serial.printf("[PROX] !! ToF sensor fault: %u consecutive failed readings\n", st.fail_count);
            speaker::earcon(speaker::Earcon::SensorFault);
            sendFault(true);
        }
        if (o.reinit) {
            reinits++;
            reinitWanted = true;
            Serial.printf("[PROX] re-initialising the ToF sensor (attempt %u)\n", reinits);
        }
        if (o.recovered) {
            Serial.printf("[PROX] ToF sensor recovered after %u re-init(s)\n", reinits);
            sendFault(false);
        }
        if (o.enter_critical) Serial.printf("[PROX] CRITICAL: %u readings below %u mm (now %u mm)\n", cfg.debounce_n, cfg.critical_mm, o.filtered_mm);
    }
    if (!active) return PROX_ACT_NONE;

    // Critical prompt. Speech outranks the alert: it waits for speech / recording / a held button.
    if (st.latch == PROX_LATCH_PENDING && !speaker::speaking() && !recording && !buttonDown) {
        if (st.dist_zone == PROX_ZONE_CRITICAL) {
            speaker::earcon(speaker::Earcon::ProxAlert);
            bool phone = ble::imagesReady();
            prox_prompt_begin(&st, phone, now);
            Serial.printf("[PROX] critical alert at %u mm: %s\n", st.filtered_mm,
                          phone ? "the phone asks; say yes or tap = show" : "phone not connected, siren only");
            sendAlert(PROX_ALERT_PROMPT, st.filtered_mm);
        } else {
            resolve(PROX_CHOICE_CANCEL);  // the object went away before the alert could play
        }
    }
    prox_prompt_in_t in = {ble::imagesReady(), speaker::speaking(), !speaker::busy(), gesture};
    prox_act_t act = prox_prompt_step(&st, &cfg, now, in);
    switch (act) {
        case PROX_ACT_EARCON: speaker::earcon(speaker::Earcon::Listening); break;
        case PROX_ACT_SHOW: resolve(PROX_CHOICE_SHOW); break;
        case PROX_ACT_NO: resolve(PROX_CHOICE_NO); break;
        case PROX_ACT_NO_ANSWER: resolve(PROX_CHOICE_NO_ANSWER); break;
        default: break;
    }

    // Beeps: lowest priority.
    bool paused = buttonDown || recording || speaker::busy() || prox_beeps_held(&st);
    if (!paused && prox_beep_due(&st, now)) {
        prox_beep_t b = prox_beep_for(st.zone);
        speaker::tone(b.hz, b.ms);
    }
    return act;
}

bool applyWire(const uint8_t* p, size_t n) {
    prox_wire_t w;
    if (prox_wire_unpack(p, n, &w) != 0) return false;
    Settings s = settings::get();
    s.proxSlowMm = w.slow_mm; s.proxMediumMm = w.medium_mm; s.proxFastMm = w.fast_mm;
    s.proxCriticalMm = w.critical_mm; s.proxHystMm = w.hyst_mm; s.proxDebounceN = w.debounce_n;
    s.proxCooldownS = w.cooldown_s; s.proxApproachMmS = w.approach_mm_s; s.proxListenS = w.listen_s;
    s.proxBudgetMs = w.budget_ms;
    prox_config_t c;
    settings::toProxConfig(s, &c);
    if (!prox_config_valid(&c) || w.budget_ms < 20 || w.budget_ms > 100) {
        Serial.println("[PROX] proximity settings from the phone REJECTED (thresholds must decrease by more than the hysteresis)");
        return false;
    }
    bool budgetChanged = s.proxBudgetMs != settings::get().proxBudgetMs;
    settings::get() = s;
    settings::save();
    cfg = c;
    if (active && budgetChanged) tof::startContinuous(s.proxBudgetMs);
    Serial.printf("[PROX] settings: <%u/<%u/<%u/<%u mm, hyst %u, N=%u, cooldown %u s, approach %u mm/s, listen %u s, budget %u ms\n",
                  c.slow_mm, c.medium_mm, c.fast_mm, c.critical_mm, c.hyst_mm, c.debounce_n, w.cooldown_s,
                  c.approach_mm_s, w.listen_s, w.budget_ms);
    return true;
}

void applySettings() {
    settings::toProxConfig(settings::get(), &cfg);
    if (active) tof::startContinuous(settings::get().proxBudgetMs);
}

void simulateCritical(uint32_t ms) {
    if (!active) setOn(true, PROX_SRC_CONSOLE);
    simMm = cfg.critical_mm > 100 ? cfg.critical_mm - 50 : 50;
    simUntil = millis() + ms;
    Serial.printf("[PROX] (simulated) readings replaced by %u mm for %lu ms\n", simMm, (unsigned long)ms);
}

void live(uint16_t seconds) {
    if (!active) Serial.println("[PROX] mode is OFF: nothing to show (type: beeper on)");
    liveUntil = millis() + seconds * 1000UL;
    lastLivePrint = 0;
}

void printStatus() {
    Serial.printf("[PROX] mode %s; zone %s, filtered %u mm, closing %ld mm/s, latch %d, %u consecutive failures, %u re-inits\n",
                  active ? "ON" : "OFF", zoneName(st.zone), st.filtered_mm, (long)st.speed_mm_s, (int)st.latch,
                  st.fail_count, reinits);
}

}  // namespace prox
