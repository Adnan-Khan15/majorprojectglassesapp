// BLE protocol v2 frame layouts. ALL multi-byte fields are little-endian.
// Kotlin twin: android-app/.../ble/Frames.kt. Change both together, and the
// tests on both sides (test/test_core, FramesTest.kt) use the same byte examples.
//
// Characteristics (service 6e1a0001-...):
//   0002 CONTROL     indicate  image header (v1: 6 B, v2: 16 B)
//   0003 IMAGE_DATA  indicate  JPEG chunks, in order, <= 244 B
//   0004 RESULT_TEXT write     UTF-8 sentence (logged; kept for compatibility)
//   0005 COMMAND     write     phone -> glasses commands     [op u8][payload]
//   0006 EVENT       notify    glasses -> phone events       [type u8][board_ms u32][payload]
//   0007 AUDIO_UP    notify    mic audio / test payload      [audio header 8 B][data]
//   0008 AUDIO_DOWN  write-NR  speech audio / test payload   [audio header 8 B][data]
#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// ---- image header v2 (CONTROL) ----
#define IMG_HDR_V2_LEN 16
#define IMG_FLAG_QUESTION 0x01   // photo belongs to a hold-to-talk question
#define IMG_FLAG_RETRIED  0x02   // first frame was suspiciously small; this is the retry
#define IMG_FLAG_RESEND   0x04   // resent after RESEND_IMAGE
#define IMG_FLAG_NOTIFY   0x08   // chunks follow as AUDIO_UP notifications, stream STREAM_IMAGE (not IMAGE_DATA)
#define IMG_FLAG_PROXIMITY 0x10  // SHOW photo answering a critical proximity prompt (described like a tap)
#define IMG_FLAG_HIRES 0x20      // the high-res photo asked for with CMD_CAPTURE_HIRES (continues the same interaction)
typedef struct {
    uint8_t version;   // 2
    uint8_t flags;
    uint16_t image_id;
    uint32_t size;
    uint32_t crc32;
    uint16_t width, height;
} img_header_t;

// ---- audio frames (AUDIO_UP / AUDIO_DOWN) ----
#define AUDIO_HDR_LEN 8
#define AUDIO_FLAG_START 0x01
#define AUDIO_FLAG_END   0x02
#define AUDIO_CODEC_RAW   0
#define AUDIO_CODEC_ADPCM 1
#define STREAM_QUESTION   1   // up: hold-to-talk mic audio
#define STREAM_SPEECH     2   // down: spoken answer
#define STREAM_THROUGHPUT 3   // either way: test payload
#define STREAM_MIC_TEST   4   // up: Diagnostics record-and-play-back
#define STREAM_IMAGE      5   // up: photo chunks in fast (notify) mode, codec RAW
#define STREAM_PROX_ANSWER 6  // up: mic audio of a critical prompt's listen window ("yes" / "no")
#define STREAM_MENU 7         // up: mic audio of the language menu's listen window
typedef struct {
    uint8_t stream;
    uint8_t flags;
    uint16_t seq;
    int16_t predictor;    // ADPCM state at the START of this frame's data
    uint8_t step_index;
    uint8_t codec;
} audio_header_t;

