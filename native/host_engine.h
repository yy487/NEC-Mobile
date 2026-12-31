#pragma once
#include <string>
#include <cstdint>
#include <vector>

namespace NecEngine {
bool start(int platform, const std::string& directory, const std::string& disk, const std::string& secondDisk,
           int mode, int firstIndex, int secondIndex, bool mouseEnabled);
void stop();
void pause(bool value);
void key(int code, bool down);
void mouse(int x, int y, int buttons);
void releaseKeys();
void reset();
void flush();
void audioChanged();
void speed(int percent);
std::string mount(int drive, const std::string& path, int index);
std::string state(const std::string& directory, bool load);
std::string checkpoint(const std::string& path);
std::string memory(int action, std::vector<int64_t> numbers);
void cancelSearch(bool cancel);
std::string debug(int action, uint32_t address, int bank);
std::string dosTrace();
std::string statusText();
std::string errorText();
std::string machineText();
std::string audioText();
std::string takeWarning();
std::string disk(int drive);
int diskIndex(int drive);
int startup();
bool running();
uint32_t geometry();
bool mouseActive();
bool validSoundFont(const std::string& path);
}
