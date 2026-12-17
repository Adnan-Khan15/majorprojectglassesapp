// Serial test console (115200 baud). Single keys act instantly; words need Enter.
//   p              simulate a button tap (photo + distance -> phone)
//   h              simulate a 2 s hold-to-talk (Phase 3 M6)
//   ?              list commands
//   caps           what's connected and working, settings, reset reason
//   tone [hz] [ms] speaker test tone (default 1000 Hz, 500 ms)
//   vol [0-100]    volume as % of the ceiling (saved)
//   ceil [1-100]   loudness ceiling as % of full scale (saved; default 50)
//   mic [s]        mic level meter, both PDM slots, every 250 ms (default 3 s)
//   tof [n]        n single ToF readings (default 10), then median/spread
//   set <key> <v>  hold | tofn | tofb | micgain | tapgap | proximity keys (saved)
//   beeper [on|off|?] proximity mode toggle / on / off / status
//   live [s]       live distance, zone, closing speed (default 10 s)
//   tap / tt / ttt single / double / triple tap gesture (through the prompt logic)
//   crit           simulate a critical approach (turns proximity mode on)
#pragma once
#include <stdint.h>

namespace console {
typedef void (*Action)();
typedef void (*GestureFn)(uint8_t gesture);  // BTN_TAP / BTN_DOUBLE / BTN_TRIPLE
void begin(Action tap, Action hold, GestureFn gesture);
/** Call from loop(): reads available serial input and runs complete commands. */
void poll();
}
