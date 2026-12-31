#pragma once
#include <cstddef>
#include <cstdint>
#include "memory_region.h"

constexpr uint32_t NEC_CORE_ABI = 2;
enum NecCapability : uint32_t {
    NEC_EMBEDDED_DISKS=1u<<0,
    NEC_HARD_DISK=1u<<1,
    NEC_VERIFY_FLOPPY=1u<<2,
    NEC_CD_ROM=1u<<3  // startup_cd_rom, diskPath(2), read-only
};
struct NecHost {
    void (*video)(const uint32_t* rgba, unsigned width, unsigned height);
    void (*audio)(const int16_t* stereo, size_t frames, unsigned rate);
    void (*message)(const char* text);
    void (*midi)(uint8_t byte);
    void (*warning)(const char* text);
    bool (*wantVideo)(unsigned width, unsigned height);
    void (*dosFile)(unsigned op,const char* name,int result);
};

// Calls belong to one emulation thread. Keys use libretro/SDL 1 key numbers.
struct NecCore {
    uint32_t version, size, platform, capabilities;
    const char* name;
    bool (*open)(const char* directory, const char* disk, const char* secondDisk, int mode, NecHost host);
    void (*frame)();
    void (*key)(int code, bool pressed);
    void (*mouse)(int dx, int dy, unsigned buttons);
    bool (*mount)(int drive, const char* path, int index, bool duringPlay);
    bool (*flush)();
    void (*reset)();
    void (*close)();
    double (*fps)();
    bool (*enableMouse)(bool enabled);
    bool (*saveState)(const char* path);
    bool (*checkState)(const char* path);
    bool (*loadState)(const char* path);
    const char* (*diskPath)(int drive);
    // Complete guest mouse transactions, used for suggestions rather than input routing.
    unsigned (*mouseReads)();
    size_t (*memory)(NecMemoryRegion* regions, size_t capacity);
    // Read-only CPU and device snapshot. Copy before the next core call.
    const char* (*debug)();
};

#if defined(_WIN32)
using NecCoreEntry = const NecCore* (*)();
#if defined(NEC_CORE_EXPORT)
extern "C" __declspec(dllexport) const NecCore* nec_core_v2();
#endif
#else
extern "C" __attribute__((visibility("default"))) const NecCore* nec_core_v2();
#endif
