#include "core_api.h"
#include "debug_session.h"
#include "host_input.h"
#include "machine_config.h"
#include "midi_synth.h"
#include "snapshot_meta.h"
#include "platform_log.h"
#if defined(__ANDROID__)
#include <jni.h>
#include <android/native_window_jni.h>
#include <aaudio/AAudio.h>
#else
#include "../ios/Native/ApplePlatform.h"
#include "host_engine.h"
#endif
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
std::mutex windowMutex, statusMutex, commandMutex;
std::condition_variable wake;
#if defined(__ANDROID__)
ANativeWindow* window;
#endif
std::thread worker;
std::atomic<bool> stopping{false}, paused{false};
std::atomic<bool> frameReceived{false};
std::atomic<bool> workerRunning{false};
std::atomic<bool> audioDisconnected{false};
std::atomic<bool> guestMouseActive{false};
std::string status = "Ready";
std::string startupWarning;
std::string startupError;
std::string machineInfo;
std::atomic<int> startState{0};
std::array<std::string, 2> driveMedia;
std::array<int, 2> driveIndices{};
unsigned videoWidth, videoHeight;
#if defined(__ANDROID__)
AAudioStream* stream;
#else
bool stream = false;
#endif
unsigned audioRate;
unsigned sourceRate, requestedAudioRate, audioBufferMs = 40;
double hostSpeed = 1.0, resamplePosition = 0;
bool fullSpeed = false, havePreviousSample = false;
std::array<int16_t, 2> previousSample{};
std::vector<int16_t> resampledAudio;
std::string audioInfo = "Audio output has not started";
std::atomic<unsigned> videoGeometry{0};
std::atomic<int> outputDevice{0};
std::chrono::steady_clock::time_point lastVideo{};
std::chrono::steady_clock::time_point audioRetry{};
unsigned outputVolume = 100;
MidiSynth midiSynth;
std::vector<int16_t> mixedAudio;
bool midiReceived=false, midiAudible=false;
constexpr size_t audioCapacity = 32768;
std::array<int16_t, audioCapacity * 2> audioBuffer{};
std::atomic<uint64_t> audioRead{0}, audioWrite{0};
struct Command { int type, a = 0, b = 0, c = 0; std::string path; std::shared_ptr<std::promise<std::string>> result; std::vector<int64_t> numbers; };
std::deque<Command> commands;
enum { Key, Mouse, Mount, Flush, Reset, Pause, Resume, ReleaseKeys, ReopenAudio, SaveState, LoadState, MemoryEdit, Speed, Checkpoint, Inspect };

DebugSession diagnostics;
void dosFile(unsigned op,const char* name,int result){
    diagnostics.file(op,name,result);
}

