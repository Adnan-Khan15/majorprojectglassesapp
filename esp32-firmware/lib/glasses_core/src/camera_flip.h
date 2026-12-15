// Which way each camera sensor must be flipped so photos leave the board turned, never mirrored.
#pragma once
#include <stdint.h>

#define CAM_PID_OV2640 0x0026
#define CAM_PID_OV3660 0x3660
#define CAM_PID_OV5640 0x5640

typedef struct { uint8_t vflip, hmirror; } cam_flip_t;

/**
 * The camera is mounted turned, so the image must be rotated by 180 degrees (both flips). The phone then
 * turns it the last 90 degrees (PhotoRotation). The OV3660's native image is already flipped vertically
 * compared with the OV2640's (Espressif's CameraWebServer example corrects that too), so it needs only the
 * horizontal one: with both, its photos are mirrored. An OV5640 is untested and treated like the OV2640.
 */
static inline cam_flip_t cam_flip_for(uint16_t pid) {
    cam_flip_t f = {(uint8_t)(pid == CAM_PID_OV3660 ? 0 : 1), 1};
    return f;
}

static inline const char* cam_sensor_name(uint16_t pid) {
    return pid == CAM_PID_OV2640 ? "OV2640" : pid == CAM_PID_OV3660 ? "OV3660" : pid == CAM_PID_OV5640 ? "OV5640" : "unknown sensor";
}
