#include "speaker.h"
#include <Arduino.h>
#include <driver/i2s.h>
#include <math.h>
#include "ble_link.h"
#include "glasses_frames.h"
#include "ima_adpcm.h"
#include "pins.h"
#include "settings.h"

namespace speaker {

static constexpr i2s_port_t PORT = I2S_NUM_1;  // I2S0 is reserved for the PDM mic
static constexpr int DMA_BUF_LEN = 256;        // samples per DMA buffer
static constexpr int DMA_BUF_COUNT = 6;        // ~96 ms of buffering
static constexpr int BLOCK = 128;              // samples written per i2s_write
static constexpr uint32_t DRAIN_MS = (DMA_BUF_LEN * DMA_BUF_COUNT * 1000) / SAMPLE_RATE + 10;
static constexpr int EDGE_SAMPLES = 80;        // 5 ms fade in/out on every tone: no clicks
static constexpr int STREAM_FADE_SAMPLES = 160;  // 10 ms fade-in at the start of speech
static constexpr uint32_t RING_SAMPLES = (uint32_t)RING_FRAMES * FRAME_SAMPLES;
static constexpr uint16_t CREDIT_EVERY_FRAMES = 8;

struct ToneCmd { uint16_t hz; uint16_t ms; uint32_t gen; };

static bool isOk = false;
static QueueHandle_t toneQ = nullptr;
static TaskHandle_t task = nullptr;
static volatile bool toneActive = false;
static volatile uint32_t drainUntil = 0;
// stop() bumps the generation; queued/playing items from an older generation are dropped.
static volatile uint32_t generation = 0;
static volatile int32_t gainQ15 = 0;

// ---- speech stream: single producer (BLE task) / single consumer (audio task) ring ----
static int16_t* ring = nullptr;                 // PSRAM
static volatile uint32_t writeTotal = 0;        // samples ever written in this stream
static volatile uint32_t readTotal = 0;         // samples ever played in this stream
static volatile bool streamActive = false;      // START seen, not finished
static volatile bool streamEnded = false;       // END seen
static volatile bool streamNew = false;         // tells the audio task to send initial credits
static volatile uint16_t nextSeq = 0;
static volatile uint16_t lostFrames = 0, overflowFrames = 0;
static portMUX_TYPE ringMux = portMUX_INITIALIZER_UNLOCKED;

void applyVolume() {
    const Settings& s = settings::get();
    gainQ15 = (int32_t)(32767L * s.ceilingPct / 100 * s.volume / 100);
}

static void writeStereo(const int16_t* mono, int n) {
    int16_t st[BLOCK * 2];
    for (int i = 0; i < n; i++) { st[2 * i] = mono[i]; st[2 * i + 1] = mono[i]; }
    size_t written = 0;
    i2s_write(PORT, st, (size_t)n * 4, &written, portMAX_DELAY);
}

static void playTone(const ToneCmd& t) {
    const int total = (int)((uint32_t)t.ms * SAMPLE_RATE / 1000);
    const float w = 2.0f * (float)M_PI * t.hz / SAMPLE_RATE;
    int16_t buf[BLOCK];
    float phase = 0;
    for (int done = 0; done < total && t.gen == generation;) {
        int n = min(BLOCK, total - done);
        for (int i = 0; i < n; i++, done++) {
            float env = 1.0f;
            if (done < EDGE_SAMPLES) env = (float)done / EDGE_SAMPLES;
            else if (total - done < EDGE_SAMPLES) env = (float)(total - done) / EDGE_SAMPLES;
            float v = t.hz ? sinf(phase) * env : 0.0f;
            phase += w;
            if (phase > 2 * (float)M_PI) phase -= 2 * (float)M_PI;
            buf[i] = (int16_t)(v * gainQ15);
        }
        writeStereo(buf, n);
    }
}

static void sendCredits(uint32_t framesPlayed) {
    uint8_t p[3];
    p[0] = STREAM_SPEECH;
    put_u16(p + 1, (uint16_t)(framesPlayed + RING_FRAMES));  // seq numbers start at 0 per stream
    ble::sendEvent(EVT_CREDITS, p, 3);
}

static void sendPlayDone(uint8_t reason, uint16_t underruns) {
    uint8_t p[4];
    p[0] = STREAM_SPEECH;
    p[1] = reason;
    put_u16(p + 2, underruns);
    ble::sendEvent(EVT_PLAY_DONE, p, 4);
}

/** Plays the current speech stream to the end (or until stopped). Runs on the audio task. */
static void playStream() {
    const uint32_t gen = generation;
    bool playing = false;
    uint16_t underruns = 0;
    uint32_t lastUnderrunEvt = 0, creditedFrames = 0, fade = 0;
    int16_t buf[BLOCK];
    uint32_t startMs = millis();
    while (gen == generation) {
        if (streamNew) { streamNew = false; sendCredits(0); creditedFrames = 0; }
        uint32_t avail = writeTotal - readTotal;
        if (!playing) {
            if (avail >= (uint32_t)PREBUFFER_FRAMES * FRAME_SAMPLES || (streamEnded && avail > 0)) {
                playing = true;
                fade = 0;
                uint8_t p = STREAM_SPEECH;
                ble::sendEvent(EVT_PLAY_STARTED, &p, 1);
                Serial.printf("[SPK] speech playback started after %lu ms of buffering (%lu samples)\n",
                              (unsigned long)(millis() - startMs), (unsigned long)avail);
            } else if (streamEnded) {
                break;  // empty stream
            } else if (millis() - startMs > 5000) {
                Serial.println("[SPK] speech stream stalled before playback; giving up");
                break;
            } else {
                vTaskDelay(pdMS_TO_TICKS(5));
                continue;
            }
        }
        if (avail == 0) {
            if (streamEnded) break;  // finished normally
            // Underrun: keep the I2S clock fed with silence until more speech arrives.
            memset(buf, 0, sizeof buf);
            writeStereo(buf, BLOCK);
            underruns++;
            if (millis() - lastUnderrunEvt > 500) {
                lastUnderrunEvt = millis();
                uint8_t p[3]; p[0] = STREAM_SPEECH; put_u16(p + 1, underruns);
                ble::sendEvent(EVT_UNDERRUN, p, 3);
            }
            continue;
        }
        int n = (int)min<uint32_t>(avail, BLOCK);
        uint32_t r = readTotal;
        for (int i = 0; i < n; i++) {
            int32_t v = (int32_t)ring[(r + i) % RING_SAMPLES] * gainQ15 >> 15;
            if (fade < STREAM_FADE_SAMPLES) { v = v * (int32_t)fade / STREAM_FADE_SAMPLES; fade++; }
            buf[i] = (int16_t)v;
        }
        writeStereo(buf, n);
        readTotal = r + n;
        uint32_t framesPlayed = readTotal / FRAME_SAMPLES;
        if (framesPlayed - creditedFrames >= CREDIT_EVERY_FRAMES) { creditedFrames = framesPlayed; sendCredits(framesPlayed); }
    }
    bool stopped = gen != generation;
    // If stopped, stop() already cleared streamActive, and a NEW stream may have set it again.
    if (!stopped) streamActive = false;
    drainUntil = millis() + DRAIN_MS;
    sendPlayDone(stopped ? 1 : 0, underruns);
    Serial.printf("[SPK] speech %s: %lu samples (%.1f s), %u underruns, %u lost frames, %u overflow frames\n",
                  stopped ? "STOPPED" : "finished", (unsigned long)readTotal, readTotal / (float)SAMPLE_RATE,
                  underruns, lostFrames, overflowFrames);
}

static void audioTask(void*) {
    ToneCmd t;
    for (;;) {
        // Tones first (earcons are short); then speech.
        if (xQueueReceive(toneQ, &t, pdMS_TO_TICKS(streamActive ? 0 : 20)) == pdTRUE) {
            toneActive = true;
            if (t.gen == generation) playTone(t);
            if (uxQueueMessagesWaiting(toneQ) == 0) {
                toneActive = false;
                drainUntil = millis() + DRAIN_MS;
            }
            continue;
        }
        if (streamActive) playStream();
    }
}

bool begin() {
    i2s_config_t cfg = {};
    cfg.mode = (i2s_mode_t)(I2S_MODE_MASTER | I2S_MODE_TX);
    cfg.sample_rate = SAMPLE_RATE;
    cfg.bits_per_sample = I2S_BITS_PER_SAMPLE_16BIT;
    cfg.channel_format = I2S_CHANNEL_FMT_RIGHT_LEFT;
    cfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
    cfg.intr_alloc_flags = 0;
    cfg.dma_buf_count = DMA_BUF_COUNT;
    cfg.dma_buf_len = DMA_BUF_LEN;
    cfg.use_apll = false;
    cfg.tx_desc_auto_clear = true;  // DMA outputs silence when we have nothing to play
    esp_err_t err = i2s_driver_install(PORT, &cfg, 0, nullptr);
    if (err != ESP_OK) {
        Serial.printf("[SPK] I2S1 driver install failed: 0x%x\n", err);
        return isOk = false;
    }
    i2s_pin_config_t pins = {};
    pins.mck_io_num = I2S_PIN_NO_CHANGE;
    pins.bck_io_num = PIN_I2S_BCLK;
    pins.ws_io_num = PIN_I2S_LRC;
    pins.data_out_num = PIN_I2S_DOUT;
    pins.data_in_num = I2S_PIN_NO_CHANGE;
    err = i2s_set_pin(PORT, &pins);
    if (err != ESP_OK) {
        Serial.printf("[SPK] I2S1 pin config failed: 0x%x\n", err);
        return isOk = false;
    }
    i2s_zero_dma_buffer(PORT);
    ring = (int16_t*)ps_malloc(RING_SAMPLES * sizeof(int16_t));
    if (!ring) Serial.println("[SPK] !! no PSRAM for the speech buffer; only tones will play");
    applyVolume();
    toneQ = xQueueCreate(16, sizeof(ToneCmd));
    xTaskCreatePinnedToCore(audioTask, "spk", 8192, nullptr, 5, &task, 1);
    Serial.printf("[SPK] I2S1 TX ready: BCLK %d, LRC %d, DOUT %d, %lu Hz; ceiling %u%%, volume %u%%; speech buffer %u ms\n",
                  PIN_I2S_BCLK, PIN_I2S_LRC, PIN_I2S_DOUT, (unsigned long)SAMPLE_RATE,
                  settings::get().ceilingPct, settings::get().volume, (unsigned)(RING_SAMPLES * 1000 / SAMPLE_RATE));
    return isOk = true;
}

bool ok() { return isOk; }

void tone(uint16_t hz, uint16_t ms) {
    if (!isOk) return;
    ToneCmd t{hz, ms, generation};
    toneActive = true;  // set before the task picks it up, so busy() is true immediately
    xQueueSend(toneQ, &t, 0);
}

void earcon(Earcon e) {
    switch (e) {
        case Earcon::Listening: tone(660, 60); tone(990, 90); break;  // rising: "speak now"
        case Earcon::Thinking:  tone(520, 70); tone(0, 60); tone(520, 70); break;
        case Earcon::Error:     tone(330, 250); break;
        case Earcon::Ready:     tone(880, 80); break;
        case Earcon::ProxOn:    tone(660, 70); tone(880, 70); tone(1175, 110); break;   // rising three
        case Earcon::ProxOff:   tone(1175, 70); tone(880, 70); tone(660, 110); break;   // falling three
        case Earcon::ProxAlert:  // two-tone siren, ~0.75 s: unlike any beep or earcon
            for (int i = 0; i < 3; i++) { tone(1760, 120); tone(1175, 120); }
            break;
        case Earcon::SensorFault: tone(400, 150); tone(0, 80); tone(300, 300); break;  // low, falling
    }
}

bool speaking() { return streamActive; }

bool busy() {
    return toneActive || streamActive || uxQueueMessagesWaiting(toneQ) > 0 || (int32_t)(millis() - drainUntil) < 0;
}

void waitIdle(uint32_t timeoutMs) {
    uint32_t t0 = millis();
    while (busy() && millis() - t0 < timeoutMs) delay(5);
}

void stop() {
    if (!isOk) return;
    generation = generation + 1;
    streamActive = false;
    xQueueReset(toneQ);
    i2s_zero_dma_buffer(PORT);
}

void onSpeechFrame(const uint8_t* d, size_t len) {
    if (!ring || !isOk) return;
    audio_header_t h;
    if (audio_header_unpack(d, len, &h) != 0 || h.codec != AUDIO_CODEC_ADPCM) return;
    if (h.flags & AUDIO_FLAG_START) {
        if (streamActive) stop();  // a new answer replaces one still playing
        portENTER_CRITICAL(&ringMux);
        writeTotal = 0; readTotal = 0;
        streamEnded = false;
        nextSeq = h.seq;
        lostFrames = 0; overflowFrames = 0;
        streamNew = true;
        streamActive = true;
        portEXIT_CRITICAL(&ringMux);
    }
    if (!streamActive) return;  // frames of a stream that was stopped
    if (h.seq != nextSeq) lostFrames += (uint16_t)(h.seq - nextSeq);  // skip the gap: shorter, not corrupt
    nextSeq = h.seq + 1;
    size_t dataLen = len - AUDIO_HDR_LEN;
    uint32_t samples = (uint32_t)dataLen * 2;
    if (writeTotal + samples - readTotal > RING_SAMPLES) {
        overflowFrames++;  // the phone sent beyond its credits
    } else {
        int16_t pcm[FRAME_SAMPLES * 2];
        if (samples > sizeof pcm / sizeof pcm[0]) samples = sizeof pcm / sizeof pcm[0];
        ima_state_t st = {h.predictor, h.step_index};
        ima_decode(&st, d + AUDIO_HDR_LEN, samples / 2, pcm);
        uint32_t w = writeTotal;
        for (uint32_t i = 0; i < samples; i++) ring[(w + i) % RING_SAMPLES] = pcm[i];
        writeTotal = w + samples;
    }
    if (h.flags & AUDIO_FLAG_END) streamEnded = true;
}

}  // namespace speaker