void message(const char* text) {
    if (!text) return;
    diagnostics.event(text);
    necLog(NecLogInfo, "NECMobile", text);
    std::lock_guard<std::mutex> lock(statusMutex);
    status = text;
    if (status.rfind("PC-98 config:", 0) == 0 || status.rfind("PC-88 config:", 0) == 0 || status.rfind("PC-98 sound BIOS loaded:", 0) == 0 || status.rfind("PC-98 font loaded:", 0) == 0) {
        if (!machineInfo.empty()) machineInfo += "\n";
        machineInfo += status;
    }
    // Old M88 messages may contain CP932. NewStringUTF must receive valid UTF-8.
    for (char& byte : status) if (static_cast<unsigned char>(byte) >= 128) byte = '?';
}
void fillAudio(void* output, int32_t frames) {
    auto* destination = static_cast<int16_t*>(output);
    uint64_t read = audioRead.load(std::memory_order_relaxed);
    uint64_t write = audioWrite.load(std::memory_order_acquire);
    if (paused.load(std::memory_order_relaxed) || stopping.load(std::memory_order_relaxed)) {
        std::fill(destination, destination + frames * 2, 0);
        audioRead.store(write, std::memory_order_release);
        return;
    }
    size_t available = std::min<uint64_t>(frames, write - read);
    for (size_t i = 0; i < available; ++i) {
        destination[i * 2] = audioBuffer[((read + i) % audioCapacity) * 2];
        destination[i * 2 + 1] = audioBuffer[((read + i) % audioCapacity) * 2 + 1];
    }
    std::fill(destination + available * 2, destination + frames * 2, 0);
    audioRead.store(read + available, std::memory_order_release);
}
#if defined(__ANDROID__)
aaudio_data_callback_result_t audioCallback(AAudioStream*, void*, void* output, int32_t frames) {
    fillAudio(output, frames); return AAUDIO_CALLBACK_RESULT_CONTINUE;
}
#endif
void closeAudio() {
#if defined(__ANDROID__)
    if (stream) { AAudioStream_requestStop(stream); AAudioStream_close(stream); }
    stream = nullptr;
#else
    if (stream) necAppleCloseAudio();
    stream = false;
#endif
    audioRate = 0;
    sourceRate = 0; resamplePosition = 0; havePreviousSample = false;
    audioRead.store(0);
    audioWrite.store(0);
}
#if defined(__ANDROID__)
void audioError(AAudioStream*, void*, aaudio_result_t) {
    // AAudio forbids closing the stream from its error callback.
    audioDisconnected.store(true, std::memory_order_release);
}
#endif
void audio(const int16_t* samples, size_t frames, unsigned rate) {
    // Advance synthesis even while an output device is being rebuilt.
    if (midiSynth.enabled()) {
        mixedAudio.resize(frames*2); midiSynth.mix(samples,mixedAudio.data(),frames,rate);
        if (!midiAudible && !std::equal(samples,samples+frames*2,mixedAudio.data())) { midiAudible=true; message("MIDI synthesized PCM active"); }
        samples=mixedAudio.data();
    }
    if (audioDisconnected.exchange(false)) { closeAudio(); audioRetry = {}; message("Audio route disconnected; rebuilding"); }
    if (paused.load() || stopping.load() || fullSpeed) return;
    if (!stream || sourceRate != rate) {
        if (std::chrono::steady_clock::now() < audioRetry) return;
        closeAudio();
        audioRetry = std::chrono::steady_clock::now() + std::chrono::seconds(1);
#if defined(__ANDROID__)
        AAudioStreamBuilder* builder = nullptr;
        if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK) return;
        AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
        AAudioStreamBuilder_setSampleRate(builder, requestedAudioRate);
        AAudioStreamBuilder_setChannelCount(builder, 2);
        AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
        AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
        AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
        AAudioStreamBuilder_setBufferCapacityInFrames(builder, int((requestedAudioRate ? requestedAudioRate : 48000) * audioBufferMs / 1000));
        AAudioStreamBuilder_setDataCallback(builder, audioCallback, nullptr);
        AAudioStreamBuilder_setErrorCallback(builder, audioError, nullptr);
        auto result = AAudioStreamBuilder_openStream(builder, &stream);
        AAudioStreamBuilder_delete(builder);
        if (result != AAUDIO_OK) { stream = nullptr; message("Audio unavailable; emulation continues muted"); return; }
        audioRate = unsigned(AAudioStream_getSampleRate(stream));
        outputDevice.store(AAudioStream_getDeviceId(stream));
        if (!audioRate) { closeAudio(); return; }
        int burst = std::max(1, AAudioStream_getFramesPerBurst(stream));
        int requestedFrames = std::max(burst * 2, int(audioRate * audioBufferMs / 1000));
        AAudioStream_setBufferSizeInFrames(stream, ((requestedFrames + burst - 1) / burst) * burst);
        { std::lock_guard<std::mutex> lock(statusMutex);
          audioInfo = "Requested: " + (requestedAudioRate ? std::to_string(requestedAudioRate) : "system") + " Hz / " + std::to_string(audioBufferMs) + " ms\nActual: " +
            std::to_string(audioRate) + " Hz / " + std::to_string(AAudioStream_getBufferSizeInFrames(stream)) + " frames\nBurst: " +
            std::to_string(burst) + " frames / device " + std::to_string(AAudioStream_getDeviceId(stream)); }
        if (AAudioStream_requestStart(stream) != AAUDIO_OK) { closeAudio(); return; }
#else
        audioRate = necAppleOpenAudio(requestedAudioRate, audioBufferMs, fillAudio, [] { audioDisconnected.store(true); });
        stream = audioRate != 0;
        if (!stream) { message("Audio unavailable; emulation continues muted"); return; }
        { std::lock_guard<std::mutex> lock(statusMutex);
          audioInfo = "Apple audio: " + std::to_string(audioRate) + " Hz / " + std::to_string(audioBufferMs) + " ms"; }
#endif
        sourceRate = rate;
        message("Audio output ready");
    }
    if (!stream) return;
    resampledAudio.clear();
    const double step = rate * hostSpeed / audioRate;
    for (size_t i = 0; i < frames; ++i) {
        if (!havePreviousSample) {
            previousSample = {samples[i * 2], samples[i * 2 + 1]}; havePreviousSample = true; continue;
        }
        while (resamplePosition < 1.0) {
            for (size_t channel = 0; channel < 2; ++channel)
                resampledAudio.push_back(int16_t(previousSample[channel] + (samples[i * 2 + channel] - previousSample[channel]) * resamplePosition));
            resamplePosition += step;
        }
        resamplePosition -= 1.0;
        previousSample = {samples[i * 2], samples[i * 2 + 1]};
    }
    samples = resampledAudio.data(); frames = resampledAudio.size() / 2;
    uint64_t write = audioWrite.load(std::memory_order_relaxed);
    uint64_t read = audioRead.load(std::memory_order_acquire);
    size_t count = std::min<uint64_t>(frames, audioCapacity - (write - read));
    for (size_t i = 0; i < count; ++i) {
        audioBuffer[((write + i) % audioCapacity) * 2] = samples[i * 2] * int(outputVolume) / 100;
        audioBuffer[((write + i) % audioCapacity) * 2 + 1] = samples[i * 2 + 1] * int(outputVolume) / 100;
    }
    audioWrite.store(write + count, std::memory_order_release);
}
bool wantVideo(unsigned width, unsigned height) {
    if (!width || !height || width > 2048 || height > 2048) return false;
    videoGeometry.store((width << 16) | height);
    if (!frameReceived.exchange(true)) message("Running");
    if (fullSpeed) {
        auto now = std::chrono::steady_clock::now();
        if (now - lastVideo < std::chrono::microseconds(16667)) return false;
        lastVideo = now;
    }
    return true;
}
void video(const uint32_t* pixels, unsigned width, unsigned height) {
#if defined(__ANDROID__)
    std::lock_guard<std::mutex> lock(windowMutex);
    if (!window) return;
    if (videoWidth != width || videoHeight != height) {
        if (ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_RGBA_8888)) return;
        videoWidth = width; videoHeight = height;
    }
    ANativeWindow_Buffer buffer{};
    if (ANativeWindow_lock(window, &buffer, nullptr)) return;
    if (buffer.width >= int(width) && buffer.height >= int(height)) {
        for (unsigned y = 0; y < height; ++y)
            memcpy(static_cast<uint32_t*>(buffer.bits) + y * buffer.stride, pixels + y * width, width * 4);
    }
    ANativeWindow_unlockAndPost(window);
