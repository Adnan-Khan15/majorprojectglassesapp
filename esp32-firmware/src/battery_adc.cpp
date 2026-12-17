#include "battery_adc.h"
#include <Arduino.h>
#include "battery.h"
#include "ble_link.h"
#include "elapsed.h"
#include "glasses_frames.h"
#include "mic.h"
#include "pins.h"
#include "speaker.h"

namespace battery {

static constexpr uint32_t SAMPLE_EVERY_MS = 30UL * 1000;       // a measurement: 16 ADC reads, about 1 ms
static constexpr uint32_t REPORT_EVERY_MS = 5UL * 60 * 1000;   // to the phone while connected
static constexpr int READS = 16;

static bat_state_t state;
static uint32_t lastSampleMs = 0, lastReportMs = 0;
static bool wasConnected = false;

/** Average pin voltage in mV (calibrated by the ESP32's eFuse values). */
static uint32_t pinMv() {
    analogReadMilliVolts(PIN_BAT_ADC);  // first read after a pause charges the sample capacitor through 50k: drop it
    uint32_t sum = 0;
    for (int i = 0; i < READS; i++) sum += analogReadMilliVolts(PIN_BAT_ADC);
    return sum / READS;
}

/** One measurement into the smoothed state. Returns true if the battery has just become low. */
static bool measure() {
    lastSampleMs = millis();
    uint32_t mv = pinMv() * BAT_DIVIDER;
    return bat_update(&state, (uint16_t)min<uint32_t>(mv, 65535)) != 0;
}

static void send() {
    uint8_t p[BAT_REPORT_LEN];
    bat_pack(&state, p);
    if (ble::sendEvent(EVT_BATTERY, p, sizeof p)) lastReportMs = millis();
}

void begin() {
    analogSetPinAttenuation(PIN_BAT_ADC, ADC_11db);  // up to ~3.1 V at the pin; a full cell gives 2.1 V
    bat_init(&state);
    measure();
    uint8_t pct = bat_state_percent(&state);
    if (pct == BAT_PCT_UNKNOWN) Serial.println("[BAT] !! no plausible battery voltage on D2 (no battery, or the divider isn't connected)");
    else Serial.printf("[BAT] battery %u mV, about %u %%%s\n", state.mv, pct, state.low ? " (LOW)" : "");
}

void poll() {
    uint32_t now = millis();
    bool connected = ble::connected();
    if (!connected) wasConnected = false;
    else if (!wasConnected) { wasConnected = true; lastReportMs = now; }  // the phone asks with CMD_BATTERY_READ

    // Never under speaker load (the voltage sags) or while the mic records (a few ms, but no reason to).
    if (elapsed_ms(now, lastSampleMs) >= SAMPLE_EVERY_MS && !speaker::busy() && !mic::recording()) {
        if (measure()) {
            Serial.printf("[BAT] battery LOW: %u mV, about %u %%\n", state.mv, bat_state_percent(&state));
            if (connected) send();
        }
    }
    if (connected && elapsed_ms(now, lastReportMs) >= REPORT_EVERY_MS) send();
}

void report() {
    if (!state.valid && !speaker::busy()) measure();
    send();
}

void printStatus() {
    uint32_t pin = pinMv();
    Serial.printf("[BAT] pin %lu mV -> battery %lu mV now; smoothed %u mV", (unsigned long)pin, (unsigned long)(pin * BAT_DIVIDER), state.mv);
    if (state.valid) Serial.printf(", about %u %%", bat_state_percent(&state));
    else Serial.print(", percent unknown");
    Serial.printf(", flags 0x%02x (1 = low, 2 = unknown)\n", bat_state_flags(&state));
}

}  // namespace battery
