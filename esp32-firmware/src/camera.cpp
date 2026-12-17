#include "camera.h"
#include <Arduino.h>
#include "camera_flip.h"
#include "esp_camera.h"
#include "jpeg_size.h"

namespace camera {

// XIAO ESP32S3 Sense onboard camera pin map (from reference/hardware_bringup.ino).
#define PWDN_GPIO_NUM   -1
#define RESET_GPIO_NUM  -1
#define XCLK_GPIO_NUM   10
#define SIOD_GPIO_NUM   40
#define SIOC_GPIO_NUM   39
#define Y9_GPIO_NUM     48
#define Y8_GPIO_NUM     11
#define Y7_GPIO_NUM     12
#define Y6_GPIO_NUM     14
#define Y5_GPIO_NUM     16
#define Y4_GPIO_NUM     18
#define Y3_GPIO_NUM     17
#define Y2_GPIO_NUM     15
#define VSYNC_GPIO_NUM  38
#define HREF_GPIO_NUM   47
#define PCLK_GPIO_NUM   13

// VGA keeps print legible for OCR while staying small enough to send quickly.
static constexpr framesize_t CAPTURE_SIZE = FRAMESIZE_VGA;
static constexpr uint16_t CAPTURE_W = 640, CAPTURE_H = 480;
static constexpr int JPEG_QUALITY = 12;  // 0-63, lower = better quality, bigger file
static constexpr uint32_t GRAB_TIMEOUT_MS = 2500;
// Frames skipped after a size switch, so exposure can settle at the new size.
static constexpr int HIRES_SETTLE_FRAMES = 2;

// High-res attempts, best first. The driver's JPEG buffer is fixed by the size given at init, so a
// very detailed scene may not fit: the next step uses stronger compression, then a smaller size.
struct HiresStep { framesize_t size; uint16_t w, h; int quality; };
static constexpr HiresStep HIRES_STEPS[] = {
    {FRAMESIZE_UXGA, 1600, 1200, 8}, {FRAMESIZE_UXGA, 1600, 1200, 12}, {FRAMESIZE_SXGA, 1280, 1024, 8},
};
static constexpr int HIRES_STEP_COUNT = 3;
// A VGA JPEG under this is almost certainly a black/blank frame.
static constexpr size_t SUSPICIOUSLY_SMALL_JPEG = 8000;

static bool isOk = false;
static uint32_t readyMs = 0;
static uint16_t pid = 0;
static framesize_t bufferSize = CAPTURE_SIZE;  // what the driver's buffers were allocated for
static int hiresFrom = 0;                      // first step that works on this board (learnt until reboot)
static uint8_t* buf = nullptr;
static size_t bufCap = 0;
static Shot lastShot;
static uint32_t count = 0;
static uint16_t nextId = 1;
static cam_flip_t flip = {1, 1};

/** The orientation the sensor really has, from its registers (not what was asked for). */
static bool readFlip(sensor_t* s, cam_flip_t& out) {
    bool ov2640 = pid == CAM_PID_OV2640;
    int v = s->get_reg(s, ov2640 ? 0x104 : 0x3820, 0xFF);  // OV2640: sensor bank REG04
    int h = ov2640 ? v : s->get_reg(s, 0x3821, 0xFF);
    if (v < 0 || h < 0) return false;
    out.vflip = (v & (ov2640 ? 0x40 : 0x06)) != 0;
    out.hmirror = (h & (ov2640 ? 0x80 : 0x06)) != 0;
    return true;
}

static void applyFlip(sensor_t* s) {
    s->set_vflip(s, flip.vflip);
    s->set_hmirror(s, flip.hmirror);
}

/** The only way to change the size: the orientation is set again every time. */
static void setSize(sensor_t* s, framesize_t size) {
    if (s->set_framesize(s, size) != 0) Serial.println("[CAM] !! changing the photo size failed");
    applyFlip(s);
}

void setFlip(bool vflip, bool hmirror) {
    if (!isOk) return;
    flip = {(uint8_t)vflip, (uint8_t)hmirror};
    applyFlip(esp_camera_sensor_get());
    delay(500);  // let the frames already under way go by
}

void printStatus() {
    if (!isOk) { Serial.println("[CAM] camera not working"); return; }
    sensor_t* s = esp_camera_sensor_get();
    framesize_t size = s->status.framesize;
    cam_flip_t now = {}, want = cam_flip_for(pid);
    bool read = readFlip(s, now);
    Serial.printf("[CAM] sensor %s (PID 0x%04x), size %ux%u (framesize %d), quality %d\n", cam_sensor_name(pid), pid,
                  resolution[size].width, resolution[size].height, (int)size, s->status.quality);
    if (read) Serial.printf("[CAM] vflip %d, hmirror %d (read from the sensor); set to %d, %d; default for this sensor %d, %d\n",
                            now.vflip, now.hmirror, flip.vflip, flip.hmirror, want.vflip, want.hmirror);
    else Serial.println("[CAM] couldn't read the orientation from the sensor");
}

bool begin() {
    camera_config_t c = {};
    c.ledc_channel = LEDC_CHANNEL_0;
    c.ledc_timer = LEDC_TIMER_0;
    c.pin_d0 = Y2_GPIO_NUM; c.pin_d1 = Y3_GPIO_NUM; c.pin_d2 = Y4_GPIO_NUM; c.pin_d3 = Y5_GPIO_NUM;
    c.pin_d4 = Y6_GPIO_NUM; c.pin_d5 = Y7_GPIO_NUM; c.pin_d6 = Y8_GPIO_NUM; c.pin_d7 = Y9_GPIO_NUM;
    c.pin_xclk = XCLK_GPIO_NUM; c.pin_pclk = PCLK_GPIO_NUM;
    c.pin_vsync = VSYNC_GPIO_NUM; c.pin_href = HREF_GPIO_NUM;
    c.pin_sccb_sda = SIOD_GPIO_NUM; c.pin_sccb_scl = SIOC_GPIO_NUM;
    c.pin_pwdn = PWDN_GPIO_NUM; c.pin_reset = RESET_GPIO_NUM;
    c.xclk_freq_hz = 20000000;
    c.pixel_format = PIXFORMAT_JPEG;
    c.jpeg_quality = JPEG_QUALITY;
    c.fb_location = CAMERA_FB_IN_PSRAM;
    // Two buffers + GRAB_LATEST: the sensor keeps capturing, so a press gets a frame from "now".
    c.fb_count = 2;
    c.grab_mode = CAMERA_GRAB_LATEST;

    // The driver sizes its buffers at init and never grows them, so start at the largest size
    // wanted later and then run at VGA.
    static constexpr framesize_t INIT_SIZES[] = {FRAMESIZE_UXGA, FRAMESIZE_SXGA, CAPTURE_SIZE};
    esp_err_t err = ESP_FAIL;
    for (framesize_t size : INIT_SIZES) {
        c.frame_size = size;
        err = esp_camera_init(&c);
        if (err == ESP_OK) { bufferSize = size; break; }
        Serial.printf("[CAM] init with %s buffers failed, error 0x%x\n",
                      size == FRAMESIZE_UXGA ? "UXGA" : (size == FRAMESIZE_SXGA ? "SXGA" : "VGA"), err);
        esp_camera_deinit();
    }
    if (err != ESP_OK) return isOk = false;
    sensor_t* s = esp_camera_sensor_get();
    pid = s->id.PID;
    flip = cam_flip_for(pid);
    setSize(s, CAPTURE_SIZE);
    if (bufferSize == FRAMESIZE_SXGA) hiresFrom = 2;
    Serial.printf("[CAM] buffers for %s, running at VGA, PSRAM %u free\n", bufferSize == FRAMESIZE_UXGA ? "UXGA" : (bufferSize == FRAMESIZE_SXGA ? "SXGA" : "VGA only"),
                  (unsigned)ESP.getFreePsram());
    readyMs = millis();
    isOk = true;
    printStatus();
    return true;
}

bool ok() { return isOk; }
const Shot& last() { return lastShot; }

bool hiresAvailable() { return isOk && bufferSize != CAPTURE_SIZE; }

/**
 * A frame that really has this size: after a size switch the queue still holds frames of the old
 * one. Skips `settle` good frames first. Null if none arrives in time.
 */
static camera_fb_t* grab(uint16_t w, uint16_t h, int settle) {
    uint32_t t0 = millis();
    int stale = 0;
    while (millis() - t0 < GRAB_TIMEOUT_MS) {
        camera_fb_t* fb = esp_camera_fb_get();
        if (!fb) return nullptr;
        uint16_t fw = 0, fh = 0;
        if (jpeg_size(fb->buf, fb->len, &fw, &fh) && fw == w && fh == h) {
            if (settle-- <= 0) {
                if (stale) Serial.printf("[CAM] skipped %d frame(s) of another size\n", stale);
                fb->width = fw;
                fb->height = fh;
                return fb;
            }
        } else {
            stale++;
        }
        esp_camera_fb_return(fb);
    }
    Serial.printf("[CAM] no %ux%u frame within %lu ms (%d of another size)\n", w, h, (unsigned long)GRAB_TIMEOUT_MS, stale);
    return nullptr;
}

/** Copies the frame to our own buffer, gives it back to the driver and fills the shot. */
static bool keep(camera_fb_t* fb, size_t firstLen, Shot& out);

bool capture(Shot& out) {
    if (!isOk) return false;
    camera_fb_t* fb = grab(CAPTURE_W, CAPTURE_H, 0);
    if (!fb) { Serial.println("[CAM] capture failed"); return false; }
    size_t firstLen = 0;
    // Diagnostic mitigation, NOT a root-cause fix: a black ~3.6 KB frame was seen once and
    // its cause is unknown. Grab one more if the frame is tiny; both sizes are reported.
    if (fb->len < SUSPICIOUSLY_SMALL_JPEG) {
        firstLen = fb->len;
        esp_camera_fb_return(fb);
        fb = grab(CAPTURE_W, CAPTURE_H, 0);
        if (!fb) { Serial.println("[CAM] capture failed on retry"); return false; }
        Serial.printf("[DIAG] small frame %u bytes -> retried, new frame %u bytes\n", (unsigned)firstLen, (unsigned)fb->len);
    }
    return keep(fb, firstLen, out);
}

bool captureHires(Shot& out) {
    if (!hiresAvailable()) return false;
    sensor_t* s = esp_camera_sensor_get();
    uint32_t t0 = millis();
    bool got = false;
    for (int i = hiresFrom; i < HIRES_STEP_COUNT && !got; i++) {
        const HiresStep& step = HIRES_STEPS[i];
        setSize(s, step.size);
        s->set_quality(s, step.quality);
        camera_fb_t* fb = grab(step.w, step.h, HIRES_SETTLE_FRAMES);
        if (fb) {
            got = keep(fb, 0, out);
            hiresFrom = i;  // steps that failed before it aren't tried again before a reboot (each costs seconds)
            if (got) Serial.printf("[CAM] high-res photo: %ux%u, quality %d, %u bytes, taken in %lu ms\n", out.width, out.height,
                                   step.quality, (unsigned)out.len, (unsigned long)(millis() - t0));
        } else {
            Serial.printf("[CAM] %ux%u at quality %d failed\n", step.w, step.h, step.quality);
        }
    }
    s->set_quality(s, JPEG_QUALITY);
    setSize(s, CAPTURE_SIZE);  // capture() skips what is left of the large frames
    return got;
}

static bool keep(camera_fb_t* fb, size_t firstLen, Shot& out) {
    if (fb->len > bufCap) {
        free(buf);
        bufCap = fb->len + 16 * 1024;
        buf = (uint8_t*)ps_malloc(bufCap);
        if (!buf) { bufCap = 0; esp_camera_fb_return(fb); Serial.println("[CAM] out of PSRAM"); return false; }
    }
    memcpy(buf, fb->buf, fb->len);
    lastShot.jpeg = buf;
    lastShot.len = fb->len;
    lastShot.width = fb->width;
    lastShot.height = fb->height;
    lastShot.id = nextId++;
    if (nextId == 0xFFFF) nextId = 1;  // 0xFFFF is reserved for "live ToF" readings
    lastShot.index = ++count;
    lastShot.takenAtMs = millis();
    lastShot.sinceInitMs = lastShot.takenAtMs - readyMs;
    lastShot.firstLen = firstLen;
    lastShot.sensorPid = pid;
    esp_camera_fb_return(fb);
    if (lastShot.len < SUSPICIOUSLY_SMALL_JPEG) {
        Serial.println("[CAM] warning: very small JPEG - lens covered, too dark, or camera not ready?");
    }
    Serial.printf("[DIAG] capture #%lu id %u, %ux%u, %u bytes, %lu ms after camera init, free heap %u, PSRAM %u\n",
                  (unsigned long)lastShot.index, lastShot.id, lastShot.width, lastShot.height, (unsigned)lastShot.len,
                  (unsigned long)lastShot.sinceInitMs, (unsigned)ESP.getFreeHeap(), (unsigned)ESP.getFreePsram());
    out = lastShot;
    return true;
}

}  // namespace camera
