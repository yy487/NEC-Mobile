#include "core_api.h"
#include "debug_session.h"
#include "machine_config.h"
#include "midi_synth.h"
#include "snapshot_meta.h"
#include <jni.h>
#include "host_output.h"
#include "host_input.h"
#include <android/log.h>
#include <dlfcn.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstring>
#include <deque>
#include <mutex>
#include "memory_editor.h"
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
#include <future>
#include <memory>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>

namespace {
using output::closeAudio;
std::mutex statusMutex, commandMutex;
std::condition_variable wake;
std::thread worker;
std::atomic<bool> stopping{false}, paused{false};
std::atomic<bool> workerRunning{false};
std::atomic<bool> guestMouseActive{false};
std::string status = "Ready";
std::string startupWarning;
std::string startupError;
std::string machineInfo;
std::atomic<int> startState{0};
std::array<std::string, 2> driveMedia;
std::array<int, 2> driveIndices{};
MidiSynth midiSynth;
struct Command { int type, a = 0, b = 0, c = 0; std::string path; std::shared_ptr<std::promise<std::string>> result; std::vector<int64_t> numbers; };
std::deque<Command> commands;
enum { Key, Mouse, Mount, Flush, Reset, Pause, Resume, ReleaseKeys, ReopenAudio, SaveState, LoadState, MemoryEdit, Checkpoint, Speed, Debug, Crt };

DebugSession diagnostics;
void dosFile(unsigned op,const char* name,int result){
    diagnostics.file(op,name,result);
}

void message(const char* text) {
    if (!text) return;
    diagnostics.event(text);
    std::lock_guard<std::mutex> lock(statusMutex);
    status = text;
    if (status.rfind("PC-98 config:", 0) == 0 || status.rfind("PC-88 config:", 0) == 0 || status.rfind("PC-98 sound BIOS loaded:", 0) == 0 || status.rfind("PC-98 font loaded:", 0) == 0) {
        if (!machineInfo.empty()) machineInfo += "\n";
        machineInfo += status;
    }
    // Old M88 messages may contain CP932. NewStringUTF must receive valid UTF-8.
    for (char& byte : status) if (static_cast<unsigned char>(byte) >= 128) byte = '?';
}
void enqueue(Command command) {
    std::lock_guard<std::mutex> lock(commandMutex);
    if (command.type == Mouse && !commands.empty() && commands.back().type == Mouse && commands.back().c == command.c) {
        commands.back().a = std::clamp(commands.back().a + command.a, -32767, 32767);
        commands.back().b = std::clamp(commands.back().b + command.b, -32767, 32767);
        wake.notify_one(); return;
    }
    if (commands.size() >= 512) {
        commands.erase(std::remove_if(commands.begin(),commands.end(),[](const Command& c) { return c.type==Key || c.type==Mouse; }),commands.end());
        commands.push_back({ReleaseKeys});
    }
    commands.push_back(std::move(command));
    wake.notify_one();
}
void run(int platform, std::string directory, std::string disk, std::string secondDisk, int mode, int firstIndex, int secondIndex, bool mouseEnabled) {
    void* library = nullptr;
    const NecCore* core = nullptr;
    HostInput input;
    bool stateBroken=false;
    SnapshotMeta current;
    current.platform=platform; current.mode=mode; current.directory=directory;
    std::string hardDiskPath;
    for (const char* suffix:{".hdi",".nhd",".hdd",".thd"})
        if (disk.size()>=strlen(suffix) && disk.compare(disk.size()-strlen(suffix),strlen(suffix),suffix)==0) hardDiskPath=disk;
    std::string initialFloppyA = hardDiskPath.empty() ? disk : "";
    std::string initialFloppyB = secondDisk;
    MachineConfig configuration;
    MemoryEditor editor([&] {
        if (!core || !core->memory) return std::vector<NecMemoryRegion>{};
        size_t count = core->memory(nullptr, 0);
        if (count > 1024) throw std::runtime_error("内存区域数量无效");
        std::vector<NecMemoryRegion> regions(count);
        if (count && core->memory(regions.data(), count) != count) throw std::runtime_error("内存区域已改变，请重新打开修改器");
        return regions;
    });
    auto releaseKeys = [&] { input.release(*core); };
    auto syncFile=[](const std::string& path) {
        int fd=::open(path.c_str(),O_RDONLY); if (fd<0) return false;
        bool ok=fsync(fd)==0; ::close(fd); return ok;
    };
    auto saveSession=[&](const std::string& folder) {
        if (!core->flush()) return false;
        { std::lock_guard<std::mutex> lock(statusMutex);
          current.media=driveMedia;
          for (size_t i=0;i<2;++i) current.indices[i]=driveIndices[i]; }
        return core->saveState((folder+"/machine.bin").c_str()) && core->checkState((folder+"/machine.bin").c_str()) && current.write(folder+"/host.bin") && midiSynth.save(folder+"/midi.bin") &&
            syncFile(folder+"/machine.bin") && syncFile(folder+"/host.bin") && syncFile(folder+"/midi.bin");
    };
    auto installMedia=[&](const SnapshotMeta& target) {
        for (int i=0;i<2;++i) if (!core->mount(i,"",0,false)) return false;
        for (int i=0;i<2;++i) if (!target.media[i].empty() && !core->mount(i,target.media[i].c_str(),target.indices[i],false)) return false;
        return true;
    };
    auto restoreSession=[&](const std::string& folder) -> std::string {
        SnapshotMeta target;
        MidiSynth checkMidi;
        if (!target.read(folder+"/host.bin") || target.platform != current.platform || target.directory != directory || !checkMidi.load(folder+"/midi.bin")) return "State is incomplete or incompatible";
        if (target.mode!=current.mode || stateHardwareConfig(target.config)!=stateHardwareConfig(current.config)) return "STATE_RESTART_REQUIRED";
        if (!core->checkState((folder+"/machine.bin").c_str())) return "State is incomplete or incompatible";
        for (const auto& path:target.media) if (!path.empty() && access(path.c_str(),R_OK)) return "State disk is missing";
        if (!hardDiskPath.empty() && access(hardDiskPath.c_str(),R_OK)) return "State disk is missing";
        if (!target.media[0].empty() && target.media[0]==target.media[1] && target.indices[0]==target.indices[1]) return "State contains duplicate disks";
        std::string recovery=directory+"/states/recovery";
        mkdir(recovery.c_str(),0700);
        if (!saveSession(recovery)) return "Cannot protect the current session; load cancelled";
        SnapshotMeta previous=current;
        bool ok=installMedia(target) && core->loadState((folder+"/machine.bin").c_str()) && midiSynth.load(folder+"/midi.bin");
        if (!ok) {
            if (!installMedia(previous) || !core->loadState((recovery+"/machine.bin").c_str()) || !midiSynth.load(recovery+"/midi.bin")) {
                stateBroken=true; paused.store(true);
                return "State recovery failed; restart the game";
            }
        }
        if (ok) {
            std::lock_guard<std::mutex> lock(statusMutex);
            current = target;
            driveMedia=target.media;
            for (size_t i=0;i<2;++i) driveIndices[i]=target.indices[i];
        }
        for (const auto* name:{"machine.bin","host.bin","midi.bin"}) unlink((recovery+"/"+name).c_str());
        rmdir(recovery.c_str());
        return ok ? "" : "State load failed; current session restored";
    };
    std::deque<Command> pending;
    try {
        configuration=readMachineConfig(directory.c_str());
        const bool shortDirections = platform == 98 && machineText(configuration, "startup_direction_frames", "1") != "8";
        if (platform == 98) {
            hardDiskPath = machineText(configuration, "startup_hard_disk", hardDiskPath.c_str());
            initialFloppyA = machineText(configuration, "startup_floppy_a", initialFloppyA.c_str());
            initialFloppyB = machineText(configuration, "startup_floppy_b", initialFloppyB.c_str());
        }
        for (const auto& setting:configuration) current.config+=setting.first+"="+setting.second+"\n";
        if (!hardDiskPath.empty()) current.config+="host_hard_disk="+hardDiskPath+"\n";
        double hostSpeed = machineInt(configuration,"host_speed",100,50,200) / 100.0;
        bool fullSpeed = machineText(configuration,"host_fullspeed","OFF") == "ON";
        diagnostics.begin();
        output::configure(configuration,hostSpeed,fullSpeed,midiSynth,paused,stopping,message);
        if (machineText(configuration,"midi_enabled","OFF")=="ON") {
            if (!midiSynth.open(machineText(configuration,"midi_soundfont",""),machineInt(configuration,"midi_volume",80,0,100)))
                throw std::runtime_error("MIDI soundfont cannot be loaded; import a valid SF2 or turn MIDI off");
            message("MIDI synthesizer ready");
        }
        if(platform!=88 && platform!=98)throw std::runtime_error("Unsupported machine");
        library = dlopen(platform == 88 ? "libpc88.so" : "libpc98.so", RTLD_NOW | RTLD_LOCAL);
        if (!library) throw std::runtime_error(dlerror());
        auto entry = reinterpret_cast<const NecCore* (*)()>(dlsym(library, "nec_core_v2"));
        if (!entry) throw std::runtime_error("Native core entry is missing");
        const NecCore* api=entry();
        if(!api || api->version!=NEC_CORE_ABI || api->size!=sizeof(NecCore) || api->platform!=uint32_t(platform) ||
           !api->debug || (platform==98 && !(api->capabilities&NEC_CD_ROM)) ||
           ((api->capabilities&NEC_VERIFY_FLOPPY) && !api->diskPath) || (!hardDiskPath.empty() && !(api->capabilities&NEC_HARD_DISK)))
            throw std::runtime_error("Native core API mismatch");
        core=api;
        bool embedded=core->capabilities&NEC_EMBEDDED_DISKS;
        message("Starting core...");
        // PC-88 needs both internal disk selections installed before the boot reset.
        if (!core->open(directory.c_str(), embedded ? "" : disk.c_str(), embedded ? "" : secondDisk.c_str(), mode, {output::video, output::audio, message, [](uint8_t byte) {
                static thread_local bool midiReceived=false;
                if (midiSynth.enabled()) { if (!midiReceived) { midiReceived=true; message("MIDI hardware output active"); } midiSynth.write(byte); }
            }, [](const char* text) {
                diagnostics.event(text);
                std::lock_guard<std::mutex> lock(statusMutex);
                startupWarning = text;
            }, output::wantVideo,dosFile})) {
            std::lock_guard<std::mutex> lock(statusMutex);
            throw std::runtime_error(status == "Starting core..." ? "Core initialization failed. Check the selected platform, ROMs and disk." :
                                     "Core initialization failed: " + status);
        }
        if (embedded) {
            if (firstIndex < 0 || firstIndex >= 64 || secondIndex < 0 || secondIndex >= 64 ||
                    (!secondDisk.empty() && disk == secondDisk && firstIndex == secondIndex) ||
                    (!disk.empty() && !core->mount(0, disk.c_str(), firstIndex, false)) ||
                    (!secondDisk.empty() && !core->mount(1, secondDisk.c_str(), secondIndex, false)))
                throw std::runtime_error("Boot disk selection failed");
            core->reset();
        }
        if (!core->enableMouse(mouseEnabled)) throw std::runtime_error("Mouse connection failed");
        if (core->diskPath) {
            std::array<std::string, 2> expected{initialFloppyA, initialFloppyB};
            for (int drive = 0; drive < 2; drive++) {
                const char* actual = core->diskPath(drive);
                if (expected[drive] != (actual ? actual : ""))
                    throw std::runtime_error(drive == 0 ? "Floppy A could not be mounted" : "Floppy B could not be mounted");
            }
        }
        message(output::received() ? "Running" : "Core started; waiting for video");
        {
            std::lock_guard<std::mutex> lock(statusMutex);
            driveMedia = {initialFloppyA, initialFloppyB};
            driveIndices = {firstIndex, secondIndex};
        }
        startState.store(2);
        unsigned lastMouseReads = core->mouseReads ? core->mouseReads() : 0;
        auto next = std::chrono::steady_clock::now();
        auto lastFlush = next;
        auto advance = [&] {
            input.frame(*core,shortDirections);
            editor.tick();
            diagnostics.frame();
            core->frame();
            editor.tick();
            if (core->mouseReads) {
                unsigned reads = core->mouseReads();
                if (reads != lastMouseReads) guestMouseActive.store(true);
                lastMouseReads = reads;
            }
        };
        while (!stopping.load()) {
            pending.clear();
            {
                std::lock_guard<std::mutex> lock(commandMutex);
                pending.swap(commands);
            }
            for (const auto& command : pending) {
                switch (command.type) {
                case Key:
                    if (!paused.load()) input.key(command.a,command.b!=0);
                    break;
                case Mouse:
                    if (!paused.load() && mouseEnabled) input.mouse(command.a,command.b,command.c);
                    break;
                case Mount: {
                    if (command.a < 0 || command.a > 1 || command.b < 0 || command.b >= (embedded ? 64 : 1)) {
                        if (command.result) command.result->set_value("Disk mount failed");
                        message("Disk mount failed"); break;
                    }
                    std::string previous;
                    int previousIndex;
                    bool occupied;
                    {
                        std::lock_guard<std::mutex> lock(statusMutex);
                        previous = driveMedia[command.a]; previousIndex = driveIndices[command.a];
                        occupied = !command.path.empty() && driveMedia[1 - command.a] == command.path && driveIndices[1 - command.a] == command.b;
                    }
                    if (occupied) {
                        if (command.result) command.result->set_value("Disk already in other drive");
                        message("Disk already in other drive"); break;
                    }
                    std::string result;
                    if (core->mount(command.a, command.path.c_str(), command.b, true)) {
                        {
                            std::lock_guard<std::mutex> lock(statusMutex);
                            driveMedia[command.a] = command.path; driveIndices[command.a] = command.b;
                        }
                    } else if (embedded && !command.path.empty() && !core->mount(command.a, previous.c_str(), previousIndex, false)) {
                        { std::lock_guard<std::mutex> lock(statusMutex); driveMedia[command.a].clear(); driveIndices[command.a] = 0; }
                        result = "Disk mount failed; drive empty";
                    } else if (core->diskPath) {
                        const char* currentPath = core->diskPath(command.a);
                        std::string actual = currentPath ? currentPath : "";
                        { std::lock_guard<std::mutex> lock(statusMutex); driveMedia[command.a] = actual; driveIndices[command.a] = 0; }
                        result = actual.empty() && !previous.empty() ? "Disk mount failed; drive empty" : "Disk mount failed";
                    } else result = command.path.empty() ? "Disk eject failed" : "Disk mount failed";
                    if (command.result) command.result->set_value(result);
                    message(result.empty() ? (command.path.empty() ? "Disk ejected" : "Disk mounted") : result.c_str());
                    break;
                }
                case Flush: message(core->flush() ? "Disk changes flushed" : "Disk write failed"); break;
                case Reset:
                    editor.invalidate();
                    releaseKeys(); midiSynth.reset(); core->reset();
                    lastMouseReads = core->mouseReads ? core->mouseReads() : 0;
                    guestMouseActive.store(false); message("Reset"); break;
                case Pause:
                    releaseKeys(); paused.store(true); closeAudio();
                    message(core->flush() ? "Paused" : "Paused; disk write failed"); break;
                case Resume: if (!stateBroken) paused.store(false); next = std::chrono::steady_clock::now(); message("Running"); break;
                case ReleaseKeys: releaseKeys(); break;
                case ReopenAudio: closeAudio(); break;
                case Crt: output::setCrt(command.a); break;
                case Speed:
                    fullSpeed=command.a==0;
                    hostSpeed=fullSpeed ? 1.0 : std::clamp(command.a,50,200)/100.0;
                    output::setSpeed(hostSpeed,fullSpeed);
                    next=std::chrono::steady_clock::now();break;
                case SaveState: case LoadState: case Checkpoint: {
                    std::string result;
                    try {
                        if(command.type!=Checkpoint){releaseKeys(); closeAudio();}
                        if (stateBroken) result="State recovery failed; restart the game";
                        else if (command.type!=Checkpoint && !paused.load()) result="Pause the game before using a state slot";
                        else if (command.path.compare(0,directory.size()+8,directory+"/states/")!=0 || command.path.find("..")!=std::string::npos) result="Invalid state slot path";
                        else if (command.type!=LoadState) { if (!saveSession(command.path)) result="State save failed; previous slot preserved"; }
                        else {
                            editor.invalidate();
                            result=restoreSession(command.path);
                            lastMouseReads = core->mouseReads ? core->mouseReads() : 0;
                            guestMouseActive.store(false);
                        }
                    } catch (const std::exception&) { result="State operation failed"; }
                    if (command.result) command.result->set_value(result);
                    if(command.type!=Checkpoint)message(result.empty() ? (command.type==SaveState ? "State saved" : "State loaded") : result.c_str());
                    next=std::chrono::steady_clock::now(); break;
                }
                case Debug: {
                    if (command.a==1 && (!paused.load() || stateBroken)) {
                        command.result->set_value("Step unavailable");
                        break;
                    }
                    if (command.a==1) advance();
                    if (command.a==2) diagnostics.clear();
                    command.result->set_value(diagnostics.capture(core,uint32_t(command.b),command.c));
                    break;
                }
                case MemoryEdit: {
                    std::string result;
                    if (!paused.load() && command.a != 0 && command.a != 6 && command.a != 7)
                        result = "{\"error\":\"请先暂停游戏再搜索或修改数值\"}";
                    else result = editor.command(command.a, command.numbers);
                    if (command.result) command.result->set_value(std::move(result));
                    break;
                }
                }
            }
            if (paused.load()) {
                std::unique_lock<std::mutex> lock(commandMutex);
                wake.wait_for(lock, std::chrono::milliseconds(100), [] { return stopping.load() || !commands.empty(); });
                continue;
            }
            auto now = std::chrono::steady_clock::now();
            if (now < next) {
                std::unique_lock<std::mutex> lock(commandMutex);
                wake.wait_until(lock, next, [] { return stopping.load() || !commands.empty(); });
                continue;
            }
            advance();
            now = std::chrono::steady_clock::now();
            if (now - lastFlush > std::chrono::seconds(2)) {
                if (!core->flush()) message("Disk write failed");
                lastFlush = now;
            }
            double fps = core->fps();
            if (fps < 10 || fps > 200) fps = 60;
            if (fullSpeed) { next = now; continue; }
            next += std::chrono::microseconds(static_cast<int64_t>(1000000.0 / (fps * hostSpeed)));
            if (now - next > std::chrono::milliseconds(250)) next = now;
            std::unique_lock<std::mutex> lock(commandMutex);
            wake.wait_until(lock, next, [] { return stopping.load() || !commands.empty(); });
        }
        releaseKeys();
        bool saved = core->flush();
        core->close();
        core = nullptr;
        message(saved ? "Stopped; disk changes flushed" : "Stopped; disk write failed");
    } catch (const std::exception& error) {
        { std::lock_guard<std::mutex> lock(statusMutex); startupError = error.what(); }
        startState.store(3);
        message(error.what());
    } catch (...) {
        { std::lock_guard<std::mutex> lock(statusMutex); startupError = "Unknown core error"; }
        startState.store(3); message("Unknown core error");
    }
    if (core) try { core->close(); } catch (...) { }
    closeAudio();
    if (stopping.load()) startState.store(0);
    midiSynth.close();
    if (library) dlclose(library);
    { std::lock_guard<std::mutex> lock(commandMutex);
      workerRunning.store(false);
      for (auto& command:pending) if (command.result) {
          try { command.result->set_value("Game session has stopped"); }
          catch (const std::future_error&) { /* Already completed earlier in this batch. */ }
      }
      for (auto& command:commands) if (command.result) command.result->set_value("Game session has stopped");
      commands.clear(); }
}
std::string string(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* text = env->GetStringUTFChars(value, nullptr);
    std::string copy = text ? text : "";
    if (text) env->ReleaseStringUTFChars(value, text);
    return copy;
}
}

