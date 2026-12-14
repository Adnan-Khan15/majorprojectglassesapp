// Button gestures from a debounced level: tap, double tap, triple tap, hold. Pure C
// (host-tested). Presses less than gap_ms apart form one gesture:
//   1 press  -> TAP, decided gap_ms after the release (the multi-tap window: this is the
//               extra latency a single tap now has)
//   2 presses-> DOUBLE, decided gap_ms after the second release
//   3 presses-> TRIPLE, decided at the third release (no wait)
//   any press held >= hold_ms -> HOLD at that moment (earlier taps in the sequence are
//               dropped), then HOLD_RELEASE when it is let go
#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    BTN_NONE = 0,
    BTN_TAP = 1,
    BTN_DOUBLE = 2,
    BTN_TRIPLE = 3,
    BTN_HOLD = 4,
    BTN_HOLD_RELEASE = 5,
} btn_action_t;

typedef struct {
    uint8_t down;
    uint8_t count;        // presses in the current sequence
    uint8_t holding;      // HOLD fired for the current press
    uint32_t press_ms;
    uint32_t release_ms;
} btn_seq_t;

typedef struct {
    uint8_t pressed;      // edge: the button went down now
    uint8_t released;     // edge: the button came up now
    uint32_t held_ms;     // with released: how long it was down
    uint32_t wait_ms;     // with TAP / DOUBLE: time from the last release to the decision
    btn_action_t action;
} btn_event_t;

void btn_seq_init(btn_seq_t* b);
/** Call often (every few ms) with the debounced level. */
btn_event_t btn_seq_update(btn_seq_t* b, int down, uint32_t now_ms, uint16_t hold_ms, uint16_t gap_ms);

#ifdef __cplusplus
}
#endif
