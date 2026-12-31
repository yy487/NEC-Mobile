#include "media.h"
#include "pc98/cd_image.h"
#include <android/asset_manager_jni.h>
#include <array>
#include <algorithm>
#include <cstring>
#include <fcntl.h>
#include <jni.h>
#include <memory>
#include <stdexcept>
#include <unistd.h>
#include <vector>

namespace {
AAssetManager* assets;
using Asset=std::unique_ptr<AAsset,decltype(&AAsset_close)>;
Asset asset(const char* name) {
    return Asset(AAssetManager_open(assets,name,AASSET_MODE_STREAMING),AAsset_close);
}
bool fill(AAsset* file,unsigned char* p,size_t bytes) {
    while(bytes) {
        int n=AAsset_read(file,p,bytes);
        if(n<=0) return false;
        bytes-=n; p+=n;
    }
    return true;
}
void fail(JNIEnv* env,const char* message) {
    if(!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"),message);
}
struct Path {
    JNIEnv* env;
    jstring value;
    const char* text;
    Path(JNIEnv* e,jstring s):env(e),value(s),text(e->GetStringUTFChars(s,nullptr)){}
    ~Path(){ if(text) env->ReleaseStringUTFChars(value,text); }
};
}

bool readAsset(const char* name,void* buffer,size_t size) {
    auto file=asset(name);
    return file && AAsset_getLength64(file.get())==int64_t(size) &&
        fill(file.get(),static_cast<unsigned char*>(buffer),size);
}

// Only nonempty FreeDOS blocks stay resident. Keep the v2 asset immutable:
// old disks can refer to its blocks even after the default template changes.
const unsigned char* freeDosBlock(unsigned index) {
    using Block=std::array<unsigned char,mediaBlock>;
    static const auto blocks=[] {
        std::vector<std::unique_ptr<Block>> result;
        auto file=asset("dos/boot/freedos-v2.hdi");
        if(!file || AAsset_getLength64(file.get())!=32034816) throw std::runtime_error("FreeDOS v2 missing");
        for(size_t left=32034816;left;) {
            auto b=std::make_unique<Block>();
            auto n=std::min(left,mediaBlock);
            if(!fill(file.get(),b->data(),n)) throw std::runtime_error("FreeDOS v2 incomplete");
            if(!b->front() && !memcmp(b->data(),b->data()+1,mediaBlock-1)) b.reset();
            result.push_back(std::move(b));
            left-=n;
        }
        return result;
    }();
    return index<blocks.size() && blocks[index] ? blocks[index]->data() : nullptr;
}

FILE* mediaStream(const char* path) {
    auto f=mediaOpen(path,O_RDONLY);
    if(!f) return nullptr;
    auto file=funopen(f,[](void* p,char* b,int n){return int(mediaRead(static_cast<Media*>(p),b,n));},nullptr,
        [](void* p,fpos_t at,int whence){return fpos_t(mediaSeek(static_cast<Media*>(p),at,whence));},
        [](void* p){return mediaClose(static_cast<Media*>(p));});
    if(!file) mediaClose(f);
    return file;
}

extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_bindAssets(JNIEnv* env,jclass,jobject manager) {
    assets=AAssetManager_fromJava(env,env->NewGlobalRef(manager));
}

extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_cdInfo(JNIEnv* env,jclass,jstring file) {
    try {
        Path path(env,file);
        return path.text ? CdImage().open(path.text) : -1;
    } catch (...) { return -1; }
}
extern "C" JNIEXPORT jlong JNICALL Java_org_necmobile_Native_pack(JNIEnv* env,jclass,jobject input,jstring path,jlong limit,jint level,jboolean share) {
    Path out(env,path);
    auto buf=env->NewByteArray(mediaBlock);
    if(!buf || !out.text) return -1;
    auto read=env->GetMethodID(env->GetObjectClass(input),"read","([BII)I");
    if(!read) return -1;
    int fd=open(out.text,O_CREAT|O_EXCL|O_WRONLY|O_CLOEXEC,0600);
    if(fd<0) { fail(env,"Cannot create disk"); return -1; }
    try {
        auto size=packMedia([&](void* p,int n){
            jint got=env->CallIntMethod(input,read,buf,0,n);
            if(env->ExceptionCheck() || got>n || got==0) return -1;
            if(got<0) return 0;
            env->GetByteArrayRegion(buf,0,got,static_cast<jbyte*>(p));
            return env->ExceptionCheck() ? -1 : int(got);
        },fd,limit,level,share);
        if(close(fd)==0) return size;
    } catch(...) { close(fd); }
    unlink(out.text);
    fail(env,"磁盘为空、超出上限或存储空间不足");
    return -1;
}
extern "C" JNIEXPORT jlong JNICALL Java_org_necmobile_Native_mediaOpen(JNIEnv* env,jclass,jstring name) {
    Path path(env,name);
    auto f=path.text ? mediaOpen(path.text,O_RDONLY) : nullptr;
    if(!f) fail(env,"无法打开磁盘或压缩索引损坏");
    return reinterpret_cast<jlong>(f);
}
extern "C" JNIEXPORT jlong JNICALL Java_org_necmobile_Native_mediaSize(JNIEnv* env,jclass,jstring name) {
    Path path(env,name);
    auto f=path.text ? mediaOpen(path.text,O_RDONLY) : nullptr;
    if(!f) { fail(env,"无法读取磁盘容量"); return -1; }
    auto size=mediaSize(f);
    mediaClose(f);
    return size;
}
extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_mediaRead(JNIEnv* env,jclass,jlong handle,jbyteArray data,jint offset,jint count) {
    auto p=env->GetByteArrayElements(data,nullptr);
    if(!p) return -1;
    auto n=mediaRead(reinterpret_cast<Media*>(handle),p+offset,count);
    env->ReleaseByteArrayElements(data,p,n>0 ? 0 : JNI_ABORT);
    if(n<0) fail(env,"读取磁盘数据失败");
    return n>0 ? jint(n) : -1;
}
extern "C" JNIEXPORT jlong JNICALL Java_org_necmobile_Native_mediaSeek(JNIEnv* env,jclass,jlong handle,jlong offset,jint whence) {
    auto pos=mediaSeek(reinterpret_cast<Media*>(handle),offset,whence);
    if(pos<0) fail(env,"磁盘位置无效");
    return pos;
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_mediaClose(JNIEnv*,jclass,jlong handle) {
    mediaClose(reinterpret_cast<Media*>(handle));
}
