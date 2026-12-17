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
static constexpr uint32_t RECHECK_MS = 5UL * 1000;             // confirms a jump (charger in / out, or a load sag)
static constexpr uint32_t REPORT_EVERY_MS = 5UL * 60 * 1000;   // to the phone while connected
static constexpr int READS = 16;

static bat_state_t state;
static uint32_t lastSampleMs = 0, lastReportMs = 0, nextSampleMs = SAMPLE_EVERY_MS;
static bool wasConnected = false;

/** Average pin voltage in mV (calibrated by the ESP32's eFuse values). */
static uint32_t pinMv() {
    analogReadMilliVolts(PIN_BAT_ADC);  // first read after a pause charges the sample capacitor through 50k: drop it
    uint32_t sum = 0;
    for (int i = 0; i < READS; i++) sum += analogReadMilliVolts(PIN_BAT_ADC);
    return sum / READS;
}

/**
 * A computer on the USB port (it sends a start-of-frame packet every millisecond). Certain external
 * power; a wall charger sends nothing, so that case is found from the voltage (battery.c).
 */
static bool usbHost() {
#if ARDUINO_USB_CDC_ON_BOOT && ARDUINO_USB_MODE  // USB_MODE 1: Serial is the hardware USB-serial (HWCDC)
    return HWCDC::isPlugged();
#else
    return false;
#endif
}

/** One measurement into the state. Returns the BAT_EV_* bits. */
static int measure() {
    lastSampleMs = millis();
    uint32_t mv = pinMv() * BAT_DIVIDER;
    int ev = bat_update(&state, (uint16_t)min<uint32_t>(mv, 65535), usbHost());
    nextSampleMs = (ev & BAT_EV_RECHECK) ? RECHECK_MS : SAMPLE_EVERY_MS;
    return ev;
}

static void send() {
    uint8_t p[BAT_REPORT_LEN];
    bat_pack(&state, p);
    if (ble::sendEvent(EVT_BATTERY, p, sizeof p)) lastReportMs = millis();
}

static void printLevel(const char* what) {
    uint8_t pct = bat_state_percent(&state);
    if (!state.valid) Serial.printf("[BAT] %s: !! no plausible battery voltage on D2 (no battery, or the divider isn't connected)\n", what);
    else if (bat_charging(&state)) Serial.printf("[BAT] %s: charging (%s), %u mV\n", what, state.usb ? "USB host" : "voltage jump", state.mv);
    else Serial.printf("[BAT] %s: %u mV, about %u %%%s\n", what, state.mv, pct, state.low ? " (LOW)" : "");
}

void begin() {
    analogSetPinAttenuation(PIN_BAT_ADC, ADC_11db);  // up to ~3.1 V at the pin; a full cell gives 2.1 V
    bat_init(&state);
    measure();
    printLevel("battery");
}

void poll() {
    uint32_t now = millis();
    bool connected = ble::connected();
    if (!connected) wasConnected = false;
    else if (!wasConnected) { wasConnected = true; lastReportMs = now; }  // the phone asks with CMD_BATTERY_READ

    // Never under speaker load (the voltage sags) or while the mic records (a few ms, but no reason to).
    if (elapsed_ms(now, lastSampleMs) >= nextSampleMs && !speaker::busy() && !mic::recording()) {
        int ev = measure();
        if (ev & BAT_EV_CHARGING) printLevel(bat_charging(&state) ? "charging started" : "charging stopped");
        if (ev & BAT_EV_LOW) printLevel("battery LOW");
        // The phone hears of a low battery and of a charger at once (the app shows it; only "low" is spoken).
        if (connected && (ev & (BAT_EV_LOW | BAT_EV_CHARGING))) send();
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
    if (!state.valid) Serial.print(", percent unknown");
    else if (bat_charging(&state)) Serial.printf(", charging (%s)", state.usb ? "USB host" : "voltage jump");
    else Serial.printf(", about %u %%", bat_state_percent(&state));
    Serial.printf(", flags 0x%02x (1 = low, 2 = unknown, 4 = charging)\n", bat_state_flags(&state));
}

}  // namespace battery
