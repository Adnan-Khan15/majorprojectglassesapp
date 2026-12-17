// Pin map for the Phase 3 wiring (Seeed XIAO ESP32S3 Sense). Single source of truth.
// Verified against Seeed's pin-multiplexing table; the user confirmed the wiring.
#pragma once

// Push-button to 3V3 on D0. Pressed = HIGH; internal pull-down holds it LOW.
#define PIN_BUTTON 1        // D0

// Onboard user LED. Active LOW (LOW = on). GPIO21 is ALSO the microSD card's
// chip-select on the Sense expansion board, so the SD card must not be used.
#define PIN_LED 21
#define LED_ON  LOW
#define LED_OFF HIGH

// MAX98357A amplifier, I2S port 1, standard (Philips) TX.
#define PIN_I2S_BCLK 5      // D4
#define PIN_I2S_LRC  6      // D5
#define PIN_I2S_DOUT 4      // D3

// Onboard PDM microphone, I2S port 0 (PDM RX exists only on I2S0).
#define PIN_PDM_CLK  42
#define PIN_PDM_DATA 41

// VL53L0X time-of-flight sensor, I2C (Wire). GPIO7/9 (with GPIO8) are also the
// microSD SPI lines on the Sense board; fine because no SD card is mounted.
#define PIN_TOF_SDA 9       // D10
#define PIN_TOF_SCL 7       // D8

// Battery voltage divider: Bat+ -> 100k -> D2 -> 100k -> GND (the pin sees half the battery
// voltage, ADC1 channel 2). No pull-up or pull-down on this pin: the internal ~45k pull-down
// would sit across the lower 100k and both skew the reading and drain the battery.
#define PIN_BAT_ADC 3       // D2

// Header pins with nothing attached: pulled down so they can't float.
// D1 = GPIO2, D6 = GPIO43. (D2 is the battery divider, D3-D5 are I2S, D8/D10 are I2C,
// D9 = GPIO8 is left alone because it's the SD MISO line; D7 = GPIO44 is UART RX.)
#define UNUSED_PULLDOWN_PINS {2, 43}
