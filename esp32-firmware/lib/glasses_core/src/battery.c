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

enum { BAT_STEP_UP = 1, BAT_STEP_DOWN, BAT_STEP_PEAK_DROP };

void bat_init(bat_state_t* s) {
    s->mv = 0;
    s->raw = 0;
    s->step_from = 0;
    s->peak = 0;
    s->valid = 0;
    s->low = 0;
    s->usb = 0;
    s->charger = 0;
    s->step_kind = 0;
}

int bat_charging(const bat_state_t* s) { return s->valid && (s->usb || s->charger); }

int bat_update(bat_state_t* s, uint16_t measured_mv, int usb_host) {
    if (measured_mv < BAT_MIN_PLAUSIBLE_MV || measured_mv > BAT_MAX_PLAUSIBLE_MV) {
        bat_init(s);  // unplugged or not wired: start again from the next good reading
        return 0;
    }
    int was_charging = bat_charging(s);
    int reseed = !s->valid;
    usb_host = usb_host ? 1 : 0;
    if (s->valid) {
        if (s->step_from) {
            // The reading after a jump: does it still show it? (A sag from the camera or radio doesn't.)
            int32_t d = (int32_t)measured_mv - s->step_from;
            if (s->step_kind == BAT_STEP_UP && d >= BAT_STEP_MV) { if (!s->charger) s->peak = 0; s->charger = 1; }
            else if (s->step_kind == BAT_STEP_DOWN && d <= -BAT_STEP_MV) { s->charger = 0; reseed = 1; }
            else if (s->step_kind == BAT_STEP_PEAK_DROP && s->peak >= measured_mv + BAT_UNPLUG_DROP_MV) { s->charger = 0; reseed = 1; }
            s->step_from = 0;
            s->step_kind = 0;
        } else {
            int32_t d = (int32_t)measured_mv - s->mv;  // from the smoothed level: one sag can't move it far
            uint8_t kind = d >= BAT_STEP_MV ? BAT_STEP_UP : d <= -BAT_STEP_MV ? BAT_STEP_DOWN
                         : (s->charger && s->peak >= measured_mv + BAT_UNPLUG_DROP_MV) ? BAT_STEP_PEAK_DROP : 0;
            if (kind) {
                s->step_from = s->mv;  // hold this reading back (and change nothing) until the next one confirms it
                s->step_kind = kind;
                return BAT_EV_RECHECK;
            }
        }
    }
    if (s->charger && measured_mv > s->peak) s->peak = measured_mv;
    if (s->usb && !usb_host) s->charger = 0;  // the computer's power is gone
    s->usb = (uint8_t)usb_host;
    s->raw = measured_mv;
    s->valid = 1;
    int charging = bat_charging(s);
    if (reseed || charging || was_charging) s->mv = measured_mv;  // a charger's voltage must not linger in the average
    else s->mv = (uint16_t)(((uint32_t)s->mv * 3 + measured_mv + 2) / 4);

    int ev = (charging != was_charging) ? BAT_EV_CHARGING : 0;
    if (charging) {
        s->low = 0;  // on a charger it can't be running out
    } else {
        uint8_t pct = bat_percent(s->mv);
        if (!s->low && pct < BAT_LOW_PCT) { s->low = 1; ev |= BAT_EV_LOW; }
        else if (s->low && pct >= BAT_LOW_CLEAR_PCT) s->low = 0;
    }
    return ev;
}
uint8_t bat_state_percent(const bat_state_t* s) {
    return (s->valid && !bat_charging(s)) ? bat_percent(s->mv) : BAT_PCT_UNKNOWN;
}

uint8_t bat_state_flags(const bat_state_t* s) {
    if (!s->valid) return BAT_FLAG_UNKNOWN;
    if (bat_charging(s)) return BAT_FLAG_CHARGING;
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