// ---- events (EVENT) ----
#define EVT_PREFIX_LEN 5
enum {
    EVT_BUTTON_DOWN = 0x01,      // -
    EVT_BUTTON_UP = 0x02,        // u16 held_ms
    EVT_HOLD_DETECTED = 0x03,    // -
    EVT_RECORD_START = 0x04,     // u8 stream
    EVT_RECORD_STOP = 0x05,      // u8 stream, u16 frames, u8 reason (0 released, 1 time cap, 2 error, 3 cancelled)
    EVT_PHOTO_CAPTURED = 0x06,   // u16 image_id, u32 size, u16 press_to_capture_ms, u16 rejected_first_len, u8 mode
    EVT_TOF_RESULT = 0x07,       // u16 image_id (0xFFFF = live), u16 median_mm, u8 flags, u8 valid, u8 samples, u16 spread_mm
    EVT_PLAY_STARTED = 0x08,     // u8 stream
    EVT_PLAY_DONE = 0x09,        // u8 stream, u8 reason (0 finished, 1 stopped, 2 error), u16 underruns
    EVT_UNDERRUN = 0x0A,         // u8 stream, u16 count so far
    EVT_CREDITS = 0x0B,          // u8 stream, u16 allowed_seq (may send seq < allowed, mod 2^16)
    EVT_ERROR = 0x0C,            // u8 code, ASCII text
    EVT_CAPS = 0x0D,             // caps_t (CAPS_LEN bytes)
    EVT_PONG = 0x0E,             // u32 token
    EVT_THROUGHPUT_RESULT = 0x0F,// u8 dir (0 up, 1 down), u32 bytes, u16 frames, u16 missing, u32 duration_ms, u16 retries
    EVT_MIC_LEVEL = 0x10,        // i16 rms (dBFS x100), i16 peak (dBFS x100)
    EVT_IMAGE_ABORTED = 0x11,    // u16 image_id, u8 reason (0 phone abort, 1 link error)
    // Proximity mode (FEAT_PROXIMITY):
    EVT_PROX_STATE = 0x12,       // u8 on, u8 source (PROX_SRC_*)
    EVT_PROX_ALERT = 0x13,       // u8 phase (PROX_ALERT_*), u16 filtered distance mm
    EVT_TOF_FAULT = 0x14,        // u8 state (1 fault, 0 recovered), u16 consecutive failures, u16 re-inits so far
    EVT_PROX_ZONE = 0x15,        // u8 zone (0 clear .. 4 critical), u16 filtered mm (8190 = no target), i16 closing speed mm/s
    // Language menu (FEAT_MENU):
    EVT_MENU = 0x16,             // u8 phase (MENU_PHASE_*), u8 value
    // Battery (FEAT_BATTERY): every 5 min while connected, at once when it becomes low, and after CMD_BATTERY_READ.
    EVT_BATTERY = 0x17,          // u16 battery mV (0 = unknown), u8 percent (0xFF = unknown or charging), u8 flags (BAT_FLAG_* in battery.h: 1 low, 2 unknown, 4 charging)
};
#define PROX_SRC_BOOT 0
#define PROX_SRC_TRIPLE_TAP 1
#define PROX_SRC_PHONE 2
#define PROX_SRC_CONSOLE 3
// Alert phases: 0 = prompt raised (alert tone played), others = how it ended (same numbers as
// prox_choice_t). 2 (double tap) and 3 (timeout) were sent by firmware 0.7.0 only; don't reuse them.
// While the mic listens: EVT_RECORD_START / EVT_RECORD_STOP with STREAM_PROX_ANSWER.
#define PROX_ALERT_PROMPT 0
#define PROX_ALERT_SHOW 1
#define PROX_ALERT_CANCELLED 4
#define PROX_ALERT_IGNORED_VOICE 5   // said no
#define PROX_ALERT_NO_ANSWER 6       // silence, nothing recognised, or recognition failed
#define MENU_PHASE_OPEN 0    // the button now selects; value 0
#define MENU_PHASE_TAPS 1    // value = 1, 2 or 3 taps
#define MENU_PHASE_ENDED 2   // value = menu_end_t (1 phone, 2 timeout, 4 critical alert)
#define TOF_LIVE_IMAGE_ID 0xFFFF
#define MODE_TAP 0
#define MODE_QUESTION 1
#define MODE_PHONE 2
#define MODE_PROXIMITY 3   // SHOW (said yes, or a tap) during a critical prompt
#define MODE_HIRES 4       // EVT_PHOTO_CAPTURED only: the photo for CMD_CAPTURE_HIRES

