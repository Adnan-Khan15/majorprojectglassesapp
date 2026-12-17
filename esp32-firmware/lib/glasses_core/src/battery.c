#include "battery.h"

// Typical single-cell Li-Po resting voltage at 100, 95, ..., 5, 0 %. A common published curve,
// not measured on the glasses' 300 mAh cell.
static const uint16_t CURVE_MV[21] = {
    4200, 4150, 4110, 4080, 4020, 3980, 3950, 3910, 3870, 3850, 3840,
    3820, 3800, 3790, 3770, 3750, 3730, 3710, 3690, 3610, 3270,
};

uint8_t bat_percent(uint16_t mv) {
    if (mv >= CURVE_MV[0]) return 100;
    if (mv <= CURVE_MV[20]) return 0;
    for (int i = 1; i <= 20; i++) {
        if (mv >= CURVE_MV[i]) {
            uint16_t hi = CURVE_MV[i - 1], lo = CURVE_MV[i];
            uint8_t pct_lo = (uint8_t)(100 - 5 * i);
            // Linear between the two points, rounded to the nearest percent.
            return (uint8_t)(pct_lo + ((uint32_t)(mv - lo) * 5 + (hi - lo) / 2) / (hi - lo));
        }
    }
    return 0;
}

void bat_init(bat_state_t* s) {
    s->mv = 0;
    s->valid = 0;
    s->low = 0;
}

int bat_update(bat_state_t* s, uint16_t measured_mv) {
    if (measured_mv < BAT_MIN_PLAUSIBLE_MV || measured_mv > BAT_MAX_PLAUSIBLE_MV) {
        bat_init(s);  // unplugged or not wired: start again from the next good reading
        return 0;
    }
    s->mv = s->valid ? (uint16_t)(((uint32_t)s->mv * 3 + measured_mv + 2) / 4) : measured_mv;
    s->valid = 1;
    uint8_t pct = bat_percent(s->mv);
    int became_low = 0;
    if (!s->low && pct < BAT_LOW_PCT) { s->low = 1; became_low = 1; }
    else if (s->low && pct >= BAT_LOW_CLEAR_PCT) s->low = 0;
    return became_low;
}

uint8_t bat_state_percent(const bat_state_t* s) {
    return s->valid ? bat_percent(s->mv) : BAT_PCT_UNKNOWN;
}

uint8_t bat_state_flags(const bat_state_t* s) {
    if (!s->valid) return BAT_FLAG_UNKNOWN;
    return s->low ? BAT_FLAG_LOW : 0;
}

size_t bat_pack(const bat_state_t* s, uint8_t* out) {
    uint16_t mv = s->valid ? s->mv : 0;
    out[0] = (uint8_t)mv;
    out[1] = (uint8_t)(mv >> 8);
    out[2] = bat_state_percent(s);
    out[3] = bat_state_flags(s);
    return BAT_REPORT_LEN;
}