#else
    necApplePresentFrame(pixels, width, height);
#endif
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
        if (!target.read(folder+"/host.bin") || target.platform != current.platform || !checkMidi.load(folder+"/midi.bin")) return "State is incomplete or incompatible";
#if defined(__APPLE__)
        std::string restoredFrom;
        std::ifstream origin(folder + "/original.id");
        if (origin) std::getline(origin,restoredFrom);
        if (!target.relocate(directory,restoredFrom)) return "State belongs to a different game";
        for (const auto& path:target.media) if (!path.empty()) {
            auto prefix=directory+"/media/";
            if(path.rfind(prefix,0)!=0 || path.find('/',prefix.size())!=std::string::npos ||
               path.substr(prefix.size())==".." || path.substr(prefix.size())==".") return "State disk path is invalid";
        }
#endif
        if (target.directory != directory) return "State belongs to a different game";
        if (target.mode!=current.mode || stateHardwareConfig(target.config)!=stateHardwareConfig(current.config)) return "State machine settings do not match; restore the saved settings first";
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
        outputVolume = machineInt(configuration,"output_volume",100,0,100);
        hostSpeed = machineInt(configuration,"host_speed",100,50,200) / 100.0;
        fullSpeed = machineText(configuration,"host_fullspeed","OFF") == "ON";
        requestedAudioRate = machineInt(configuration,"audio_rate",0,0,96000);
        audioBufferMs = machineInt(configuration,"audio_buffer_ms",40,10,200);
        if (machineText(configuration,"midi_enabled","OFF")=="ON") {
            if (!midiSynth.open(machineText(configuration,"midi_soundfont",""),machineInt(configuration,"midi_volume",80,0,100)))
                throw std::runtime_error("MIDI soundfont cannot be loaded; import a valid SF2 or turn MIDI off");
            message("MIDI synthesizer ready");
        }