// Error codes (EVT_ERROR)
enum {
    ERR_CAMERA = 1, ERR_NOT_SUBSCRIBED = 2, ERR_BUSY = 3, ERR_MIC = 4, ERR_SPEAKER = 5, ERR_BAD_COMMAND = 6,
    ERR_BAD_VALUE = 7,
};

// ---- commands (COMMAND) ----
enum {
    CMD_CAPTURE = 0x01,          // u8 mode
    CMD_STOP_PLAYBACK = 0x02,    // -
    CMD_SET_VOLUME = 0x03,       // u8 volume (% of ceiling)
    CMD_PLAY_TONE = 0x04,        // u16 hz, u16 ms
    CMD_GET_CAPS = 0x05,         // -
    CMD_PING = 0x06,             // u32 token
    CMD_RESEND_IMAGE = 0x07,     // u16 image_id
    CMD_ABORT_IMAGE = 0x08,      // -
    CMD_THROUGHPUT_UP = 0x09,    // u32 bytes
    CMD_THROUGHPUT_DOWN = 0x0A,  // u32 bytes (announces a test on AUDIO_DOWN)
    CMD_SET_PARAM = 0x0B,        // u8 param, u16 value
    CMD_MIC_MONITOR = 0x0C,      // u8 on
    CMD_TOF_READ = 0x0D,         // u8 samples
    CMD_EARCON = 0x0E,           // u8 earcon (0 listening, 1 thinking, 2 error, 3 ready)
    CMD_MIC_TEST = 0x0F,         // u8 seconds: record and stream on STREAM_MIC_TEST
    CMD_PROXIMITY = 0x10,        // u8: 0 off, 1 on, 2 query. Answered with EVT_PROX_STATE
    CMD_PROX_CONFIG = 0x11,      // prox_wire_t (PROX_CONFIG_LEN bytes), applied all at once or rejected (ERR_BAD_VALUE)
    // Critical prompt (FEAT_PROX_VOICE):
    CMD_PROX_ASKED = 0x12,       // -: the spoken question has finished (on the glasses or the phone); open the mic
    CMD_PROX_ANSWER = 0x13,      // u8: 0 nothing recognised, 1 yes, 2 no (prox_answer_t)
    // Reading (FEAT_HIRES): one photo at the largest size that works, then back to VGA. Comes with
    // IMG_FLAG_HIRES and no ToF event. ERR_BUSY (button in use) or ERR_CAMERA if it can't be taken.
    CMD_CAPTURE_HIRES = 0x14,    // -
    // Language menu (FEAT_MENU):
    CMD_MENU = 0x15,             // u8 on, u8 timeout_s (1-120). Answered with EVT_MENU
    CMD_MENU_LISTEN = 0x16,      // u8 seconds (1-8): open the mic once the speaker is silent (STREAM_MENU)
    // Battery (FEAT_BATTERY):
    CMD_BATTERY_READ = 0x17,     // -: answered with EVT_BATTERY (the phone asks once per connection)
};
enum {
    PARAM_HOLD_MS = 1, PARAM_TOF_SAMPLES = 2, PARAM_MIC_GAIN_X10 = 3, PARAM_CEILING = 4,
    PARAM_DATA_LEN = 5,     // LL data length request (experiments, not saved)
    PARAM_IMAGE_MODE = 6,   // 0 = indications on IMAGE_DATA (default), 1 = notifications on AUDIO_UP stream 5
    PARAM_TAP_GAP_MS = 7,   // multi-tap window, 200-800 ms (default 400)
};

// ---- proximity settings (CMD_PROX_CONFIG payload) ----
#define PROX_CONFIG_LEN 16
typedef struct {
    uint16_t slow_mm, medium_mm, fast_mm, critical_mm, hyst_mm;
    uint8_t debounce_n;
    uint8_t cooldown_s;
    uint16_t approach_mm_s;   // 0 = no approach escalation
    uint8_t listen_s;         // yes / no listen window, 2-8 s (firmware 0.7.0: decision window)
    uint8_t budget_ms;        // fast ranging timing budget
} prox_wire_t;

