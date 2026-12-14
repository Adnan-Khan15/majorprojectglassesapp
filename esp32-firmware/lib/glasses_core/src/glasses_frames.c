#include "glasses_frames.h"

size_t img_header_pack(const img_header_t* h, uint8_t* o) {
    o[0] = h->version;
    o[1] = h->flags;
    put_u16(o + 2, h->image_id);
    put_u32(o + 4, h->size);
    put_u32(o + 8, h->crc32);
    put_u16(o + 12, h->width);
    put_u16(o + 14, h->height);
    return IMG_HDR_V2_LEN;
}

size_t audio_header_pack(const audio_header_t* h, uint8_t* o) {
    o[0] = h->stream;
    o[1] = h->flags;
    put_u16(o + 2, h->seq);
    put_u16(o + 4, (uint16_t)h->predictor);
    o[6] = h->step_index;
    o[7] = h->codec;
    return AUDIO_HDR_LEN;
}

int audio_header_unpack(const uint8_t* in, size_t len, audio_header_t* h) {
    if (len < AUDIO_HDR_LEN) return -1;
    h->stream = in[0];
    h->flags = in[1];
    h->seq = get_u16(in + 2);
    h->predictor = (int16_t)get_u16(in + 4);
    h->step_index = in[6] > 88 ? 88 : in[6];
    h->codec = in[7];
    return 0;
}

size_t caps_pack(const caps_t* c, uint8_t* o) {
    o[0] = c->protocol;
    o[1] = c->fw_major; o[2] = c->fw_minor; o[3] = c->fw_patch;
    put_u32(o + 4, c->features);
    put_u16(o + 8, c->audio_rate);
    put_u16(o + 10, c->samples_per_frame);
    o[12] = c->codec;
    o[13] = c->tof_type;
    o[14] = c->reset_reason;
    o[15] = c->volume;
    o[16] = c->ceiling;
    put_u16(o + 17, c->hold_ms);
    put_u16(o + 19, c->ring_frames);
    put_u16(o + 21, c->prebuffer_frames);
    o[23] = c->tof_samples;
    o[24] = c->prox_on ? 1 : 0;
    return CAPS_LEN;
}

size_t evt_prefix(uint8_t* o, uint8_t type, uint32_t board_ms) {
    o[0] = type;
    put_u32(o + 1, board_ms);
    return EVT_PREFIX_LEN;
}

size_t prox_wire_pack(const prox_wire_t* w, uint8_t* o) {
    put_u16(o, w->slow_mm);
    put_u16(o + 2, w->medium_mm);
    put_u16(o + 4, w->fast_mm);
    put_u16(o + 6, w->critical_mm);
    put_u16(o + 8, w->hyst_mm);
    o[10] = w->debounce_n;
    o[11] = w->cooldown_s;
    put_u16(o + 12, w->approach_mm_s);
    o[14] = w->decision_s;
    o[15] = w->budget_ms;
    return PROX_CONFIG_LEN;
}

int prox_wire_unpack(const uint8_t* in, size_t len, prox_wire_t* w) {
    if (len < PROX_CONFIG_LEN) return -1;
    w->slow_mm = get_u16(in);
    w->medium_mm = get_u16(in + 2);
    w->fast_mm = get_u16(in + 4);
    w->critical_mm = get_u16(in + 6);
    w->hyst_mm = get_u16(in + 8);
    w->debounce_n = in[10];
    w->cooldown_s = in[11];
    w->approach_mm_s = get_u16(in + 12);
    w->decision_s = in[14];
    w->budget_ms = in[15];
    return 0;
}
