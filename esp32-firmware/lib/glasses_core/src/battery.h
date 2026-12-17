// Battery level from the voltage divider on D2: Bat+ -> 100k -> D2 -> 100k -> GND.
// Pure C (no Arduino), host-tested in test/test_core. The ADC read itself is src/battery_adc.cpp.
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
#define BAT_STEP_MV 100               // a jump this big from the smoothed level: a charger plugged in or out (real ones: 230-300 mV)
#define BAT_UNPLUG_DROP_MV 40         // on a charger the voltage never falls: this far below its peak = unplugged
#define BAT_PCT_UNKNOWN 0xFF
#define BAT_FLAG_LOW 0x01
#define BAT_FLAG_UNKNOWN 0x02         // no plausible reading: percent is BAT_PCT_UNKNOWN
#define BAT_FLAG_CHARGING 0x04        // on external power: the voltage says nothing about the level, percent is BAT_PCT_UNKNOWN
#define BAT_REPORT_LEN 4              // EVT_BATTERY payload: u16 mV, u8 percent, u8 flags

// bat_update() result bits
#define BAT_EV_LOW 0x01               // the battery has just become low
#define BAT_EV_CHARGING 0x02          // charging started or stopped
#define BAT_EV_RECHECK 0x04           // a jump that needs a second reading soon (BAT_RECHECK_MS) to confirm

/**
 * Percent (0-100) for a single Li-Po cell's voltage, from a typical resting-voltage curve
 * (4.20 V full, 3.27 V empty), interpolated in steps of 5 %. Approximate: it is not measured
 * on this cell, and the voltage sags while the speaker plays.
 */
uint8_t bat_percent(uint16_t mv);

typedef struct {
    uint16_t mv;         // smoothed battery voltage (after undoing the divider); while charging, the last reading
    uint16_t raw;        // last accepted reading
    uint16_t step_from;  // level before a jump that waits for confirmation (0 = none)
    uint16_t peak;       // highest reading while on a charger
    uint8_t valid;       // at least one plausible reading since the last implausible one
    uint8_t low;         // below BAT_LOW_PCT, with hysteresis; never while charging
    uint8_t usb;         // a USB host is connected (certain external power)
    uint8_t charger;     // a confirmed jump up says a charger is connected (a wall charger sends no USB packets)
    uint8_t step_kind;   // what step_from waits to confirm: BAT_STEP_UP, _DOWN or _PEAK_DROP
} bat_state_t;

void bat_init(bat_state_t* s);
/**
 * One new measurement (battery mV) and whether a USB host is seen. Smooths (a quarter of each new
 * reading), keeps `low` with hysteresis, and tells charging from the voltage:
 *  - a jump of BAT_STEP_MV or more from the smoothed level is held back and confirmed by the next
 *    reading (a load sag recovers, a charger doesn't); measuring from the smoothed level, not the last
 *    reading, means a sag that got in can't make the recovery look like a charger;
 *  - confirmed up: charging; confirmed down, or BAT_UNPLUG_DROP_MV below the peak while charging:
 *    no external power, and the smoothing starts again from the new reading (a charger lifts the
 *    voltage, so the old average is too high; unplugging a full cell drops it only a little).
 * Returns BAT_EV_* bits.
 */
int bat_update(bat_state_t* s, uint16_t measured_mv, int usb_host);
int bat_charging(const bat_state_t* s);
uint8_t bat_state_percent(const bat_state_t* s);   // BAT_PCT_UNKNOWN if not valid or charging
uint8_t bat_state_flags(const bat_state_t* s);
/** EVT_BATTERY payload (little-endian u16 mV, u8 percent, u8 flags); returns BAT_REPORT_LEN. */
size_t bat_pack(const bat_state_t* s, uint8_t* out);

#ifdef __cplusplus
}
#endif