// ---- capabilities (EVT_CAPS payload) ----
// Byte 24 (reserved, always 0 before firmware 0.7.0) = proximity mode on. Only meaningful
// with FEAT_PROXIMITY.
#define CAPS_LEN 25
#define FEAT_CAMERA 0x01
#define FEAT_TOF    0x02
#define FEAT_SPEAKER 0x04
#define FEAT_MIC    0x08
#define FEAT_PSRAM  0x10
#define FEAT_IMG_NOTIFY 0x20     // supports PARAM_IMAGE_MODE = 1
#define FEAT_SPEECH_STREAM 0x40  // plays STREAM_SPEECH audio from AUDIO_DOWN with credits
#define FEAT_HOLD_TO_TALK 0x80   // tap/hold button + STREAM_QUESTION mic audio
#define FEAT_PROXIMITY 0x100     // proximity beeper: CMD_PROXIMITY / CMD_PROX_CONFIG, EVT_PROX_* / EVT_TOF_FAULT
#define FEAT_PROX_VOICE 0x200    // critical prompt listens for yes / no: STREAM_PROX_ANSWER, CMD_PROX_ASKED / CMD_PROX_ANSWER
#define FEAT_HIRES 0x400         // CMD_CAPTURE_HIRES
#define FEAT_MENU 0x800          // CMD_MENU / CMD_MENU_LISTEN, EVT_MENU, STREAM_MENU
#define FEAT_BATTERY 0x1000      // CMD_BATTERY_READ, EVT_BATTERY
#define TOF_TYPE_NONE 0
#define TOF_TYPE_VL53L0X 1
typedef struct {
    uint8_t protocol;
    uint8_t fw_major, fw_minor, fw_patch;
    uint32_t features;
    uint16_t audio_rate;
    uint16_t samples_per_frame;
    uint8_t codec;
    uint8_t tof_type;
    uint8_t reset_reason;
    uint8_t volume;
    uint8_t ceiling;
    uint16_t hold_ms;
    uint16_t ring_frames;
    uint16_t prebuffer_frames;
    uint8_t tof_samples;
    uint8_t prox_on;
} caps_t;

// ---- little-endian helpers ----
static inline void put_u16(uint8_t* p, uint16_t v) { p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); }
static inline void put_u32(uint8_t* p, uint32_t v) { put_u16(p, (uint16_t)v); put_u16(p + 2, (uint16_t)(v >> 16)); }
static inline uint16_t get_u16(const uint8_t* p) { return (uint16_t)(p[0] | (p[1] << 8)); }
static inline uint32_t get_u32(const uint8_t* p) { return get_u16(p) | ((uint32_t)get_u16(p + 2) << 16); }

size_t img_header_pack(const img_header_t* h, uint8_t* out);           // returns IMG_HDR_V2_LEN
size_t audio_header_pack(const audio_header_t* h, uint8_t* out);       // returns AUDIO_HDR_LEN
int audio_header_unpack(const uint8_t* in, size_t len, audio_header_t* h);  // 0 ok, -1 short
size_t caps_pack(const caps_t* c, uint8_t* out);                       // returns CAPS_LEN
size_t prox_wire_pack(const prox_wire_t* w, uint8_t* out);             // returns PROX_CONFIG_LEN
int prox_wire_unpack(const uint8_t* in, size_t len, prox_wire_t* w);   // 0 ok, -1 short
/** Writes the 5-byte event prefix; returns EVT_PREFIX_LEN. */
size_t evt_prefix(uint8_t* out, uint8_t type, uint32_t board_ms);

/** True if `seq` is before `allowed` in 16-bit wrap-around order (credit check). */
static inline int seq_before(uint16_t seq, uint16_t allowed) { return (int16_t)(seq - allowed) < 0; }

#ifdef __cplusplus
}
#endif
