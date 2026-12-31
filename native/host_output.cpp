#include "host_output.h"
#include "crt_filter.h"
#include <android/native_window_jni.h>
#include <aaudio/AAudio.h>
#include <array>
#include <algorithm>
#include <chrono>
#include <cstring>
#include <mutex>
#include <vector>

namespace output {
namespace {
using Clock=std::chrono::steady_clock;
void (*message)(const char*);
const std::atomic<bool> *paused, *stopping;
MidiSynth* midi;
bool fullSpeed, audible;
double speed;
std::mutex windowMutex, infoMutex;
ANativeWindow* window;
std::vector<uint32_t> lastFrame;
unsigned frameW,frameH;
unsigned width, height;
int filter;
std::atomic<unsigned> size{0};
Clock::time_point lastVideo, retry;
std::atomic<int> deviceId{0};
std::atomic<bool> disconnected{false};
std::string info;
AAudioStream* stream;
unsigned requested, bufferMs, volume, sourceRate, audioRate;
std::array<int16_t,2> previous;
bool havePrevious;
double position;
std::vector<int16_t> mixed, resampled;
constexpr size_t capacity=32768;
std::array<int16_t,capacity*2> buffer{};
std::atomic<uint64_t> readAt{0}, writeAt{0};

aaudio_data_callback_result_t consume(AAudioStream*,void*,void* output,int32_t frames) {
    auto* dst=static_cast<int16_t*>(output);
    auto start=readAt.load(std::memory_order_relaxed), end=writeAt.load(std::memory_order_acquire);
    bool silent=paused->load() || stopping->load();
    size_t count=silent ? 0 : std::min<uint64_t>(frames,end-start);
    for(size_t i=0;i<count;i++) {
        size_t at=(start+i)%capacity;
        dst[2*i]=buffer[2*at]; dst[2*i+1]=buffer[2*at+1];
    }
    std::fill(dst+count*2,dst+frames*2,0);
    readAt.store(silent ? end : start+count,std::memory_order_release);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}
bool open(unsigned rate) {
    if(Clock::now()<retry)return false;
    closeAudio();
    retry=Clock::now()+std::chrono::seconds(1);
    AAudioStreamBuilder* b=nullptr;
    if(AAudio_createStreamBuilder(&b)!=AAUDIO_OK)return false;
    AAudioStreamBuilder_setDirection(b,AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSampleRate(b,requested);
    AAudioStreamBuilder_setChannelCount(b,2);
    AAudioStreamBuilder_setFormat(b,AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setSharingMode(b,AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(b,AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setBufferCapacityInFrames(b,int((requested ? requested : 48000)*bufferMs/1000));
    AAudioStreamBuilder_setDataCallback(b,consume,nullptr);
    AAudioStreamBuilder_setErrorCallback(b,[](AAudioStream*,void*,aaudio_result_t){disconnected.store(true);},nullptr);
    auto result=AAudioStreamBuilder_openStream(b,&stream);
    AAudioStreamBuilder_delete(b);
    if(result!=AAUDIO_OK){stream=nullptr; message("Audio unavailable; emulation continues muted");return false;}
    audioRate=AAudioStream_getSampleRate(stream);
    if(!audioRate){AAudioStream_close(stream);stream=nullptr;return false;}
    deviceId.store(AAudioStream_getDeviceId(stream));
    int burst=std::max(1,AAudioStream_getFramesPerBurst(stream));
    int target=std::max(2*burst,int(audioRate*bufferMs/1000));
    AAudioStream_setBufferSizeInFrames(stream,((target+burst-1)/burst)*burst);
    {
        std::lock_guard<std::mutex> lock(infoMutex);
        info="Requested: "+(requested?std::to_string(requested):"system")+" Hz / "+std::to_string(bufferMs)+" ms\nActual: "+
            std::to_string(audioRate)+" Hz / "+std::to_string(AAudioStream_getBufferSizeInFrames(stream))+" frames\nBurst: "+
            std::to_string(burst)+" frames / device "+std::to_string(deviceId.load());
    }
    if(AAudioStream_requestStart(stream)!=AAUDIO_OK){
        AAudioStream_close(stream); stream=nullptr; return false;
    }
    sourceRate=rate;
    message("Audio output ready");
    return true;
}
}
void configure(const MachineConfig& settings,double scale,bool unlimited,MidiSynth& synth,
               const std::atomic<bool>& pauseFlag,const std::atomic<bool>& stopFlag,void (*report)(const char*)) {
    paused=&pauseFlag; stopping=&stopFlag; midi=&synth; message=report;
    speed=scale; fullSpeed=unlimited; audible=false;
    size.store(0); lastVideo={}; deviceId.store(0);
    {std::lock_guard<std::mutex> lock(windowMutex);lastFrame.clear();filter=crt::Off;}
    volume=machineInt(settings,"output_volume",100,0,100);
    requested=machineInt(settings,"audio_rate",0,0,96000);
    bufferMs=machineInt(settings,"audio_buffer_ms",40,10,200);
    std::lock_guard<std::mutex> lock(infoMutex);
    info="Audio output has not started";
}
void closeAudio(){
    if(stream){AAudioStream_requestStop(stream);AAudioStream_close(stream);}
    stream=nullptr; audioRate=sourceRate=0; position=0; havePrevious=false;
    readAt.store(0);writeAt.store(0);disconnected.store(false);retry={};
}
void setSpeed(double scale,bool unlimited){
    closeAudio();
    speed=scale;fullSpeed=unlimited;lastVideo={};
}
jintArray pixels(JNIEnv* env){
    std::vector<uint32_t> data;
    jint dims[2];
    {
        std::lock_guard<std::mutex> lock(windowMutex);
        if(lastFrame.empty())return nullptr;
        data=lastFrame; dims[0]=frameW; dims[1]=frameH;
    }
    for(auto& p:data)p=(p&0xff00ff00u)|((p&255u)<<16)|((p>>16)&255u);
    auto result=env->NewIntArray(jsize(data.size()+2));
    if(result){
        env->SetIntArrayRegion(result,0,2,dims);
        env->SetIntArrayRegion(result,2,jsize(data.size()),reinterpret_cast<jint*>(data.data()));
    }
    return result;
}
void audio(const int16_t* samples,size_t frames,unsigned rate){
    if(!rate || !frames)return;
    if(midi->enabled()){
        mixed.resize(frames*2);midi->mix(samples,mixed.data(),frames,rate);
        if(!audible && !std::equal(samples,samples+frames*2,mixed.data())){
            audible=true;message("MIDI synthesized PCM active");
        }
        samples=mixed.data();
    }
    if(disconnected.exchange(false)){closeAudio();message("Audio route disconnected; rebuilding");}
    if(paused->load() || stopping->load() || fullSpeed)return;
    if((!stream || sourceRate!=rate) && !open(rate))return;
    resampled.clear();
    const double step=rate*speed/audioRate;
    for(size_t i=0;i<frames;i++){
        if(!havePrevious){previous={samples[i*2],samples[i*2+1]};havePrevious=true;continue;}
        while(position<1.0){
            for(size_t ch=0;ch<2;ch++)resampled.push_back(int16_t(previous[ch]+(samples[i*2+ch]-previous[ch])*position));
            position+=step;
        }
        position-=1.0;
        previous={samples[i*2],samples[i*2+1]};
    }
    auto start=readAt.load(std::memory_order_acquire),end=writeAt.load(std::memory_order_relaxed);
    size_t count=std::min<uint64_t>(resampled.size()/2,capacity-(end-start));
    for(size_t i=0;i<count;i++){
        size_t at=(end+i)%capacity;
        buffer[2*at]=resampled[2*i]*int(volume)/100;
        buffer[2*at+1]=resampled[2*i+1]*int(volume)/100;
    }
    writeAt.store(end+count,std::memory_order_release);
}
std::string audioInfo(){std::lock_guard<std::mutex> lock(infoMutex);return info;}
int device(){return deviceId.load();}
void surface(JNIEnv* env,jobject surface){
    std::lock_guard<std::mutex> lock(windowMutex);
    if(window) ANativeWindow_release(window);
    window=surface ? ANativeWindow_fromSurface(env,surface) : nullptr;
    width=height=0;
}
unsigned geometry(){return size.load();}
bool received(){return geometry()!=0;}
bool wantVideo(unsigned w,unsigned h){
    if(!w || !h || w>2048 || h>2048)return false;
    if(!size.exchange((w<<16)|h))message("Running");
    if(fullSpeed){
        auto now=Clock::now();
        if(now-lastVideo<std::chrono::microseconds(16667))return false;
        lastVideo=now;
    }
    return true;
}
static void present(const uint32_t* pixels,unsigned w,unsigned h) {
    if(!window)return;
    unsigned scale=filter==crt::Off ? 1 : 2;
    if(width!=w*scale || height!=h*scale){
        if(ANativeWindow_setBuffersGeometry(window,w*scale,h*scale,WINDOW_FORMAT_RGBA_8888)){
            if(scale==1 || ANativeWindow_setBuffersGeometry(window,w,h,WINDOW_FORMAT_RGBA_8888))return;
            scale=1;
            filter=crt::Off;
            message("CRT surface unavailable");
        }
        width=w*scale;height=h*scale;
    }
    ANativeWindow_Buffer dest{};
    if(ANativeWindow_lock(window,&dest,nullptr))return;
    if(dest.width>=int(width) && dest.height>=int(height) && dest.stride>=int(width)){
        auto* out=static_cast<uint32_t*>(dest.bits);
        if(scale==2) crt::render(pixels,w,h,out,dest.stride,filter);
        else for(unsigned y=0;y<h;y++)memcpy(out+y*dest.stride,pixels+y*w,w*4);
    }
    ANativeWindow_unlockAndPost(window);
}
void setCrt(int mode){
    std::lock_guard<std::mutex> lock(windowMutex);
    filter=crt::mode(mode);
    // The picker can compare a paused frame without stepping the guest.
    if(!lastFrame.empty())present(lastFrame.data(),frameW,frameH);
}
void video(const uint32_t* pixels,unsigned w,unsigned h){
    std::lock_guard<std::mutex> lock(windowMutex);
    lastFrame.assign(pixels,pixels+size_t(w)*h);frameW=w;frameH=h;
    present(pixels,w,h);
}
}
