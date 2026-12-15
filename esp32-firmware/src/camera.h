// Onboard camera: VGA JPEG (one UXGA / SXGA photo on request, for reading), turned by the sensor
// for how it is mounted (camera_flip.h). Each capture is copied into a
// PSRAM buffer so the frame buffer goes straight back to the driver and the last
// photo can be resent if the phone reports a bad transfer.
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace camera {

struct Shot {
    const uint8_t* jpeg = nullptr;
    size_t len = 0;
    uint16_t width = 0, height = 0;
    uint16_t id = 0;            // increments per capture (image_id on the wire)
    uint32_t index = 0;         // captures since boot
    uint32_t takenAtMs = 0;     // millis() when the frame was obtained
    uint32_t sinceInitMs = 0;   // ms since camera init (diagnostics)
    size_t firstLen = 0;        // size of a rejected too-small first frame, 0 if none
    uint16_t sensorPid = 0;
};

bool begin();
bool ok();
/** Grabs a frame (retrying once if suspiciously small). False on failure. */
bool capture(Shot& out);
/** True if the buffers are large enough for captureHires(). */
bool hiresAvailable();
/**
 * One photo at the largest size that works (UXGA, else SXGA) with better JPEG quality, then the
 * sensor goes back to VGA whatever happened. False if no large photo could be taken.
 */
bool captureHires(Shot& out);
/** Serial `cam`: sensor model, size and the orientation read back from the sensor. */
void printStatus();
/** Serial `cam <vflip> <hmirror>`: tries another orientation until the next restart. */
void setFlip(bool vflip, bool hmirror);
/** The last successful capture (valid until the next capture). */
const Shot& last();

}  // namespace camera
