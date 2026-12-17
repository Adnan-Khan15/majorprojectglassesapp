#include "tof.h"
#include <Arduino.h>
#include <VL53L0X.h>
#include <Wire.h>
#include "pins.h"
#include "settings.h"

namespace tof {

static VL53L0X sensor;
static bool isOk = false;
static SemaphoreHandle_t busLock = nullptr;   // one measurement at a time
static SemaphoreHandle_t doneSem = nullptr;
static volatile uint8_t asyncSamples = 0;
static tof_result_t asyncResult;
static TaskHandle_t task = nullptr;
static uint16_t currentBudgetMs = 0;          // budget programmed into the sensor
static volatile bool contWanted = false;      // proximity mode wants continuous ranging
static bool contRunning = false;              // the sensor is actually ranging continuously
static uint16_t contBudgetMs = 33;

/** Caller holds busLock. Reprogramming the budget takes a few ms, so only when it changes. */
static void setBudget(uint16_t ms) {
    if (currentBudgetMs == ms) return;
    sensor.setMeasurementTimingBudget((uint32_t)ms * 1000);
    currentBudgetMs = ms;
}

/** Caller holds busLock. */
static void startContLocked() {
    setBudget(contBudgetMs);
    sensor.startContinuous(0);  // back-to-back
    contRunning = true;
}

static tof_result_t noSensor(uint8_t n) {
    tof_result_t r = {};
    r.sample_count = n;
    r.flags = TOF_FLAG_NO_SENSOR;
    return r;
}

/** Caller holds busLock (or is begin()). */
static bool initSensor() {
    sensor.setTimeout(500);
    currentBudgetMs = 0;
    contRunning = false;
    if (!sensor.init()) return false;
    // Default (not long-range) mode: ~50 mm - 1.2 m. A longer budget = better accuracy.
    setBudget(settings::get().tofBudgetMs);
    return true;
}

bool begin() {
    busLock = xSemaphoreCreateMutex();
    doneSem = xSemaphoreCreateBinary();
    Wire.begin(PIN_TOF_SDA, PIN_TOF_SCL);
    Wire.setClock(400000);
    if (!initSensor()) {
        Serial.println("[TOF] !! VL53L0X init failed - check SDA->D10 (GPIO9), SCL->D8 (GPIO7), 3V3, GND");
        return isOk = false;
    }
    // Not ranging until proximity mode is turned on (always off at boot).
    Serial.printf("[TOF] VL53L0X OK, timing budget %u ms (idle: proximity mode off)\n", settings::get().tofBudgetMs);
    return isOk = true;
}

bool reinit() {
    xSemaphoreTake(busLock, portMAX_DELAY);
    Wire.end();
    Wire.begin(PIN_TOF_SDA, PIN_TOF_SCL);
    Wire.setClock(400000);
    isOk = initSensor();
    if (isOk && contWanted) startContLocked();
    xSemaphoreGive(busLock);
    Serial.printf("[TOF] re-init %s%s\n", isOk ? "OK" : "FAILED", isOk && contWanted ? ", continuous ranging restarted" : "");
    return isOk;
}

bool startContinuous(uint16_t budgetMs) {
    xSemaphoreTake(busLock, portMAX_DELAY);
    contWanted = true;
    contBudgetMs = budgetMs;
    if (isOk) {
        if (contRunning) sensor.stopContinuous();
        startContLocked();
    }
    bool ok = isOk;
    xSemaphoreGive(busLock);
    Serial.printf("[TOF] continuous ranging %s (budget %u ms)\n", ok ? "started" : "NOT started: no sensor", budgetMs);
    return ok;
}

void stopContinuous() {
    xSemaphoreTake(busLock, portMAX_DELAY);
    contWanted = false;
    if (isOk && contRunning) sensor.stopContinuous();
    contRunning = false;
    xSemaphoreGive(busLock);
    Serial.println("[TOF] continuous ranging stopped (sensor idle)");
}

tof_sample_t readContinuous(uint32_t timeoutMs) {
    tof_sample_t s = {65535, TOF_RAW_TIMEOUT};
    xSemaphoreTake(busLock, portMAX_DELAY);
    if (isOk && contRunning) {
        // Poll the data-ready bit with short sleeps (the driver's own wait spins on the CPU).
        uint32_t t0 = millis();
        bool ready = false;
        while (millis() - t0 < timeoutMs) {
            uint8_t st = sensor.readReg(VL53L0X::RESULT_INTERRUPT_STATUS);
            if (sensor.last_status != 0) break;  // I2C error (e.g. sensor unplugged)
            if (st & 0x07) { ready = true; break; }
            vTaskDelay(pdMS_TO_TICKS(2));
        }
        if (ready) {
            uint16_t mm = sensor.readRangeContinuousMillimeters();  // data is ready: returns at once
            s = tof_classify(mm, sensor.timeoutOccurred() || sensor.last_status != 0);
        }
    }
    xSemaphoreGive(busLock);
    return s;
}

bool ok() { return isOk; }
/**
 * The sensor's own verdict on its last range: bits 6:3 of RESULT_RANGE_STATUS, named as in ST's
 * VL53L0X API (VL53L0X_get_device_error_string).
 */
static const char* rangeStatusName(uint8_t code) {
    static const char* const NAMES[] = {
        "none", "VCSEL continuity test failure", "VCSEL watchdog test failure", "no VHV value found",
        "MSRC no target", "SNR check", "range phase check", "sigma threshold check", "TCC",
        "phase consistency", "min clip", "range complete", "algo underflow", "algo overflow",
        "range ignore threshold",
    };
    return code < sizeof(NAMES) / sizeof(NAMES[0]) ? NAMES[code] : "unknown";
}
void diagnose(uint8_t n) {
    if (!isOk) { Serial.println("[TOF] sensor not initialised"); return; }
    if (n < 1) n = 1;
    if (n > 15) n = 15;
    xSemaphoreTake(busLock, portMAX_DELAY);
    bool resume = contRunning;
    if (resume) { sensor.stopContinuous(); contRunning = false; }
    setBudget(settings::get().tofBudgetMs);
    Serial.printf("[TOF] %u raw readings, budget %u ms (valid range %u-%u mm)\n", n, currentBudgetMs, TOF_MIN_MM, TOF_MAX_MM);
    for (uint8_t i = 0; i < n; i++) {
        uint16_t mm = sensor.readRangeSingleMillimeters();
        bool to = sensor.timeoutOccurred();
        // RESULT_RANGE_STATUS block: +0 status, +6 peak signal rate, +8 ambient rate (Mcps, 9.7 fixed point).
        uint8_t st = sensor.readReg(VL53L0X::RESULT_RANGE_STATUS);
        uint16_t signal = sensor.readReg16Bit(VL53L0X::RESULT_RANGE_STATUS + 6);
        uint16_t ambient = sensor.readReg16Bit(VL53L0X::RESULT_RANGE_STATUS + 8);
        uint8_t code = (st >> 3) & 0x0F;
        tof_sample_t s = tof_classify(mm, to);
        Serial.printf("[TOF]  %2u: %5u mm  %-12s  sensor status %2u (%s)  signal %.2f Mcps  ambient %.2f Mcps%s\n",
                      i + 1, mm, s.status == TOF_RAW_OK ? "ok" : s.status == TOF_RAW_TIMEOUT ? "TIMEOUT" : "out of range",
                      code, rangeStatusName(code), signal / 128.0f, ambient / 128.0f, sensor.last_status ? "  I2C ERROR" : "");
    }
    if (resume) startContLocked();
    xSemaphoreGive(busLock);
}

tof_result_t measure(uint8_t n) {
    if (n < 1) n = 1;
    if (n > 15) n = 15;
    if (!isOk) return noSensor(n);
    xSemaphoreTake(busLock, portMAX_DELAY);
    uint32_t t0 = millis();
    // Proximity mode may be ranging continuously with a short budget: pause it for the
    // accurate reading, then put it back.
    bool resume = contRunning;
    if (resume) { sensor.stopContinuous(); contRunning = false; }
    setBudget(settings::get().tofBudgetMs);
    tof_sample_t s[15];
    for (uint8_t i = 0; i < n; i++) {
        uint16_t mm = sensor.readRangeSingleMillimeters();
        s[i] = tof_classify(mm, sensor.timeoutOccurred());
    }
    if (resume) startContLocked();
    xSemaphoreGive(busLock);
    tof_result_t r = tof_reduce(s, n, (n + 1) / 2);  // valid only if a majority of samples were
    Serial.printf("[TOF] %u samples in %lu ms -> median %u mm, %u valid, spread %u mm, flags 0x%02x\n",
                  n, (unsigned long)(millis() - t0), r.median_mm, r.valid_count, r.spread_mm, r.flags);
    return r;
}

static void asyncTask(void*) {
    for (;;) {
        ulTaskNotifyTake(pdTRUE, portMAX_DELAY);
        asyncResult = measure(asyncSamples);
        xSemaphoreGive(doneSem);
    }
}

void startAsync(uint8_t n) {
    if (!task) xTaskCreatePinnedToCore(asyncTask, "tof", 4096, nullptr, 2, &task, 1);
    xSemaphoreTake(doneSem, 0);  // clear a stale result
    asyncSamples = n;
    xTaskNotifyGive(task);
}

bool waitAsync(tof_result_t& out, uint32_t timeoutMs) {
    if (xSemaphoreTake(doneSem, pdMS_TO_TICKS(timeoutMs)) != pdTRUE) {
        out = tof_result_t{};
        out.flags = TOF_FLAG_TIMEOUT;
        return false;
    }
    out = asyncResult;
    return true;
}

}  // namespace tof
