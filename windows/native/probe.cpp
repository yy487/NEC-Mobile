#include "media.h"
#include "pc98/cd_image.h"
#include <windows.h>
#include <array>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <memory>
#include <vector>
#include <fcntl.h>
#include <io.h>
#include <share.h>
#include <sys/stat.h>

extern "C" IMAGE_DOS_HEADER __ImageBase;
extern "C" __declspec(dllexport) int nec_cd_info_v1(const wchar_t* path) noexcept try {
    return path ? CdImage().open(std::filesystem::path(path).u8string()) : -1;
} catch (...) { return -1; }
namespace {
thread_local bool templateError=false;
std::vector<unsigned char> loadTemplate() {
    wchar_t dll[32768];
    auto n=GetModuleFileNameW(reinterpret_cast<HMODULE>(&__ImageBase),dll,32768);
    if(!n || n>=32768) return {};
    auto file=std::filesystem::path(dll).parent_path()/L"freedos-v2.hdi";
    std::ifstream input(file,std::ios::binary|std::ios::ate);
    constexpr size_t size=32034816;
    if(!input || input.tellg()!=std::streamoff(size)) return {};
    std::vector<unsigned char> result(((size+mediaBlock-1)/mediaBlock)*mediaBlock);
    if(!input.seekg(0).read(reinterpret_cast<char*>(result.data()),size)) return {};
    return result;
}
}
const unsigned char* freeDosBlock(unsigned index) {
    static const auto bytes=loadTemplate();
    if(index>=bytes.size()/mediaBlock) {
        templateError=true;
        return nullptr;
    }
    return bytes.data()+index*mediaBlock;
}

// ABI v1. Caller provides UTF-16 path and storage for the logical size, NECZ
// flag and disk count. Never pass a C++ object or an exception across the DLL.
extern "C" __declspec(dllexport) int nec_probe_v1(const wchar_t* path,
    int64_t* size,int* packed,int* count) noexcept try {
    if(!path || !size || !packed || !count) return 1;
    templateError=false;
    std::filesystem::path p(path);
    auto ext=p.extension().wstring();
    bool d88=!_wcsicmp(ext.c_str(),L".d88") || !_wcsicmp(ext.c_str(),L".88d") ||
             !_wcsicmp(ext.c_str(),L".d98") || !_wcsicmp(ext.c_str(),L".98d");
    std::unique_ptr<Media,decltype(&mediaClose)> disk(mediaOpen(p.u8string().c_str(),_O_RDONLY),mediaClose);
    if(!disk) return 1;
    *size=mediaSize(disk.get());
    *packed=mediaIsPacked(disk.get());
    *count=0;
    if(*size<32) return 2;
    // Follow the Android D88 envelope rules. Other formats are indexed
    // by extension only, without making any claims about bootability.
    for(int64_t at=0;at<*size;) {
        unsigned char header[32];
        if(mediaSeek(disk.get(),at,SEEK_SET)!=at ||
           mediaRead(disk.get(),header,sizeof header)!=sizeof header) return templateError?3:2;
        ++*count;
        if(!d88 || (!at && !memcmp(header,"M88 RawDiskImage",16))) return 0;
        uint32_t length;
        memcpy(&length,header+28,4);
        if(*count>64 || length<0x170 || length>4*1024*1024 || length>*size-at ||
           (header[27]!=0 && header[27]!=0x10 && header[27]!=0x20)) return 2;
        at+=length;
    }
    return 0;
} catch(...) { return 1; }

// Write only to a new, caller-chosen staging file. The source may be a raw
// image or NECZ with committed replacement pages. A zero span means to EOF.
extern "C" __declspec(dllexport) int nec_convert_v1(const wchar_t* input,const wchar_t* output,
    int level,int64_t offset,int64_t span) noexcept try {
    if(!input || !output || offset<0 || span<0 || (level!=0 && level!=9 && level!=19)) return 1;
    auto utf8=std::filesystem::path(input).u8string();
    std::unique_ptr<Media,decltype(&mediaClose)> disk(mediaOpen(utf8.c_str(),_O_RDONLY),mediaClose);
    if(!disk) return 1;
    auto length=mediaSize(disk.get());
    if(offset>=length || span>length-offset || mediaSeek(disk.get(),offset,SEEK_SET)!=offset) return 1;
    int64_t remaining=span?span:length-offset;
    if(remaining>mediaLimit) return 1;
    int fd=-1;
    if(_wsopen_s(&fd,output,_O_CREAT|_O_EXCL|_O_BINARY|_O_RDWR|_O_NOINHERIT,
                 _SH_DENYRW,_S_IREAD|_S_IWRITE)) return 2;
    bool ok=false;
    try {
        packMedia([&](void* data,int bytes) {
            if(!remaining) return 0;
            int got=int(mediaRead(disk.get(),data,size_t(std::min<int64_t>(bytes,remaining))));
            if(got<=0) return -1;
            remaining-=got;
            return got;
        },fd,remaining,level,false);
        ok=remaining==0;
    } catch(...) {}
    if(_close(fd) || !ok) { _wunlink(output); return 3; }
    return 0;
} catch(...) { return 1; }
