// MAX98357A speaker on I2S1 (standard TX), 16 kHz, 16-bit. The same sample is sent on
// both L and R, so whatever the amp's SD-pin channel mode is, it plays the full signal.
// Loudness is capped by a software ceiling (default 50% of full scale) to protect the
// 1 W / 8 ohm speaker; volume is a percentage OF that ceiling.
//
// Two sources: local tones/earcons, and the phone's speech streamed over AUDIO_DOWN
// (STREAM_SPEECH, IMA ADPCM frames) into a PSRAM ring with flow-control credits.
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace speaker {

constexpr uint32_t SAMPLE_RATE = 16000;
constexpr uint16_t FRAME_SAMPLES = 400;      // one AUDIO_DOWN frame = 25 ms
constexpr uint16_t RING_FRAMES = 80;         // 2 s of speech buffered on the glasses
constexpr uint16_t PREBUFFER_FRAMES = 16;    // 400 ms collected before playback starts

// 0-3 as before (CMD_EARCON); 4-7 proximity mode.
enum class Earcon : uint8_t { Listening, Thinking, Error, Ready, ProxOn, ProxOff, ProxAlert, SensorFault };

bool begin();
bool ok();
/** Applies the volume/ceiling from settings (call after changing them). */
void applyVolume();
/** Queues a tone (hz = 0 is a gap). Returns immediately. */
void tone(uint16_t hz, uint16_t ms);
void earcon(Earcon e);
/** True while a tone or speech is queued, playing, or still draining from DMA. */
bool busy();
/** True while a speech stream is being received or played. */
bool speaking();
/** Blocks until idle or the timeout passes. */
void waitIdle(uint32_t timeoutMs);
/** Stops tones and speech immediately (barge-in). */
void stop();
/** AUDIO_DOWN frame for STREAM_SPEECH (called on the BLE host task; quick). */
void onSpeechFrame(const uint8_t* frame, size_t len);

}  // namespace speaker
