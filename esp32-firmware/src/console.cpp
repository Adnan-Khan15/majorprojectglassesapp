#include "console.h"
#include <Arduino.h>
#include "battery_adc.h"
#include "camera.h"
#include "glasses_protocol.h"
#include "button_seq.h"
#include "glasses_frames.h"
#include "mic.h"
#include "prox_mode.h"
#include "settings.h"
#include "speaker.h"
#include "tof.h"

namespace console {

static Action onTap = nullptr, onHold = nullptr;
static GestureFn onGesture = nullptr;
static char line[64];
static size_t len = 0;

void begin(Action tap, Action hold, GestureFn gesture) {
    onTap = tap;
    onHold = hold;
    onGesture = gesture;
    Serial.println("[CON] serial console ready: type ? and Enter for commands, p = tap");
}

static void help() {
    Serial.println(
        "  p              simulate a button tap\n"
        "  h              simulate a 2 s hold-to-talk\n"
        "  big            take one high-res photo (nothing is sent) and one VGA photo after it\n"
        "  cam [v h]      camera model, size, flip / mirror; with two 0/1 values: try vflip, hmirror (until restart)\n"
        "  caps           status of camera / ToF / speaker / mic, settings\n"
        "  bat            battery: pin and battery voltage now, smoothed voltage, percent\n"
        "  tone [hz] [ms] speaker test tone (default 1000 500)\n"
        "  vol [0-100]    volume, % of ceiling\n"
        "  ceil [1-100]   loudness ceiling, % of full scale (default 50)\n"
        "  mic [s]        mic level meter (default 3 s)\n"
        "  tof [n]        n ToF readings (default 10)\n"
        "  tofraw [n]     n raw ToF readings with the sensor's status, signal and ambient light (default 5)\n"
        "  set <key> <v>  hold <ms> | tofn <n> | tofb <ms> | micgain <x10> | tapgap <ms>\n"
        "                 pxslow | pxmed | pxfast | pxcrit | pxhyst <mm> | pxn <n> | pxcool <s> | pxappr <mm/s> | pxlisten <s> | pxbudget <ms>\n"
        "  beeper [on|off|?] proximity mode: toggle / on / off / status\n"
        "  live [s]       live distance, zone and closing speed (default 10 s)\n"
        "  tap | tt | ttt single / double / triple tap gesture (as from the button)\n"
        "  crit           simulate a critical approach (turns proximity mode on)");
}

static void caps() {
    const Settings& s = settings::get();
    Serial.printf("[CAPS] firmware %s, protocol v%d, reset reason %d\n", FW_VERSION_STR, PROTOCOL_VERSION, (int)esp_reset_reason());
    Serial.printf("[CAPS] camera %s, ToF %s, speaker %s, mic %s, PSRAM %u free\n",
                  camera::ok() ? "OK" : "FAILED", tof::ok() ? "VL53L0X OK" : "FAILED",
                  speaker::ok() ? "OK" : "FAILED", mic::ok() ? "OK" : "FAILED", (unsigned)ESP.getFreePsram());
    Serial.printf("[CAPS] volume %u%% of ceiling %u%%, hold %u ms, tap gap %u ms, ToF %u samples x %u ms, mic gain %.1fx\n",
                  s.volume, s.ceilingPct, s.holdMs, s.tapGapMs, s.tofSamples, s.tofBudgetMs, s.micGainX10 / 10.0f);
    prox::printStatus();
}

static void micMeter(int seconds) {
    if (mic::recording()) { Serial.println("[MIC] busy recording"); return; }
    Serial.println("[MIC] level meter (dBFS, raw slots before gain). Speak, then stay quiet.");
    Serial.println("[MIC]   L rms   L peak |  R rms   R peak");
    for (int i = 0; i < seconds * 4; i++) {
        mic::Level lv = mic::measure(250);
        Serial.printf("[MIC] %6.1f  %6.1f  | %6.1f  %6.1f\n", lv.rmsL, lv.peakL, lv.rmsR, lv.peakR);
    }
    Serial.println("[MIC] The slot that moves when you speak is the mic. A peak near 0 dBFS means clipping.");
}

static void tofReadings(int n) {
    if (!tof::ok()) { Serial.println("[TOF] sensor not initialised"); return; }
    tof_sample_t s[15];
    if (n > 15) n = 15;
    for (int i = 0; i < n; i++) {
        tof_result_t one = tof::measure(1);
        s[i].mm = one.median_mm;
        s[i].status = (one.flags & TOF_FLAG_VALID) ? TOF_RAW_OK : ((one.flags & TOF_FLAG_TIMEOUT) ? TOF_RAW_TIMEOUT : TOF_RAW_OUT_OF_RANGE);
    }
    tof_result_t r = tof_reduce(s, n, (n + 1) / 2);
    Serial.printf("[TOF] over %d readings: median %u mm, %u valid, spread %u mm, flags 0x%02x\n",
                  n, r.median_mm, r.valid_count, r.spread_mm, r.flags);
}

static void setKey(const char* key, long v) {
    Settings& s = settings::get();
    if (!strcmp(key, "hold") && v >= 200 && v <= 2000) s.holdMs = v;
    else if (!strcmp(key, "tofn") && v >= 1 && v <= 15) s.tofSamples = v;
    else if (!strcmp(key, "tofb") && v >= 20 && v <= 500) s.tofBudgetMs = v;  // applied at next boot
    else if (!strcmp(key, "micgain") && v >= 1 && v <= 160) s.micGainX10 = v;
    else if (!strcmp(key, "tapgap") && v >= 200 && v <= 800) s.tapGapMs = v;
    else if (!strncmp(key, "px", 2)) {
        Settings t = s;
        if (!strcmp(key, "pxslow")) t.proxSlowMm = v;
        else if (!strcmp(key, "pxmed")) t.proxMediumMm = v;
        else if (!strcmp(key, "pxfast")) t.proxFastMm = v;
        else if (!strcmp(key, "pxcrit")) t.proxCriticalMm = v;
        else if (!strcmp(key, "pxhyst")) t.proxHystMm = v;
        else if (!strcmp(key, "pxn")) t.proxDebounceN = v;
        else if (!strcmp(key, "pxcool")) t.proxCooldownS = v;
        else if (!strcmp(key, "pxappr")) t.proxApproachMmS = v;
        else if (!strcmp(key, "pxlisten") && v >= 2 && v <= 8) t.proxListenS = v;
        else if (!strcmp(key, "pxbudget") && v >= 20 && v <= 100) t.proxBudgetMs = v;
        else { Serial.println("[CON] unknown key or value out of range"); return; }
        prox_config_t c;
        settings::toProxConfig(t, &c);
        if (v < 0 || v > 65535 || !prox_config_valid(&c)) {
            Serial.println("[CON] rejected: zones must decrease (slow > med > fast > crit) by more than the hysteresis");
            return;
        }
        s = t;
        settings::save();
        prox::applySettings();
        Serial.printf("[CON] %s = %ld (saved)\n", key, v);
        return;
    }
    else { Serial.println("[CON] unknown key or value out of range"); return; }
    settings::save();
    Serial.printf("[CON] %s = %ld (saved)\n", key, v);
}

static void run(char* cmd) {
    char* argv[4] = {};
    int argc = 0;
    for (char* t = strtok(cmd, " \t"); t && argc < 4; t = strtok(nullptr, " \t")) argv[argc++] = t;
    if (!argc) return;
    const char* c = argv[0];
    if (!strcmp(c, "?") || !strcmp(c, "list")) help();
    else if (!strcmp(c, "caps")) caps();
    else if (!strcmp(c, "bat")) battery::printStatus();
    else if (!strcmp(c, "cam")) {
        if (argc == 3) camera::setFlip(atoi(argv[1]) != 0, atoi(argv[2]) != 0);
        camera::printStatus();
    }
    else if (!strcmp(c, "big")) {
        camera::Shot s;  // both log their size, bytes and free PSRAM
        if (!camera::captureHires(s)) Serial.println("[CAM] no high-res photo");
        if (!camera::capture(s)) Serial.println("[CAM] !! VGA photo after it FAILED");
    } else if (!strcmp(c, "tone")) {
        int hz = argc > 1 ? atoi(argv[1]) : 1000, ms = argc > 2 ? atoi(argv[2]) : 500;
        Serial.printf("[SPK] tone %d Hz, %d ms at volume %u%% of ceiling %u%%\n", hz, ms,
                      settings::get().volume, settings::get().ceilingPct);
        speaker::tone(constrain(hz, 0, 8000), constrain(ms, 1, 5000));
    } else if (!strcmp(c, "vol")) {
        if (argc > 1) { settings::get().volume = constrain(atoi(argv[1]), 0, 100); settings::save(); speaker::applyVolume(); }
        Serial.printf("[SPK] volume %u%% of ceiling\n", settings::get().volume);
    } else if (!strcmp(c, "ceil")) {
        if (argc > 1) { settings::get().ceilingPct = constrain(atoi(argv[1]), 1, 100); settings::save(); speaker::applyVolume(); }
        Serial.printf("[SPK] ceiling %u%% of full scale%s\n", settings::get().ceilingPct,
                      settings::get().ceilingPct > 50 ? "  (above 50%: check the speaker isn't distorting or the board resetting)" : "");
    } else if (!strcmp(c, "mic")) micMeter(argc > 1 ? constrain(atoi(argv[1]), 1, 30) : 3);
    else if (!strcmp(c, "tof")) tofReadings(argc > 1 ? constrain(atoi(argv[1]), 1, 15) : 10);
    else if (!strcmp(c, "tofraw")) tof::diagnose(argc > 1 ? constrain(atoi(argv[1]), 1, 15) : 5);
    else if (!strcmp(c, "set") && argc == 3) setKey(argv[1], atol(argv[2]));
    else if (!strcmp(c, "beeper")) {  // not "prox...": a leading p is the instant tap key
        if (argc > 1 && !strcmp(argv[1], "?")) prox::printStatus();
        else if (argc > 1 && !strcmp(argv[1], "on")) prox::setOn(true, PROX_SRC_CONSOLE);
        else if (argc > 1 && !strcmp(argv[1], "off")) prox::setOn(false, PROX_SRC_CONSOLE);
        else prox::setOn(!prox::on(), PROX_SRC_CONSOLE);
    } else if (!strcmp(c, "live")) prox::live(argc > 1 ? constrain(atoi(argv[1]), 1, 600) : 10);
    else if (!strcmp(c, "crit")) prox::simulateCritical(1500);
    else if (!strcmp(c, "tap") && onGesture) onGesture(BTN_TAP);
    else if (!strcmp(c, "tt") && onGesture) onGesture(BTN_DOUBLE);
    else if (!strcmp(c, "ttt") && onGesture) onGesture(BTN_TRIPLE);
    else Serial.printf("[CON] unknown command \"%s\" (type ? for help)\n", c);
}

void poll() {
    while (Serial.available()) {
        char ch = (char)Serial.read();
        if (len == 0 && (ch == 'p' || ch == 'h')) {  // instant keys, as in v0.3
            if (ch == 'p' && onTap) onTap();
            if (ch == 'h' && onHold) onHold();
            continue;
        }
        if (ch == '\r' || ch == '\n') {
            line[len] = 0;
            if (len) run(line);
            len = 0;
        } else if (len < sizeof(line) - 1) {
            line[len++] = ch;
        }
    }
}

}  // namespace console
