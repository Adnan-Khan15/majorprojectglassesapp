#include "button_seq.h"
#include <string.h>

void btn_seq_init(btn_seq_t* b) { memset(b, 0, sizeof *b); }

btn_event_t btn_seq_update(btn_seq_t* b, int down, uint32_t now, uint16_t hold_ms, uint16_t gap_ms) {
    btn_event_t e;
    memset(&e, 0, sizeof e);
    if (down && !b->down) {
        b->down = 1;
        b->press_ms = now;
        if (b->count < 255) b->count++;
        e.pressed = 1;
        return e;
    }
    if (!down && b->down) {
        b->down = 0;
        e.released = 1;
        e.held_ms = now - b->press_ms;
        b->release_ms = now;
        if (b->holding) {
            b->holding = 0;
            b->count = 0;
            e.action = BTN_HOLD_RELEASE;
        } else if (b->count >= 3) {
            b->count = 0;
            e.action = BTN_TRIPLE;
        }
        return e;
    }
    if (b->down) {
        if (!b->holding && now - b->press_ms >= hold_ms) {
            b->holding = 1;
            b->count = 0;
            e.action = BTN_HOLD;
        }
        return e;
    }
    if (b->count && now - b->release_ms >= gap_ms) {
        e.action = b->count == 1 ? BTN_TAP : BTN_DOUBLE;
        e.wait_ms = now - b->release_ms;
        b->count = 0;
    }
    return e;
}
