#pragma once
#include "libretro.h"
#include "../media.h"
#include <dirent.h>
#include <algorithm>
#include <cerrno>
#include <fcntl.h>
#include <string>
#include <sys/stat.h>

struct retro_vfs_file_handle { Media* file; std::string path; };
struct retro_vfs_dir_handle { DIR* dir; bool hidden; dirent* entry; };

static bool provideVfs(retro_vfs_interface_info* request) {
    if(!request || request->required_interface_version>3) return false;
    using File=retro_vfs_file_handle;
    using Dir=retro_vfs_dir_handle;
    static retro_vfs_interface api={
        [](File* f){return f->path.c_str();},
        [](const char* path,unsigned mode,unsigned)->File* {
            int flags=O_RDONLY;
            if(mode & RETRO_VFS_FILE_ACCESS_WRITE)
                flags=O_RDWR | ((mode & RETRO_VFS_FILE_ACCESS_UPDATE_EXISTING) ? 0 : O_CREAT|O_TRUNC);
            auto f=mediaOpen(path,flags);
            return f ? new File{f,path} : nullptr;
        },
        [](File* f){int r=mediaClose(f->file);delete f;return r;},
        [](File* f){return mediaSize(f->file);},
        [](File* f){return mediaSeek(f->file,0,SEEK_CUR);},
        [](File* f,int64_t n,int origin){return mediaSeek(f->file,n,origin);},
        [](File* f,void* data,uint64_t n){return mediaRead(f->file,data,n);},
        [](File* f,const void* data,uint64_t n){return mediaWrite(f->file,data,n);},
        [](File* f){return mediaSync(f->file);},
        ::remove, ::rename,
        [](File* f,int64_t n)->int64_t {return mediaResize(f->file,n);},
        [](const char* path,int32_t* size)->int {
            struct stat st{};
            if(stat(path,&st)) return 0;
            if(size) {
                int64_t n=st.st_size;
                if(S_ISREG(st.st_mode)) {
                    auto f=mediaOpen(path,O_RDONLY);
                    if(!f) return 0;
                    n=mediaSize(f); mediaClose(f);
                }
                *size=int32_t(std::min<int64_t>(n,INT32_MAX));
            }
            return RETRO_VFS_STAT_IS_VALID | (S_ISDIR(st.st_mode)?RETRO_VFS_STAT_IS_DIRECTORY:0)
                | (S_ISCHR(st.st_mode)?RETRO_VFS_STAT_IS_CHARACTER_SPECIAL:0);
        },
        [](const char* path){return mkdir(path,0700)==0 ? 0 : errno==EEXIST ? -2 : -1;},
        [](const char* path,bool hidden)->Dir* {
            auto dir=opendir(path);
            return dir ? new Dir{dir,hidden,nullptr} : nullptr;
        },
        [](Dir* d){
            do d->entry=readdir(d->dir); while(d->entry && !d->hidden && d->entry->d_name[0]=='.');
            return d->entry!=nullptr;
        },
        [](Dir* d)->const char*{return d->entry ? d->entry->d_name : nullptr;},
        [](Dir* d){
            struct stat st{};
            return d->entry && !fstatat(dirfd(d->dir),d->entry->d_name,&st,0) && S_ISDIR(st.st_mode);
        },
        [](Dir* d){int r=closedir(d->dir);delete d;return r;}
    };
    request->iface=&api;
    return true;
}
