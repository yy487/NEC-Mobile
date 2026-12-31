#include "media.h"
#include "../third_party/zstd/zstd.h"
#include <algorithm>
#include <array>
#include <cerrno>
#include <cstring>
#include <fcntl.h>
#include <list>
#include <map>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <sys/stat.h>
#include <vector>
#ifdef _WIN32
#include "media_win32.h"
#else
#include <unistd.h>
#endif

namespace {
#ifndef _WIN32
using MediaStat = struct stat;
int openDisk(const char* path,int flags) { return open(path,flags|O_CLOEXEC,0600); }
bool diskStat(int fd,MediaStat& st) { return !fstat(fd,&st) && S_ISREG(st.st_mode); }
bool sameTime(timespec a,timespec b) { return a.tv_sec==b.tv_sec && a.tv_nsec==b.tv_nsec; }
#else
using namespace winmedia;
#endif
// NECZ v1, little endian. Immutable frames, then one uint32 length per
// block, then committed 4 KiB replacement pages. Offsets are always 64 bit.
constexpr uint64_t magic = 0x013838395a43454eULL;
constexpr uint32_t shared = UINT32_MAX, pageSize = 4096, commit = 0x444e454e;
struct Header { uint64_t tag, length, table; };
struct Change { uint64_t length; uint32_t page, bytes; };
static_assert(sizeof(Header)==24 && sizeof(Change)==16);
using Block = std::array<unsigned char,mediaBlock>;
struct Frame { int64_t at; uint32_t bytes; };
struct Patch { Frame frame; uint32_t visible; };
void check(bool ok) { if (!ok) throw std::runtime_error("Disk image I/O or format error"); }
void transfer(int fd, int64_t at, void* data, size_t bytes, bool write=false) {
    auto p=static_cast<unsigned char*>(data);
    while(bytes) {
        auto n=write ? pwrite(fd,p,bytes,at) : pread(fd,p,bytes,at);
        if(n<0 && errno==EINTR) continue;
        check(n>0);
        at+=n; p+=n; bytes-=n;
    }
}
bool blank(const unsigned char* src,size_t n) {
    return !*src && !memcmp(src,src+1,n-1);
}
uint32_t encode(ZSTD_CCtx* ctx, const unsigned char* src, size_t n, unsigned char* dst, int level) {
    if(blank(src,n)) return 0;
    auto size=ZSTD_compressCCtx(ctx,dst,n,src,n,level);
    if(size<n) return uint32_t(size);
    memcpy(dst,src,n);
    return uint32_t(n);
}
void decode(int fd, Frame frame, unsigned char* out, size_t n) {
    if(!frame.bytes) { memset(out,0,n); return; }
    if(frame.bytes==n) { transfer(fd,frame.at,out,n); return; }
    std::vector<unsigned char> packed(frame.bytes);
    transfer(fd,frame.at,packed.data(),packed.size());
    check(ZSTD_decompress(out,n,packed.data(),packed.size())==n);
}

struct Image {
    struct Slot { unsigned index; Block data; };
    std::array<std::unique_ptr<Slot>,32> cache;
    std::vector<Frame> base;
    std::map<uint32_t,Patch> pages;
    uint64_t original, visible, length;
    int64_t end;
    decltype(MediaStat::st_dev) dev;
    decltype(MediaStat::st_ino) ino;
    decltype(MediaStat::st_mtim) modified;
    std::mutex lock;

    void apply(Change c, int64_t at) {
        if(c.page==UINT32_MAX) {
            check(!c.bytes);
            if(c.length<length) {
                visible=std::min(visible,c.length);
                pages.erase(pages.lower_bound((c.length+pageSize-1)/pageSize),pages.end());
                auto it=pages.find(c.length/pageSize);
                if(it!=pages.end()) it->second.visible=std::min(it->second.visible,uint32_t(c.length%pageSize));
                for(auto& slot:cache) slot.reset();
            }
        } else {
            check(c.length>=length && uint64_t(c.page)*pageSize<c.length);
            pages[c.page]={{at,c.bytes},pageSize};
        }
        length=c.length;
    }

