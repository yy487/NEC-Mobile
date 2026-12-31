#pragma once
#include <filesystem>
#include <io.h>
#include <memory>

// Windows has no funopen. Keep the same sector reader for ordinary images
// and NECZ, using raw CRT writes only on a newly staged template copy.
struct VolumeFile {
    Media* input=nullptr;
    FILE* staging=nullptr;
    ~VolumeFile() {
        if(input) mediaClose(input);
        if(staging) std::fclose(staging);
    }
};
inline VolumeFile* openVolume(const std::string& path,bool write) {
    auto result=std::make_unique<VolumeFile>();
    if(write) {
        auto p=std::filesystem::u8path(path);
        if(p.extension()!=L".part") return nullptr;
        result->staging=_wfopen(p.c_str(),L"r+b");
    } else result->input=mediaOpen(path.c_str(),_O_RDONLY);
    return (result->input || result->staging) ? result.release() : nullptr;
}
inline int fseeko(VolumeFile* f,int64_t offset,int origin) {
    if(f->input) return mediaSeek(f->input,offset,origin)<0 ? -1 : 0;
    return _fseeki64(f->staging,offset,origin);
}
inline int64_t ftello(VolumeFile* f) {
    return f->input ? mediaSeek(f->input,0,SEEK_CUR) : _ftelli64(f->staging);
}
inline size_t fread(void* buf,size_t size,size_t count,VolumeFile* f) {
    if(!f->input) return std::fread(buf,size,count,f->staging);
    auto n=mediaRead(f->input,buf,size*count);
    return n<=0 || !size ? 0 : size_t(n)/size;
}
inline size_t fwrite(const void* buf,size_t size,size_t count,VolumeFile* f) {
    return f->staging ? std::fwrite(buf,size,count,f->staging) : 0;
}
inline int fclose(VolumeFile* f) { delete f; return 0; }
inline int fflush(VolumeFile* f) { return f->staging?std::fflush(f->staging):0; }
inline int fileno(VolumeFile* f) { return _fileno(f->staging); }
inline int fsync(int fd) { return _commit(fd); }