#if defined(__ANDROID__)
        library = dlopen(platform == 88 ? "libpc88.so" : "libpc98.so", RTLD_NOW | RTLD_LOCAL);
#else
        library = dlopen(necAppleCorePath(platform).c_str(), RTLD_NOW | RTLD_LOCAL);
#endif
        if (!library) throw std::runtime_error(dlerror());
        auto entry = reinterpret_cast<const NecCore* (*)()>(dlsym(library, "nec_core_v2"));
        if (!entry) throw std::runtime_error("Native core entry is missing");
        const NecCore* api=entry();
        if(!api || api->version!=NEC_CORE_ABI || api->size!=sizeof(NecCore) || api->platform!=uint32_t(platform) ||
           !api->debug || (platform==98 && (!(api->capabilities&NEC_CD_ROM) || !api->diskPath)) ||
           ((api->capabilities&NEC_VERIFY_FLOPPY) && !api->diskPath) || (!hardDiskPath.empty() && !(api->capabilities&NEC_HARD_DISK)))
            throw std::runtime_error("Native core API mismatch");
        core=api;
        bool embedded=core->capabilities&NEC_EMBEDDED_DISKS;
        diagnostics.begin();
        message("Starting core...");
        // PC-88 needs both internal disk selections installed before the boot reset.
        if (!core->open(directory.c_str(), embedded ? "" : disk.c_str(), embedded ? "" : secondDisk.c_str(), mode, {video, audio, message, [](uint8_t byte) {
                if (midiSynth.enabled()) { if (!midiReceived) { midiReceived=true; message("MIDI hardware output active"); } midiSynth.write(byte); }
            }, [](const char* text) {
                necLog(NecLogWarning, "NECMobile", text);
                std::lock_guard<std::mutex> lock(statusMutex);
                startupWarning = text;
            }, wantVideo, dosFile})) {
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
            if (platform==98 && machineText(configuration,"startup_cd_rom","") != core->diskPath(2))
                throw std::runtime_error("CD-ROM could not be mounted");
            std::array<std::string, 2> expected{initialFloppyA, initialFloppyB};
            for (int drive = 0; drive < 2; drive++) {
                const char* actual = core->diskPath(drive);
                if (expected[drive] != (actual ? actual : ""))
                    throw std::runtime_error(drive == 0 ? "Floppy A could not be mounted" : "Floppy B could not be mounted");
            }
        }
        message(frameReceived.load() ? "Running" : "Core started; waiting for video");
        {
            std::lock_guard<std::mutex> lock(statusMutex);
            driveMedia = {initialFloppyA, initialFloppyB};
            driveIndices = {firstIndex, secondIndex};
        }
        startState.store(2);
        unsigned lastMouseReads = core->mouseReads ? core->mouseReads() : 0;
        auto advance = [&] {
            input.frame(*core,shortDirections);
            editor.tick();
            diagnostics.frame();
            core->frame();
            editor.tick();
            if (core->mouseReads) {
                unsigned reads=core->mouseReads();
                if (reads!=lastMouseReads) guestMouseActive.store(true);
                lastMouseReads=reads;
            }
        };
        auto next = std::chrono::steady_clock::now();
        auto lastFlush = next;
        while (!stopping.load()) {
            pending.clear();
            {
                std::lock_guard<std::mutex> lock(commandMutex);
                pending.swap(commands);
            }
            for (const auto& command : pending) {
                switch (command.type) {
                case Key:
                    if (!paused.load()) input.key(command.a,command.b != 0);
                    break;
                case Mouse:
                    if (!paused.load() && mouseEnabled) input.mouse(command.a,command.b,command.c);
                    break;
                case Mount: {
                    if (command.a < 0 || command.a > 1 || command.b < 0 || command.b >= 64) {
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
                    } else if (platform == 88 && !command.path.empty() && !core->mount(command.a, previous.c_str(), previousIndex, false)) {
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
                case Resume: if (!stateBroken) paused.store(false); audioRetry = {}; next = std::chrono::steady_clock::now(); message("Running"); break;
                case ReleaseKeys: releaseKeys(); break;
                case ReopenAudio: closeAudio(); audioRetry = {}; audioDisconnected.store(false); break;
                case Speed:
                    closeAudio();
                    audioRetry = {};
                    fullSpeed = command.a == 0;
                    hostSpeed = fullSpeed ? 1.0 : std::clamp(command.a, 50, 200) / 100.0;
                    lastVideo = {};
                    next = std::chrono::steady_clock::now();
                    break;
                case Checkpoint: {
                    std::string result;
                    try {
                        if (stateBroken || command.path.rfind(directory + "/states/",0) != 0 ||
                            command.path.find("..") != std::string::npos || !saveSession(command.path))
                            result = "Checkpoint unavailable";
                    } catch (...) { result = "Checkpoint unavailable"; }
                    if (command.result) command.result->set_value(result);
                    next = std::chrono::steady_clock::now();
                    break;
                }
                case SaveState: case LoadState: {
                    std::string result;
                    try {
                        releaseKeys(); closeAudio(); audioRetry={};
                        if (stateBroken) result="State recovery failed; restart the game";
                        else if (!paused.load()) result="Pause the game before using a state slot";
                        else if (command.path.compare(0,directory.size()+8,directory+"/states/")!=0 || command.path.find("..")!=std::string::npos) result="Invalid state slot path";
                        else if (command.type==SaveState) { if (!saveSession(command.path)) result="State save failed; previous slot preserved"; }
                        else {
                            editor.invalidate();
                            result=restoreSession(command.path);
                            lastMouseReads = core->mouseReads ? core->mouseReads() : 0;
                            guestMouseActive.store(false);
                        }
                    } catch (const std::exception&) { result="State operation failed"; }
                    if (command.result) command.result->set_value(result);
                    message(result.empty() ? (command.type==SaveState ? "State saved" : "State loaded") : result.c_str());
                    next=std::chrono::steady_clock::now(); break;
                }
                case Inspect: {
                    if (command.a==1 && (!paused.load() || stateBroken)) {
                        command.result->set_value("Step unavailable");
                        break;
                    }
                    if (command.a==1) { lastVideo={}; advance(); }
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
#if defined(__ANDROID__)
std::string string(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* text = env->GetStringUTFChars(value, nullptr);
    std::string copy = text ? text : "";
    if (text) env->ReleaseStringUTFChars(value, text);
    return copy;
}
#endif
}

#if defined(__ANDROID__)
extern "C" JNIEXPORT jboolean JNICALL Java_org_necmobile_Native_start(JNIEnv* env, jclass, jint platform, jstring dir, jstring disk, jstring secondDisk, jint mode, jint firstIndex, jint secondIndex, jboolean mouseEnabled) {
    if (worker.joinable()) return false;
    stopping.store(false); paused.store(true); frameReceived.store(false); guestMouseActive.store(false);
    workerRunning.store(true);
    { std::lock_guard<std::mutex> lock(commandMutex); commands.clear(); }
    { std::lock_guard<std::mutex> lock(statusMutex); driveMedia = {}; driveIndices = {}; startupWarning.clear(); startupError.clear(); machineInfo.clear(); }
    startState.store(1);
    worker = std::thread(run, platform, string(env, dir), string(env, disk), string(env, secondDisk), mode, firstIndex, secondIndex, mouseEnabled != 0);
    return true;
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_surface(JNIEnv* env, jclass, jobject surface) {
    std::lock_guard<std::mutex> lock(windowMutex);
    if (window) ANativeWindow_release(window);
    window = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    videoWidth = videoHeight = 0;
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_key(JNIEnv*, jclass, jint key, jboolean down) { enqueue({Key, key, down}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_mouse(JNIEnv*, jclass, jint x, jint y, jint buttons) { enqueue({Mouse, x, y, buttons}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_pause(JNIEnv*, jclass, jboolean value) { enqueue({value ? Pause : Resume}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_flush(JNIEnv*, jclass) { enqueue({Flush}); }
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_audioChanged(JNIEnv*, jclass) { enqueue({ReopenAudio}); }
extern "C" JNIEXPORT jboolean JNICALL Java_org_necmobile_Native_checkSoundFont(JNIEnv* env,jclass,jstring path) {
    try { return MidiSynth::validate(string(env,path)); } catch (...) { return false; }
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_state(JNIEnv* env,jclass,jstring folder,jboolean load) {
    auto result=std::make_shared<std::promise<std::string>>(); auto future=result->get_future();
    { std::lock_guard<std::mutex> lock(commandMutex);
      if (!workerRunning.load() || stopping.load()) return env->NewStringUTF("Game session has stopped");
      commands.push_back({load ? LoadState : SaveState,0,0,0,string(env,folder),result}); }
    wake.notify_one();
    return env->NewStringUTF(future.get().c_str());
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
extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_videoGeometry(JNIEnv*, jclass) { return videoGeometry.load(); }
extern "C" JNIEXPORT jint JNICALL Java_org_necmobile_Native_audioDevice(JNIEnv*, jclass) { return outputDevice.load(); }
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_audioInfo(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(statusMutex);
    return env->NewStringUTF(audioInfo.c_str());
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
#else
namespace NecEngine {
bool start(int platform, const std::string& directory, const std::string& disk, const std::string& second,
           int mode, int firstIndex, int secondIndex, bool mouseEnabled) {
    if (worker.joinable()) return false;
    stopping.store(false); paused.store(true); frameReceived.store(false); guestMouseActive.store(false);
    videoGeometry.store(0); midiReceived = midiAudible = false; workerRunning.store(true);
    { std::lock_guard<std::mutex> lock(commandMutex); commands.clear(); }
    { std::lock_guard<std::mutex> lock(statusMutex); driveMedia = {}; driveIndices = {}; startupWarning.clear(); startupError.clear(); machineInfo.clear(); }
    startState.store(1);
    worker = std::thread(run, platform, directory, disk, second, mode, firstIndex, secondIndex, mouseEnabled);
    return true;
}
void stop() { stopping.store(true); wake.notify_all(); if (worker.joinable()) worker.join(); }
void pause(bool value) { enqueue({value ? Pause : Resume}); }
void key(int code, bool down) { enqueue({Key, code, down}); }
void mouse(int x, int y, int buttons) { enqueue({Mouse, x, y, buttons}); }
void releaseKeys() { enqueue({ReleaseKeys}); }
void reset() { enqueue({Reset}); }
void flush() { enqueue({Flush}); }
void audioChanged() { enqueue({ReopenAudio}); }
void speed(int percent) { enqueue({Speed, percent}); }
std::string request(Command command) {
    command.result = std::make_shared<std::promise<std::string>>(); auto result = command.result->get_future();
    { std::lock_guard<std::mutex> lock(commandMutex);
      if (!workerRunning.load() || stopping.load()) return "Game session has stopped";
      commands.push_back(std::move(command)); }
    wake.notify_one();
    try { return result.get(); } catch (const std::future_error&) { return "Game session has stopped"; }
}
std::string mount(int drive, const std::string& path, int index) { return request({Mount, drive, index, 0, path}); }
std::string state(const std::string& path, bool load) { return request({load ? LoadState : SaveState, 0, 0, 0, path}); }
std::string checkpoint(const std::string& path) { return request({Checkpoint,0,0,0,path}); }
std::string memory(int action, std::vector<int64_t> numbers) {
    return request({MemoryEdit,action,0,0,{},nullptr,std::move(numbers)});
}
void cancelSearch(bool cancel) { MemoryEditor::cancelSearch(cancel); }
std::string debug(int action,uint32_t address,int bank) {
    return request({Inspect,action,int(address),bank});
}
std::string dosTrace() {
    const auto report=debug(0,0,-1);
    auto at=report.rfind('\f');
    return at==std::string::npos ? std::string() : report.substr(at+1);
}
std::string statusText() { std::lock_guard<std::mutex> lock(statusMutex); return status; }
std::string errorText() { std::lock_guard<std::mutex> lock(statusMutex); return startupError; }
std::string machineText() { std::lock_guard<std::mutex> lock(statusMutex); return machineInfo; }
std::string audioText() { std::lock_guard<std::mutex> lock(statusMutex); return audioInfo; }
std::string takeWarning() { std::lock_guard<std::mutex> lock(statusMutex); auto result = startupWarning; startupWarning.clear(); return result; }
std::string disk(int drive) { std::lock_guard<std::mutex> lock(statusMutex); return drive >= 0 && drive < 2 ? driveMedia[drive] : ""; }
int diskIndex(int drive) { std::lock_guard<std::mutex> lock(statusMutex); return drive >= 0 && drive < 2 ? driveIndices[drive] : 0; }
int startup() { return startState.load(); }
bool running() { return workerRunning.load(); }
uint32_t geometry() { return videoGeometry.load(); }
bool mouseActive() { return guestMouseActive.load(); }
bool validSoundFont(const std::string& path) { try { return MidiSynth::validate(path); } catch (...) { return false; } }
}
#endif