    Image(int fd,const MediaStat& st):dev(st.st_dev),ino(st.st_ino),modified(st.st_mtim) {
        Header h;
        transfer(fd,0,&h,sizeof h);
        check(h.tag==magic && h.length>0 && h.length<=mediaLimit && h.table>=sizeof h && h.table<=uint64_t(st.st_size));
        original=visible=length=h.length;
        std::vector<uint32_t> table((original+mediaBlock-1)/mediaBlock);
        end=h.table+table.size()*sizeof(uint32_t);
        check(end<=st.st_size);
        transfer(fd,h.table,table.data(),table.size()*sizeof(uint32_t));
        int64_t at=sizeof h;
        for(uint32_t n:table) {
            check(n<=mediaBlock || (n==shared && base.size()<489));
            base.push_back({at,n});
            if(n!=shared) at+=n;
        }
        check(uint64_t(at)==h.table);
        // A killed process can leave an incomplete final append. Keep the
        // previous version until a writer replaces that tail.
        while(st.st_size-end>=int64_t(sizeof(Change))) {
            Change c;
            transfer(fd,end,&c,sizeof c);
            check(c.length<=mediaLimit && c.bytes<=pageSize);
            int64_t payload=end+sizeof c, next=payload+c.bytes+sizeof(commit);
            if(next>st.st_size) break;
            uint32_t tag;
            transfer(fd,payload+c.bytes,&tag,sizeof tag);
            check(tag==commit);
            apply(c,payload);
            end=next;
        }
    }

    Block& block(int fd,unsigned i) {
        auto& s=cache[i%cache.size()];
        if(s && s->index==i) return s->data;
        auto next=std::make_unique<Slot>();
        next->index=i;
        auto p=next->data.data();
        uint64_t start=uint64_t(i)*mediaBlock;
        if(start<visible) {
            Frame frame=base.at(i);
            if(frame.bytes==shared) {
                const auto* ref=freeDosBlock(i);
                check(ref!=nullptr);
                memcpy(p,ref,mediaBlock);
            } else decode(fd,frame,p,mediaBlock);
            if(visible-start<mediaBlock) memset(p+(visible-start),0,mediaBlock-(visible-start));
        }
        auto first=i*(mediaBlock/pageSize);
        for(auto it=pages.lower_bound(first);it!=pages.end() && it->first<first+mediaBlock/pageSize;++it) {
            auto dest=p+(it->first-first)*pageSize;
            decode(fd,it->second.frame,dest,pageSize);
            memset(dest+it->second.visible,0,pageSize-it->second.visible);
        }
        s=std::move(next);
        return s->data;
    }

