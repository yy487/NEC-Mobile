#pragma once
#include "machine_config.h"
#include "midi_synth.h"
#include <atomic>
#include <jni.h>

namespace output {
void configure(const MachineConfig& settings, double speed, bool unlimited, MidiSynth& synth,
               const std::atomic<bool>& paused, const std::atomic<bool>& stopping, void (*report)(const char*));
void closeAudio();
void setSpeed(double scale,bool unlimited);
void setCrt(int mode);
jintArray pixels(JNIEnv* env);
void audio(const int16_t* samples,size_t frames,unsigned rate);
std::string audioInfo();
int device();
void surface(JNIEnv*,jobject);
unsigned geometry();
bool received();
bool wantVideo(unsigned width,unsigned height);
void video(const uint32_t*,unsigned width,unsigned height);
}
