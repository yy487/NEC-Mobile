#include "platform/headers.h"
#include "platform/file.h"
#include "platform/status.h"
#include "../core_api.h"
#include "../media.h"
#include <fcntl.h>
#ifndef _WIN32
#include <unistd.h>
#endif
#include <cerrno>
#include <set>
#include <cctype>
#undef fopen

extern NecHost m88host;
static std::set<Media*> writableFiles;
static std::string lowerBasename(const char* path) {
    std::string result(path);
    size_t begin = result.find_last_of("/\\");
    begin = begin == std::string::npos ? 0 : begin + 1;
    for (size_t i = begin; i < result.size(); ++i)
        result[i] = static_cast<char>(std::tolower(static_cast<unsigned char>(result[i])));
    return result;
}
FILE* m88_fopen(const char* path, const char* mode) {
    FILE* result = ::fopen(path, mode);
    if (!result) result = ::fopen(lowerBasename(path).c_str(), mode);
    return result;
}
StatusDisplay statusdisplay;

bool StatusDisplay::Show(int, int, const char* format, ...) {
    char text[1024];
    va_list args;
    va_start(args, format);
    vsnprintf(text, sizeof(text), format, args);
    va_end(args);
    if (m88host.message) m88host.message(text);
    return true;
}

bool FileIO::Open(const char* path, uint flg) {
    Close();
    name = path;
    flags = flg;
    int mode = (flg & readonly) ? O_RDONLY : O_RDWR;
    if (flg & create) mode |= O_CREAT;
    descriptor = mediaOpen(path, mode);
    if (!descriptor && errno == ENOENT) descriptor = mediaOpen(lowerBasename(path).c_str(), mode);
    logical = 0;
    error = !descriptor ? (errno == ENOENT ? file_not_found : unknown) : success;
    if (descriptor && !(flg & readonly)) writableFiles.insert(descriptor);
    return descriptor != nullptr;
}
bool FileIO::CreateNew(const char* path) {
    Close();
    descriptor = mediaOpen(path, O_RDWR | O_CREAT | O_EXCL);
    if (!descriptor) return false;
    name = path;
    flags = create;
    logical = 0;
    writableFiles.insert(descriptor);
    return true;
}
bool FileIO::Reopen(uint flg) { auto path = name; return Open(path.c_str(), flg); }
void FileIO::Close() {
    if (!descriptor) return;
    if (writableFiles.erase(descriptor)) mediaSync(descriptor);
    mediaClose(descriptor);
    descriptor = nullptr;
}
int32 FileIO::Read(void* output, int32 length) {
    return length < 0 || !descriptor ? -1 : mediaRead(descriptor,output,length);
}
int32 FileIO::Write(const void* input, int32 length) {
    return length < 0 || !descriptor ? -1 : mediaWrite(descriptor,input,length);
}
bool FileIO::Seek(int32 position, SeekMethod method) {
    return descriptor && mediaSeek(descriptor, static_cast<int64_t>(position) + (method == begin ? logical : 0),
                 method == begin ? SEEK_SET : method == current ? SEEK_CUR : SEEK_END) >= 0;
}
int32 FileIO::Tellp() { return descriptor ? int32(mediaSeek(descriptor,0,SEEK_CUR)-logical) : -1; }
bool FileIO::SetEndOfFile() { return descriptor && mediaResize(descriptor, mediaSeek(descriptor,0,SEEK_CUR)) == 0; }
bool FileIO::FlushAll() {
    bool result = true;
    for (auto* file : writableFiles) if (mediaSync(file)) result = false;
    return result;
}