    void append(int fd,Change c,const unsigned char* page) {
        std::array<unsigned char,sizeof(Change)+pageSize+sizeof(commit)> record;
        if(page) {
            std::unique_ptr<ZSTD_CCtx,decltype(&ZSTD_freeCCtx)> ctx(ZSTD_createCCtx(),ZSTD_freeCCtx);
            check(ctx!=nullptr);
            c.bytes=encode(ctx.get(),page,pageSize,record.data()+sizeof c,1);
        }
        memcpy(record.data(),&c,sizeof c);
        memcpy(record.data()+sizeof c+c.bytes,&commit,sizeof commit);
        auto size=sizeof c+c.bytes+sizeof commit;
        try { transfer(fd,end,record.data(),size,true); }
        catch(...) { check(!ftruncate(fd,end)); throw; }
        apply(c,end+sizeof c);
        end+=size;
    }
};

// NP2 reopens a floppy on each track change. Keep the four most recent
// indices warm (at most 8 MiB of decompressed blocks), sharing open cursors.
std::shared_ptr<Image> imageFor(int fd,const MediaStat& st) {
#ifdef _WIN32
    // Some remote volumes do not provide a stable file ID.
    if(!st.st_ino) return std::make_shared<Image>(fd,st);
#endif
    static std::mutex guard;
    static std::list<std::shared_ptr<Image>> recent;
    std::lock_guard<std::mutex> hold(guard);
    for(auto it=recent.begin();it!=recent.end();++it) {
        auto& img=**it;
        if(img.dev!=st.st_dev || img.ino!=st.st_ino) continue;
        std::lock_guard<std::mutex> locked(img.lock);
        if(it->use_count()>1 || (img.end==st.st_size && sameTime(img.modified,st.st_mtim))) {
            recent.splice(recent.begin(),recent,it);
            return recent.front();
        }
        // A newly replaced file may reuse an inode. Do not destroy its
        // previous mutex until the guard has left scope.
        break;
    }
    auto image=std::make_shared<Image>(fd,st);
    recent.push_front(image);
    for(auto it=recent.end();recent.size()>4 && it!=recent.begin();) {
        --it;
        if(it->use_count()==1) it=recent.erase(it);
    }
    return image;
}
}

int64_t packMedia(const MediaSource& source,int fd,int64_t limit,int level,bool share) {
    std::unique_ptr<ZSTD_CCtx,decltype(&ZSTD_freeCCtx)> ctx(ZSTD_createCCtx(),ZSTD_freeCCtx);
    check(ctx && limit>0 && limit<=mediaLimit);
    Header header{magic,0,sizeof(Header)};
    std::vector<uint32_t> table;
    auto raw=std::make_unique<Block>(), encoded=std::make_unique<Block>();
    for(;;) {
        size_t n=0;
        while(n<mediaBlock) {
            int got=source(raw->data()+n,mediaBlock-n);
            check(got>=0 && size_t(got)<=mediaBlock-n);
            if(!got) break;
            n+=got;
        }
        if(!n) break;
        check(header.length+n<=uint64_t(limit));
        if(!level) {
            if(!blank(raw->data(),n)) transfer(fd,header.length,raw->data(),n,true);
        } else {
            std::fill(raw->begin()+n,raw->end(),0);
            const auto* ref=share && !blank(raw->data(),mediaBlock) ? freeDosBlock(table.size()) : nullptr;
            if(ref && !memcmp(raw->data(),ref,mediaBlock)) table.push_back(shared);
            else {
                auto bytes=encode(ctx.get(),raw->data(),mediaBlock,encoded->data(),level);
                transfer(fd,header.table,encoded->data(),bytes,true);
                header.table+=bytes;
                table.push_back(bytes);
            }
        }
        header.length+=n;
        if(n<mediaBlock) break;
    }
    check(header.length>0);
    if(level) {
        transfer(fd,header.table,table.data(),table.size()*sizeof(uint32_t),true);
        transfer(fd,0,&header,sizeof header,true);
    } else check(!ftruncate(fd,header.length));
    check(!fsync(fd));
    return header.length;
}

