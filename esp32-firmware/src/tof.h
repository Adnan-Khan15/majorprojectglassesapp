// VL53L0X distance sensor on Wire (SDA GPIO9, SCL GPIO7). Never blocks the board if
// the sensor is missing: every call returns a result with TOF_FLAG_NO_SENSOR instead.
#pragma once
#include <stdint.h>
#include "tof_filter.h"

namespace tof {
bool begin();
bool ok();
/** Blocking: N samples with the configured timing budget (~N x 200 ms), reduced to median/spread/flags. */
tof_result_t measure(uint8_t samples);
/** Starts measure() on a background task (so it overlaps the image transfer). */
void startAsync(uint8_t samples);
/** Waits for the background measurement; returns false on timeout (result then has no VALID flag). */
bool waitAsync(tof_result_t& out, uint32_t timeoutMs);

// ---- Continuous ranging for proximity mode ----
// measure() (a tap's accurate reading) shares the same I2C lock: it stops continuous
// ranging, takes its samples with the accurate budget, then restarts continuous ranging.
/** Starts back-to-back ranging with this timing budget. False if the sensor isn't working (it is still wanted: reinit() starts it). */
bool startContinuous(uint16_t budgetMs);
/** Stops ranging completely (mode off = sensor idle). */
void stopContinuous();
/** Next continuous reading, waiting at most timeoutMs. TOF_RAW_TIMEOUT on timeout, I2C error or no sensor. */
tof_sample_t readContinuous(uint32_t timeoutMs);
/** Re-initialises the I2C bus and sensor after repeated failures; restarts continuous ranging if it was wanted. */
bool reinit();
/** Serial diagnostics: n single readings with the sensor's own range status, signal and ambient rates. */
void diagnose(uint8_t n);
}
