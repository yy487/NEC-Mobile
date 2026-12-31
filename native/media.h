#pragma once
#include <cstdint>
#include <cstdio>
#include <functional>

// Only opaque handles and C types cross the host/core shared-library boundary.
struct Media;
extern "C" {
#ifndef _WIN32
#pragma GCC visibility push(default)
#endif
Media* mediaOpen(const char* path, int flags);
int mediaClose(Media*);
int64_t mediaSeek(Media*, int64_t offset, int origin);
int64_t mediaSize(Media*);
int64_t mediaRead(Media*, void*, size_t);
int64_t mediaWrite(Media*, const void*, size_t);
int mediaResize(Media*, int64_t);
int mediaSync(Media*);
#ifndef _WIN32
#pragma GCC visibility pop
#endif
}
bool mediaIsPacked(const Media* file);
constexpr size_t mediaBlock = 65536;
constexpr int64_t mediaLimit = 4LL << 30;
using MediaSource = std::function<int(void*,int)>;
int64_t packMedia(const MediaSource&, int output, int64_t limit, int level, bool share);
const unsigned char* freeDosBlock(unsigned index);
FILE* mediaStream(const char* path);
bool readAsset(const char* name, void* buffer, size_t size);
