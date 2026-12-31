#pragma once
#include <stdint.h>

// Private adapter -> NP2kai ABI. The adapter owns the image and all buffers
// until retro_deinit. No host pointers are written to a machine snapshot.
typedef struct NecCdTrack {
    uint32_t start, index, end;  // LBA of pregap, INDEX 01, exclusive end
    uint32_t sectorSize, audio;
} NecCdTrack;

typedef struct NecCdV1 {
    uint32_t size, tracks;
    NecCdTrack toc[99];
    void* image;
    int (*read)(void* image, uint32_t lba, void* dest, uint32_t bytes, int raw);
} NecCdV1;
