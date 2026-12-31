#pragma once
#include <windows.h>
#include <direct.h>
#include <io.h>
#include <filesystem>

// The host and the two core DLLs all live in the application directory.
// Never resolve a core from the current (per-game) working directory.
extern "C" IMAGE_DOS_HEADER __ImageBase;
static void* openNp2() {
    wchar_t path[32768];
    DWORD n=GetModuleFileNameW(reinterpret_cast<HMODULE>(&__ImageBase),path,32768);
    if(!n || n>=32768) return nullptr;
    auto file=std::filesystem::path(path).parent_path()/L"np2kai.dll";
    return LoadLibraryExW(file.c_str(),nullptr,LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR|LOAD_LIBRARY_SEARCH_SYSTEM32);
}
static FARPROC dlsym(void* lib,const char* symbol) {
    return GetProcAddress(static_cast<HMODULE>(lib),symbol);
}
static void dlclose(void* lib) { FreeLibrary(static_cast<HMODULE>(lib)); }

namespace vfswin {
namespace fs=std::filesystem;
inline bool managed(const char* path) {
    if(!path || !*path) return false;
    auto file=fs::u8path(path);
    return !file.has_root_path() && file.native().find(L"..")==std::wstring::npos;
}
inline int removeFile(const char* path) {
    return managed(path) ? _wremove(fs::u8path(path).c_str()) : -1;
}
inline int renameFile(const char* from,const char* to) {
    return managed(from) && managed(to) ? _wrename(fs::u8path(from).c_str(),fs::u8path(to).c_str()) : -1;
}
}
struct retro_vfs_dir_handle {
    std::filesystem::directory_iterator iter;
    bool hidden;
    std::string name;
    bool directory;
};
inline retro_vfs_dir_handle* openDir(const char* path,bool hidden) {
    std::error_code ec;
    std::filesystem::directory_iterator files(std::filesystem::u8path(path),ec);
    return ec ? nullptr : new retro_vfs_dir_handle{files,hidden,{},false};
}
inline bool nextDir(retro_vfs_dir_handle* d) {
    std::error_code ec;
    while(d->iter!=std::filesystem::directory_iterator{}) {
        auto entry=*d->iter;
        d->iter.increment(ec);
        if(ec) return false;
        d->name=entry.path().filename().u8string();
        if(!d->hidden && d->name.front()=='.') continue;
        d->directory=entry.is_directory(ec);
        return !ec;
    }
    return false;
}
