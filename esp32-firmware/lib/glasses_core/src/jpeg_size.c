#include "jpeg_size.h"

int jpeg_size(const uint8_t* b, size_t len, uint16_t* width, uint16_t* height) {
    if (len < 4 || b[0] != 0xFF || b[1] != 0xD8) return 0;
    size_t i = 2;
    while (i + 9 <= len) {
        if (b[i] != 0xFF) return 0;
        uint8_t m = b[i + 1];
        if (m == 0xFF) { i++; continue; }           // fill byte
        if (m == 0xD9 || m == 0xDA) return 0;       // image data before any SOF
        if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
            *height = (uint16_t)((b[i + 5] << 8) | b[i + 6]);
            *width = (uint16_t)((b[i + 7] << 8) | b[i + 8]);
            return *width > 0 && *height > 0;
        }
        size_t seg = ((size_t)b[i + 2] << 8) | b[i + 3];
        if (seg < 2) return 0;
        i += 2 + seg;
    }
    return 0;
}
