#include "core_api.h"
#include "crt_filter.h"
#include "debug_session.h"
#include "machine_config.h"
#include "memory_editor.h"
#include "midi_synth.h"
#include <windows.h>
#include <mmsystem.h>
#include <algorithm>
#include <array>
#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

extern "C" IMAGE_DOS_HEADER __ImageBase;
namespace {
std::filesystem::path binaries() {
    wchar_t buf[32768];
    auto count=GetModuleFileNameW(reinterpret_cast<HMODULE>(&__ImageBase),buf,32768);
    if(!count || count>=32768) throw std::runtime_error("Application directory unavailable");
    return std::filesystem::path(buf).parent_path();
}

struct Audio {
    struct Chunk {
        WAVEHDR header{};
        std::vector<int16_t> data;
    };
    std::array<Chunk,5> pool;
    HWAVEOUT device=nullptr;
    unsigned rate=0;
    int volume=0;
    bool failed=false;
    MidiSynth midi;
    std::vector<int16_t> mix;
    void clear() {
        if(device) {
            waveOutReset(device);
            for(auto& chunk:pool) {
                if(chunk.header.dwFlags & WHDR_PREPARED)
                    waveOutUnprepareHeader(device,&chunk.header,sizeof(WAVEHDR));
                chunk.header={};
            }
            waveOutClose(device);
            device=nullptr;
        }
    }
    void queue(const int16_t* pcm,size_t frames,unsigned frequency) {
        if(!pcm || !frames || frames>32768 || frequency<8000 || frequency>192000) return;
        if(!volume || failed) return;
        if(device && rate!=frequency) clear();
        if(!device) {
            rate=frequency;
            WAVEFORMATEX format{WAVE_FORMAT_PCM,2,rate,rate*4,4,16,0};
            if(waveOutOpen(&device,WAVE_MAPPER,&format,0,0,CALLBACK_NULL)!=MMSYSERR_NOERROR) {
                device=nullptr; failed=true; return;
            }
        }
        mix.resize(frames*2);
        midi.mix(pcm,mix.data(),frames,frequency);
        for(auto& chunk:pool) {
            auto& h=chunk.header;
            if(h.dwFlags & WHDR_INQUEUE) continue;
            if((h.dwFlags & WHDR_PREPARED) && waveOutUnprepareHeader(device,&h,sizeof h)) continue;
            chunk.data.resize(mix.size());
            for(size_t i=0;i<mix.size();i++) chunk.data[i]=int16_t(int(mix[i])*volume/100);
            h={}; h.lpData=reinterpret_cast<char*>(chunk.data.data());
            h.dwBufferLength=DWORD(chunk.data.size()*sizeof(int16_t));
            if(waveOutPrepareHeader(device,&h,sizeof h) || waveOutWrite(device,&h,sizeof h)) failed=true;
            return;
        }
    }
} audioOut;

HMODULE module=nullptr;
const NecCore* core=nullptr;
MemoryEditor editor([]{
    std::vector<NecMemoryRegion> regions;
    if(core && core->memory) {
        auto count=core->memory(nullptr,0);
        if(count>0 && count<=128) {
            regions.resize(count);
            if(core->memory(regions.data(),count)!=count) regions.clear();
        }
    }
    return regions;
});
std::vector<uint32_t> pixels;
unsigned width=0,height=0;
bool received=false,mouseOn=true,silent=false,draw=true;
std::string message;
DebugSession diagnostics;
bool wantVideo(unsigned w,unsigned h) { return draw && w>0 && h>0 && w<=2048 && h<=2048; }
void video(const uint32_t* p,unsigned w,unsigned h) {
    if(!p || !wantVideo(w,h)) return;
    width=w; height=h;
    pixels.resize(size_t(w)*h);
    for(size_t i=0;i<pixels.size();++i) {
        uint32_t v=p[i];
        pixels[i]=0xff000000u | ((v&255)<<16) | (v&0xff00) | ((v>>16)&255);
    }
    received=true;
}
void audio(const int16_t* p,size_t count,unsigned rate) { if(!silent) audioOut.queue(p,count,rate); }
void note(const char* s) { if(s) { message=s; diagnostics.event(s); } }
void midi(uint8_t value) { if(audioOut.midi.enabled()) audioOut.midi.write(value); }
void dosFile(unsigned op,const char* name,int result) { diagnostics.file(op,name,result); }
void closeCore() {
    editor.invalidate();
    if(core) { core->close(); core=nullptr; }
    if(module) { FreeLibrary(module); module=nullptr; }
    audioOut.clear();
    audioOut.midi.close();
    pixels.clear();
    width=height=0;
}
}
bool readAsset(const char* name,void* dest,size_t bytes) {
    std::ifstream input(binaries()/name,std::ios::binary);
    return bool(input.read(static_cast<char*>(dest),bytes));
}

