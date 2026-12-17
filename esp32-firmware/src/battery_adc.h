// Battery level: reads the divider on D2 (pins.h PIN_BAT_ADC), smooths it (lib/glasses_core battery.c)
// and reports it to the phone as EVT_BATTERY.
#pragma once
#include <stdint.h>

namespace battery {
/** Sets up the ADC pin and takes the first reading (call before the speaker plays anything). */
void begin();
/**
 * From loop(): measures every 30 s while the speaker and mic are idle (speaker current pulls the
 * voltage down), sends EVT_BATTERY every 5 min while connected, and at once when it becomes low.
 */
void poll();
/** CMD_BATTERY_READ: report now (measures first if there is no reading yet). */
void report();
/** Serial `bat`: a fresh reading with the raw pin voltage. */
void printStatus();
}  // namespace battery
