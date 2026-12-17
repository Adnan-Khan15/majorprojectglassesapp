// Persistent settings in NVS (survive power cycles). Changed via serial console or BLE SET_PARAM.
#pragma once
#include <stdint.h>
#include "proximity.h"

struct Settings {
    uint8_t volume = 100;         // 0-100 % OF THE CEILING below (not of full scale). The ceiling is the cap
    uint8_t ceilingPct = 50;      // hard cap, % of full scale. Protects the 1 W speaker
    uint16_t holdMs = 500;        // press >= this = hold-to-talk, shorter = tap
    uint8_t tofSamples = 5;       // samples per capture-time ToF reading
    uint16_t tofBudgetMs = 200;   // VL53L0X timing budget per sample (high accuracy)
    uint8_t micGainX10 = 10;      // software mic gain x10 (10 = 1.0x)
    uint16_t tapGapMs = 400;      // presses closer than this form a double / triple tap
    // Proximity mode. Its on/off state is NOT stored: the mode is always off at boot (battery).
    uint16_t proxSlowMm = 1200;   // closer than this: slow beeps
    uint16_t proxMediumMm = 700;
    uint16_t proxFastMm = 400;
    uint16_t proxCriticalMm = 250;
    uint16_t proxHystMm = 50;
    uint8_t proxDebounceN = 3;    // consecutive filtered readings below critical before a prompt
    uint8_t proxCooldownS = 10;
    uint16_t proxApproachMmS = 1500;  // closing faster than this raises SLOW/MEDIUM one zone (0 = off)
    uint8_t proxListenS = 4;      // critical prompt: how long the mic listens for yes / no (2-8)
    uint8_t proxBudgetMs = 33;    // VL53L0X timing budget while ranging continuously
};

namespace settings {
/** The proximity part of the settings as the zone logic's config. */
void toProxConfig(const Settings& s, prox_config_t* c);
void load();
void save();
Settings& get();
}