// The player process has one session, owned exclusively by its emulation
// thread. Only primitive values and borrowed frame buffers cross this ABI.
#define API extern "C" __declspec(dllexport)
API int nec_start(int platform,int mode,const char* a,const char* b,int mouse,int useMidi,int volume) noexcept try {
    if(core || (platform!=88 && platform!=98)) return 0;
    message.clear();
    diagnostics.begin();
    auto file=binaries()/(platform==88?L"pc88.dll":L"pc98.dll");
    module=LoadLibraryExW(file.c_str(),nullptr,LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR|LOAD_LIBRARY_SEARCH_SYSTEM32);
    if(!module) { message="Core DLL unavailable"; return 0; }
    auto entry=reinterpret_cast<NecCoreEntry>(GetProcAddress(module,"nec_core_v2"));
    auto table=entry?entry():nullptr;
    if(!table || table->version!=NEC_CORE_ABI || table->size!=sizeof(NecCore) || table->platform!=unsigned(platform) ||
       !table->debug || (platform==98 && (!(table->capabilities & NEC_CD_ROM) || !table->diskPath))) {
        message="Incompatible core interface"; closeCore(); return 0;
    }
    core=table;
    audioOut.failed=false;
    audioOut.volume=std::clamp(volume,0,100);
    if(useMidi && !audioOut.midi.open("asset:midi/TimGM6mb.sf2",machineInt(readMachineConfig("."),"midi_volume",80,0,100))) {
        message="MIDI SoundFont missing"; closeCore(); return 0;
    }
    received=false; silent=false; draw=true;
    if(!core->open(".",a,b,mode,{video,audio,note,midi,note,wantVideo,dosFile})) {
        closeCore(); return 0;
    }
    mouseOn=mouse!=0;
    core->enableMouse(mouseOn);
    return 1;
} catch(...) { message="Machine initialization failed"; return 0; }

API const char* nec_message() { return message.c_str(); }
API double nec_fps() { return core ? std::clamp(core->fps(),20.0,120.0) : 60; }
API int nec_step(int display,int quiet) noexcept try {
    if(!core) return 0;
    silent=quiet!=0; draw=display!=0;
    diagnostics.frame();
    core->frame();
    editor.tick();
    return 1;
} catch(...) { return 0; }

API const uint32_t* nec_pixels(int* w,int* h,int force) {
    if(!width || (!received && !force)) return nullptr;
    *w=int(width); *h=int(height); received=false;
    return pixels.data();
}
API void nec_key(int key,int down) { if(core) core->key(key,down!=0); }
API void nec_mouse(int x,int y,int buttons) { if(core && mouseOn) core->mouse(x,y,unsigned(buttons)); }
API unsigned nec_mouse_reads() { return core && mouseOn && core->mouseReads ? core->mouseReads() : 0; }
// Pure display transform. No access to the session or the emulation thread.
API void nec_crt(const uint32_t* src,unsigned w,unsigned h,uint32_t* dst,unsigned stride,int mode) {
    crt::render(src,w,h,dst,stride,mode);
}
API void nec_sound(int volume) {
    audioOut.volume=std::clamp(volume,0,100);
    if(!volume) audioOut.clear();
}
API int nec_audio_failed() { return audioOut.failed; }
API int nec_mount(int drive,const char* path) noexcept try {
    bool ok=core && core->mount(drive,path,0,true);
    diagnostics.event(!ok ? "FDD mount failed" : *path ? "FDD mounted" : "FDD ejected");
    return ok;
} catch(...) { return 0; }
API int nec_attached(int drive,const char* path) {
    if(!core || !core->diskPath) return 1;
    auto current=core->diskPath(drive);
    return std::string(current?current:"")==path;
}
API void nec_reset() {
    if(!core) return;
    editor.invalidate();
    audioOut.clear(); audioOut.midi.reset(); core->reset();
    diagnostics.event("Reset");
}
API int nec_flush() { return core && core->flush(); }
API int nec_save(const char* path) noexcept try {
    if(!core || !core->flush() || !core->saveState(path) ||
       (audioOut.midi.enabled() && !audioOut.midi.save(std::string(path)+".midi"))) {
        diagnostics.event("State save failed"); return 0;
    }
    diagnostics.event("State saved");
    return 1;
} catch(...) { return 0; }
API int nec_check(const char* path) noexcept try {
    return core && core->checkState(path);
} catch(...) { return 0; }
API int nec_restore(const char* path) noexcept try {
    if(!core || !core->checkState(path) || !core->loadState(path)) {
        diagnostics.event("State restore failed"); return 0;
    }
    diagnostics.event("State restored");
    editor.invalidate();
    audioOut.clear();
    if(audioOut.midi.enabled() && !audioOut.midi.load(std::string(path)+".midi")) audioOut.midi.reset();
    return 1;
} catch(...) { return 0; }
API void nec_stop() { closeCore(); }
API const char* nec_debug(int clear,uint32_t address,int bank,int* bytes) noexcept try {
    if(!core || !bytes) return nullptr;
    static std::string snapshot;
    if(clear) diagnostics.clear();
    snapshot=diagnostics.capture(core,address,bank);
    *bytes=int(snapshot.size());
    return snapshot.data();
} catch(...) { return nullptr; }
API const char* nec_memory(int action,const int64_t* values,int count) noexcept try {
    if(!core || count<0 || count>512 || (count && !values)) return nullptr;
    static std::string response;
    std::vector<int64_t> args;
    if(count) args.assign(values,values+count);
    response=editor.command(action,args);
    return response.c_str();
} catch(...) { return nullptr; }
