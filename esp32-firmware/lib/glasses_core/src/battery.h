// Battery level from the voltage divider on D2: Bat+ -> 100k -> D2 -> 100k -> GND.
// Pure C (no Arduino), host-tested in test/test_core. The ADC read itself is src/battery.cpp.
#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define BAT_DIVIDER 2                 // two equal resistors: the pin sees half the battery voltage
#define BAT_MIN_PLAUSIBLE_MV 2500     // below: no battery, or the divider isn't connected
#define BAT_MAX_PLAUSIBLE_MV 4500     // above: not a single Li-Po cell
#define BAT_LOW_PCT 10                // below this the battery is low (the phone says so once)
#define BAT_LOW_CLEAR_PCT 13          // and only back above this is it not low any more (no flicker at 10 %)
#define BAT_PCT_UNKNOWN 0xFF
#define BAT_FLAG_LOW 0x01
#define BAT_FLAG_UNKNOWN 0x02         // no plausible reading: percent is BAT_PCT_UNKNOWN
#define BAT_REPORT_LEN 4              // EVT_BATTERY payload: u16 mV, u8 percent, u8 flags

/**
 * Percent (0-100) for a single Li-Po cell's voltage, from a typical resting-voltage curve
 * (4.20 V full, 3.27 V empty), interpolated in steps of 5 %. Approximate: it is not measured
 * on this cell, and the voltage sags while the speaker plays.
 */
uint8_t bat_percent(uint16_t mv);

typedef struct {
    uint16_t mv;      // smoothed battery voltage (after undoing the divider)
    uint8_t valid;    // at least one plausible reading since the last implausible one
    uint8_t low;      // below BAT_LOW_PCT, with hysteresis
} bat_state_t;

void bat_init(bat_state_t* s);
/**
 * One new measurement (battery mV). Smooths (a quarter of each new reading), keeps `low`
 * with hysteresis. Returns 1 if the battery has just become low, else 0.
 */
int bat_update(bat_state_t* s, uint16_t measured_mv);
uint8_t bat_state_percent(const bat_state_t* s);   // BAT_PCT_UNKNOWN if not valid
uint8_t bat_state_flags(const bat_state_t* s);
/** EVT_BATTERY payload (little-endian u16 mV, u8 percent, u8 flags); returns BAT_REPORT_LEN. */
size_t bat_pack(const bat_state_t* s, uint8_t* out);

#ifdef __cplusplus
}
#endif
