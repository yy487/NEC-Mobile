#pragma once
#include <windows.h>
#include <io.h>
#include <share.h>
#include <filesystem>

#ifndef O_ACCMODE
#define O_ACCMODE (_O_WRONLY | _O_RDWR)
#endif

namespace winmedia {
struct MediaStat {
    int64_t st_size;
    uint64_t st_dev,st_ino,st_mtim;
};
inline bool sameTime(uint64_t a,uint64_t b) { return a==b; }

inline int openDisk(const char* path,int flags) try {
    int fd=-1;
    auto wide=std::filesystem::u8path(path);
    // The player runs in the game's private working directory. Import and
    // export open the user's absolute paths read-only, even for a repair.
    if(flags!=_O_RDONLY && (wide.has_root_path() || wide.native().find(L"..")!=std::wstring::npos)) {
        errno=EACCES;
        return -1;
    }
    if(_wsopen_s(&fd,wide.c_str(),flags|_O_BINARY|_O_NOINHERIT,_SH_DENYNO,_S_IREAD|_S_IWRITE)) return -1;
    return fd;
} catch(...) { errno=EINVAL; return -1; }
inline HANDLE handle(int fd) { return reinterpret_cast<HANDLE>(_get_osfhandle(fd)); }
inline bool diskStat(int fd, MediaStat& st) {
    BY_HANDLE_FILE_INFORMATION data{};
    if(GetFileType(handle(fd))!=FILE_TYPE_DISK || !GetFileInformationByHandle(handle(fd),&data)) return false;
    st.st_size=int64_t((uint64_t(data.nFileSizeHigh)<<32)|data.nFileSizeLow);
    st.st_dev=data.dwVolumeSerialNumber;
    st.st_ino=(uint64_t(data.nFileIndexHigh)<<32)|data.nFileIndexLow;
    st.st_mtim=(uint64_t(data.ftLastWriteTime.dwHighDateTime)<<32)|data.ftLastWriteTime.dwLowDateTime;
    return true;
}
inline int64_t pread(int fd,void* data,size_t n,int64_t offset) {
    OVERLAPPED pos{};
    pos.Offset=DWORD(offset);
    pos.OffsetHigh=DWORD(uint64_t(offset)>>32);
    DWORD got=0;
    if(ReadFile(handle(fd),data,DWORD(std::min<size_t>(n,MAXDWORD)),&got,&pos)) return got;
    if(GetLastError()==ERROR_HANDLE_EOF) return 0;
    errno=EIO;
    return -1;
}
inline int64_t pwrite(int fd,const void* data,size_t n,int64_t offset) {
    OVERLAPPED pos{};
    pos.Offset=DWORD(offset);
    pos.OffsetHigh=DWORD(uint64_t(offset)>>32);
    DWORD sent=0;
    if(WriteFile(handle(fd),data,DWORD(std::min<size_t>(n,MAXDWORD)),&sent,&pos)) return sent;
    errno=EIO;
    return -1;
}
inline int ftruncate(int fd,int64_t length) { return _chsize_s(fd,length)==0 ? 0 : -1; }
inline int fsync(int fd) { return _commit(fd); }
}