struct Media {
    int fd;
    bool writable;
    int64_t pos;
    std::shared_ptr<Image> image;
};
bool mediaIsPacked(const Media* file) { return file && bool(file->image); }
Media* mediaOpen(const char* path,int flags) {
    int fd=openDisk(path,flags);
    if(fd<0) return nullptr;
    try {
        MediaStat st{};
        check(diskStat(fd,st));
        auto f=std::make_unique<Media>(Media{fd,(flags&O_ACCMODE)!=O_RDONLY,0,{}});
        if(st.st_size>=8 && (flags&O_ACCMODE)!=O_WRONLY) {
            uint64_t sig;
            transfer(fd,0,&sig,sizeof sig);
            if(sig==magic) {
                f->image=imageFor(fd,st);
                std::lock_guard<std::mutex> hold(f->image->lock);
                if(f->writable && st.st_size>f->image->end) check(!ftruncate(fd,f->image->end));
            }
        }
        return f.release();
    } catch(...) { close(fd); errno=EIO; return nullptr; }
}
int mediaClose(Media* f) {
    if(f->image && f->writable) {
        MediaStat st{};
        std::lock_guard<std::mutex> hold(f->image->lock);
        if(diskStat(f->fd,st)) f->image->modified=st.st_mtim;
    }
    int result=close(f->fd);
    delete f;
    return result;
}
int mediaSync(Media* f) { return f->writable ? fsync(f->fd) : 0; }
int64_t mediaSize(Media* f) {
    if(f->image) {
        std::lock_guard<std::mutex> hold(f->image->lock);
        return f->image->length;
    }
    MediaStat st{};
    return diskStat(f->fd,st) ? st.st_size : -1;
}
int64_t mediaSeek(Media* f,int64_t offset,int origin) {
    auto from=origin==SEEK_SET ? 0 : origin==SEEK_CUR ? f->pos : origin==SEEK_END ? mediaSize(f) : -1;
    if(from<0 || offset < -from || offset>INT64_MAX-from) return -1;
    return f->pos=from+offset;
}
int64_t mediaRead(Media* f,void* data,size_t bytes) try {
    if(!f->image) {
        int64_t n;
        do n=pread(f->fd,data,bytes,f->pos); while(n<0 && errno==EINTR);
        if(n>0) f->pos+=n;
        return n;
    }
    auto& img=*f->image;
    std::lock_guard<std::mutex> hold(img.lock);
    if(uint64_t(f->pos)>=img.length) return 0;
    bytes=std::min(bytes,size_t(img.length-f->pos));
    for(size_t done=0;done<bytes;) {
        auto at=f->pos%mediaBlock, n=std::min(bytes-done,mediaBlock-at);
        memcpy(static_cast<unsigned char*>(data)+done,img.block(f->fd,f->pos/mediaBlock).data()+at,n);
        done+=n; f->pos+=n;
    }
    return bytes;
} catch(...) { errno=EIO; return -1; }
int64_t mediaWrite(Media* f,const void* data,size_t bytes) try {
    if(!f->writable) return -1;
    if(!f->image) {
        transfer(f->fd,f->pos,const_cast<void*>(data),bytes,true);
        f->pos+=bytes;
        return bytes;
    }
    if(f->pos>mediaLimit || bytes>size_t(mediaLimit-f->pos)) return -1;
    auto& img=*f->image;
    std::lock_guard<std::mutex> hold(img.lock);
    for(size_t done=0;done<bytes;) {
        auto n=std::min(bytes-done,size_t(pageSize-f->pos%pageSize));
        auto dest=img.block(f->fd,f->pos/mediaBlock).data()+f->pos%mediaBlock-f->pos%pageSize;
        unsigned char page[pageSize];
        memcpy(page,dest,pageSize);
        memcpy(page+f->pos%pageSize,static_cast<const unsigned char*>(data)+done,n);
        uint64_t end=f->pos+n;
        if(end>img.length || memcmp(page,dest,pageSize)) {
            img.append(f->fd,{std::max(img.length,end),uint32_t(f->pos/pageSize),0},page);
            memcpy(dest,page,pageSize);
        }
        f->pos=end; done+=n;
    }
    return bytes;
} catch(...) { errno=EIO; return -1; }
int mediaResize(Media* f,int64_t size) try {
    if(!f->writable || size<0 || size>mediaLimit) return -1;
    if(!f->image) return ftruncate(f->fd,size);
    std::lock_guard<std::mutex> hold(f->image->lock);
    if(f->image->length!=uint64_t(size)) f->image->append(f->fd,{uint64_t(size),UINT32_MAX,0},nullptr);
    return 0;
} catch(...) { errno=EIO; return -1; }
