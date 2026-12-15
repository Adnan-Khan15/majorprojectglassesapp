// The real pixel size of a JPEG, read from its SOF marker. The camera driver labels a frame
// with the size that is configured NOW, which is wrong for frames captured just before a
// size switch, so a high-res capture checks the picture itself. Pure C (host-tested).
#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** 1 and the size if a SOF marker was found, else 0. */
int jpeg_size(const uint8_t* jpeg, size_t len, uint16_t* width, uint16_t* height);

#ifdef __cplusplus
}
#endif
