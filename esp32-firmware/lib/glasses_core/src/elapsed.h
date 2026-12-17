// Elapsed time between two millis() values that may come from different moments of the same loop.
#pragma once
#include <stdint.h>

/**
 * Milliseconds from `since` to `now`; 0 if `since` is LATER than `now`. That happens when `now` was read
 * first and something then set `since` from a fresh millis() (a gesture handler, another task). A plain
 * unsigned `now - since` underflows to ~49 days there, so every timeout fires at once (0.7.1: a real
 * button hold ended instantly). Right across the millis() wrap, for spans up to ~24 days.
 */
static inline uint32_t elapsed_ms(uint32_t now, uint32_t since) {
    int32_t d = (int32_t)(now - since);
    return d > 0 ? (uint32_t)d : 0;
}