extern "C" JNIEXPORT jboolean JNICALL Java_org_necmobile_Native_start(JNIEnv* env, jclass, jint platform, jstring dir, jstring disk, jstring secondDisk, jint mode, jint firstIndex, jint secondIndex, jboolean mouseEnabled) {
    if (worker.joinable()) return false;
    stopping.store(false); paused.store(true); guestMouseActive.store(false);
    workerRunning.store(true);
    { std::lock_guard<std::mutex> lock(commandMutex); commands.clear(); }
    { std::lock_guard<std::mutex> lock(statusMutex); driveMedia = {}; driveIndices = {}; startupWarning.clear(); startupError.clear(); machineInfo.clear(); }
    startState.store(1);
    worker = std::thread(run, platform, string(env, dir), string(env, disk), string(env, secondDisk), mode, firstIndex, secondIndex, mouseEnabled != 0);
    return true;
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_surface(JNIEnv* env, jclass, jobject surface) {
    output::surface(env,surface);
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_key(JNIEnv*, jclass, jint key, jboolean down) { enqueue({Key, key, down}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_mouse(JNIEnv*, jclass, jint x, jint y, jint buttons) { enqueue({Mouse, x, y, buttons}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_pause(JNIEnv*, jclass, jboolean value) { enqueue({value ? Pause : Resume}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_flush(JNIEnv*, jclass) { enqueue({Flush}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_audioChanged(JNIEnv*, jclass) { enqueue({ReopenAudio}); }
extern "C" JNIEXPORT jboolean JNICALL Java_org_necmobile_Native_checkSoundFont(JNIEnv* env,jclass,jstring path) {
    try { return MidiSynth::validate(string(env,path)); } catch (...) { return false; }
}
// Keep the legacy NECSTATE024 decoder and mixer/settings policy in one place.
extern "C" JNIEXPORT jboolean JNICALL Java_org_necmobile_Native_hostSetting(JNIEnv* env,jclass,jstring key) {
    return hostSetting(string(env,key));
}
extern "C" JNIEXPORT jobjectArray JNICALL Java_org_necmobile_Native_snapshotInfo(JNIEnv* env,jclass,jstring folder,jstring owner,jint platform) {
    SnapshotMeta saved;
    if(!saved.read(string(env,folder)+"/host.bin") || saved.platform!=uint32_t(platform) ||
       saved.directory!=string(env,owner))return nullptr;
    std::string hardware,hard,device="auto",line;
    std::istringstream config(saved.config);
    while(std::getline(config,line)){
        auto pos=line.find('=');
        if(pos==std::string::npos || !pos)return nullptr;
        std::string key=line.substr(0,pos);
        if(key=="host_hard_disk")hard=line.substr(pos+1);
        else if(key=="startup_boot_device")device=line.substr(pos+1);
        else hardware+=line+"\n";
    }
    std::array<std::string,8> values{std::to_string(saved.mode),hardware,saved.media[0],std::to_string(saved.indices[0]),
                                    saved.media[1],std::to_string(saved.indices[1]),hard,device};
    auto result=env->NewObjectArray(values.size(),env->FindClass("[B"),nullptr);
    if(!result)return nullptr;
    for(size_t i=0;i<values.size();++i){
        auto value=env->NewByteArray(jsize(values[i].size()));
        if(!value)return nullptr;
        env->SetByteArrayRegion(value,0,jsize(values[i].size()),reinterpret_cast<const jbyte*>(values[i].data()));
        env->SetObjectArrayElement(result,i,value);
        env->DeleteLocalRef(value);
    }
    return result;
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_org_necmobile_Native_debug(JNIEnv* env,jclass,jint action,jint address,jint bank) try {
    auto result=std::make_shared<std::promise<std::string>>();
    auto done=result->get_future();
    {
        std::lock_guard<std::mutex> lock(commandMutex);
        if (!workerRunning.load() || stopping.load() || action<0 || action>2) return nullptr;
        commands.push_back({Debug,action,address,bank,{},result});
    }
    wake.notify_one();
    std::string lines=done.get();
    auto array=env->NewByteArray(jsize(lines.size()));
    if(array)env->SetByteArrayRegion(array,0,jsize(lines.size()),reinterpret_cast<const jbyte*>(lines.data()));
    return array;
} catch (...) { return nullptr; }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_speed(JNIEnv*,jclass,jint percent){enqueue({Speed,percent});}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_crt(JNIEnv*,jclass,jint mode){enqueue({Crt,mode});}
extern "C" JNIEXPORT jintArray JNICALL Java_org_necmobile_Native_framePixels(JNIEnv* env,jclass){return output::pixels(env);}
static jstring doState(JNIEnv* env,jstring folder,int type) {
    auto result=std::make_shared<std::promise<std::string>>(); auto future=result->get_future();
    { std::lock_guard<std::mutex> lock(commandMutex);
      if (!workerRunning.load() || stopping.load()) return env->NewStringUTF("Game session has stopped");
      commands.push_back({type,0,0,0,string(env,folder),result}); }
    wake.notify_one();
    try {return env->NewStringUTF(future.get().c_str());}
    catch(...){return env->NewStringUTF("Game session has stopped");}
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_state(JNIEnv* env,jclass,jstring folder,jboolean load) {
    return doState(env,folder,load ? LoadState : SaveState);
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_checkpoint(JNIEnv* env,jclass,jstring folder) {
    return doState(env,folder,Checkpoint);
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_reset(JNIEnv*, jclass) { enqueue({Reset}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_memorySearch(JNIEnv*, jclass, jboolean cancel) { MemoryEditor::cancelSearch(cancel); }
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_memory(JNIEnv* env, jclass, jint action, jlongArray arguments) {
    std::vector<int64_t> numbers;
    jsize count = arguments ? env->GetArrayLength(arguments) : 0;
    if (count > 512) return env->NewStringUTF("{\"error\":\"修改器参数过多\"}");
    if (count) {
        std::vector<jlong> data(size_t(count), 0);
        env->GetLongArrayRegion(arguments, 0, count, data.data());
        if (env->ExceptionCheck()) return nullptr;
        numbers.assign(data.begin(), data.end());
    }
    auto result = std::make_shared<std::promise<std::string>>();
    auto future = result->get_future();
    {
        std::lock_guard<std::mutex> lock(commandMutex);
        if (!workerRunning.load() || stopping.load()) return env->NewStringUTF("{\"error\":\"游戏已停止\"}");
        commands.push_back({MemoryEdit,action,0,0,{},result,std::move(numbers)});
    }
    wake.notify_one();
    try { return env->NewStringUTF(future.get().c_str()); }
    catch (...) { return env->NewStringUTF("{\"error\":\"游戏已停止\"}"); }
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_releaseKeys(JNIEnv*, jclass) { enqueue({ReleaseKeys}); }
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_disk(JNIEnv* env, jclass, jint drive) {
    std::lock_guard<std::mutex> lock(statusMutex);
    return env->NewStringUTF(drive >= 0 && drive < 2 ? driveMedia[drive].c_str() : "");
}
extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_diskIndex(JNIEnv*, jclass, jint drive) {
    std::lock_guard<std::mutex> lock(statusMutex);
    return drive >= 0 && drive < 2 ? driveIndices[drive] : 0;
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_mount(JNIEnv* env, jclass, jint drive, jstring path, jint index) { enqueue({Mount, drive, index, 0, string(env, path)}); }
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_mountResult(JNIEnv* env, jclass, jint drive, jstring path, jint index) {
    auto result = std::make_shared<std::promise<std::string>>();
    auto future = result->get_future();
    {
        std::lock_guard<std::mutex> lock(commandMutex);
        if (!workerRunning.load() || stopping.load()) return env->NewStringUTF("Game session has stopped");
        commands.push_back({Mount, drive, index, 0, string(env, path), result});
    }
    wake.notify_one();
    try { return env->NewStringUTF(future.get().c_str()); }
    catch (const std::exception&) { return env->NewStringUTF("Game session has stopped"); }
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_status(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(statusMutex);
    return env->NewStringUTF(status.c_str());
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_takeStartupWarning(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(statusMutex);
    jstring result = env->NewStringUTF(startupWarning.c_str());
    startupWarning.clear();
    return result;
}
extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_startState(JNIEnv*, jclass) { return startState.load(); }
extern "C" JNIEXPORT jboolean JNICALL Java_org_necmobile_Native_mouseActivity(JNIEnv*, jclass) { return guestMouseActive.load(); }
extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_videoGeometry(JNIEnv*, jclass) { return output::geometry(); }
extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_audioDevice(JNIEnv*, jclass) { return output::device(); }
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_audioInfo(JNIEnv* env, jclass) {
    return env->NewStringUTF(output::audioInfo().c_str());
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_startError(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(statusMutex);
    return env->NewStringUTF(startupError.c_str());
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_machineInfo(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(statusMutex);
    return env->NewStringUTF(machineInfo.c_str());
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_stop(JNIEnv*, jclass) {
    stopping.store(true); wake.notify_all();
    if (worker.joinable()) worker.join();
}
