#include "menu_mode.h"
#include <string.h>

static uint32_t clamp_s(uint8_t s, uint8_t max) { return (s < 1 ? 1u : (s > max ? max : s)) * 1000u; }

void menu_init(menu_state_t* m) { memset(m, 0, sizeof *m); }

void menu_start(menu_state_t* m, uint32_t now_ms, uint8_t timeout_s) {
    menu_init(m);
    m->on = 1;
    m->started_ms = now_ms;
    m->timeout_ms = clamp_s(timeout_s, MENU_MAX_S);
}

void menu_stop(menu_state_t* m) { menu_init(m); }

void menu_listen(menu_state_t* m, uint8_t seconds) {
    if (!m->on || m->listening) return;
    m->want_mic = 1;
    m->listen_ms = clamp_s(seconds, MENU_LISTEN_MAX_S);
}

void menu_listen_begin(menu_state_t* m, uint32_t now_ms) {
    m->want_mic = 0;
    m->listening = 1;
    m->listen_from_ms = now_ms;
}

uint8_t menu_taps(btn_action_t a) {
    switch (a) {
        case BTN_TAP: return 1;
        case BTN_DOUBLE: return 2;
        case BTN_TRIPLE: return 3;
        default: return 0;
    }
}

menu_end_t menu_should_end(const menu_state_t* m, uint32_t now_ms, int connected, int critical) {
    if (!m->on) return MENU_END_NONE;
    if (critical) return MENU_END_ALERT;
    if (!connected) return MENU_END_LINK;
    if (now_ms - m->started_ms >= m->timeout_ms) return MENU_END_TIMEOUT;
    return MENU_END_NONE;
}

menu_act_t menu_step(menu_state_t* m, uint32_t now_ms, int speaker_idle, int gesture) {
    if (!m->on) return MENU_ACT_NONE;
    if (m->listening) {
        if (gesture || now_ms - m->listen_from_ms >= m->listen_ms) { m->listening = 0; return MENU_ACT_CLOSE_MIC; }
        return MENU_ACT_NONE;
    }
    if (m->want_mic && speaker_idle && !gesture) return MENU_ACT_OPEN_MIC;  // until menu_listen_begin
    return MENU_ACT_NONE;
}
