#pragma once
// POSIX compatibility used by NP2kai's SDL libretro file adapter on MSVC.
#include <io.h>
#include <direct.h>
#include <sys/stat.h>
#ifndef S_ISDIR
#define S_ISDIR(mode) (((mode) & _S_IFMT) == _S_IFDIR)
#endif
