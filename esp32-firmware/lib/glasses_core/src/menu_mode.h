// The spoken language menu. While it is on, the button only selects (1, 2 or 3 taps): no
// photo, no proximity toggle, no question. It always ends by itself (choice, timeout, phone
// gone, or a critical proximity alert), so the button can't stay captured. Pure C (host-tested).
//
// The phone runs the conversation: it speaks the question, then asks for a listen window
// (CMD_MENU_LISTEN). The mic only opens once the speaker is silent.
#pragma once
#include <stdint.h>
#include "button_seq.h"

#ifdef __cplusplus
extern "C" {
#endif

#define MENU_MAX_S 120        // longest timeout the phone can ask for
#define MENU_LISTEN_MAX_S 8

/** Why the menu ended (EVT_MENU value with phase MENU_ENDED). */
typedef enum {
    MENU_END_NONE = 0,
    MENU_END_PHONE = 1,       // the phone is done with it
    MENU_END_TIMEOUT = 2,
    MENU_END_LINK = 3,        // phone disconnected (never sent, only logged)
    MENU_END_ALERT = 4,       // a critical proximity alert took over
} menu_end_t;

typedef enum { MENU_ACT_NONE = 0, MENU_ACT_OPEN_MIC, MENU_ACT_CLOSE_MIC } menu_act_t;

typedef struct {
    uint8_t on;
    uint8_t want_mic;         // listen asked for, waiting for a silent speaker
    uint8_t listening;
    uint32_t started_ms, timeout_ms;
    uint32_t listen_ms, listen_from_ms;
} menu_state_t;

void menu_init(menu_state_t* m);
/** Starts (or restarts) the menu. timeout_s is clamped to 1..MENU_MAX_S. */
void menu_start(menu_state_t* m, uint32_t now_ms, uint8_t timeout_s);
void menu_stop(menu_state_t* m);
/** Asks for a listen window; seconds clamped to 1..MENU_LISTEN_MAX_S. Ignored when the menu is off. */
void menu_listen(menu_state_t* m, uint8_t seconds);
/** The mic stream has started. */
void menu_listen_begin(menu_state_t* m, uint32_t now_ms);
/** Taps (1-3) a gesture selects; 0 = it means nothing here (hold). Only meaningful while on. */
uint8_t menu_taps(btn_action_t a);
/** MENU_END_NONE, or why the menu must end now. The caller then closes the mic and calls menu_stop. */
menu_end_t menu_should_end(const menu_state_t* m, uint32_t now_ms, int connected, int critical);
/** Mic decisions. gesture = a press whose meaning isn't decided yet (closes an open window: taps win). */
menu_act_t menu_step(menu_state_t* m, uint32_t now_ms, int speaker_idle, int gesture);

#ifdef __cplusplus
}
#endif
