# Use NP2kai's libretro frontend so the local necmobile_* hooks stay intact.
# Keep the source tree unchanged. The two upstream lists below are also used
# by the Android port; glob patterns are relative to the vendored source.
set(np "${CMAKE_CURRENT_SOURCE_DIR}/../third_party/np2kai-source")
set(retro "${np}/sdl/libretro")
set(common "${retro}/libretro-common")
file(STRINGS "${np}/sdl/Makefile.common" feature_lines REGEX "^NP2(1)?DEFINE :=")
string(REGEX MATCHALL "-D[A-Za-z0-9_=]+" np_features "${feature_lines}")
if(NOT "-DCPUCORE_IA32" IN_LIST np_features)
    message(FATAL_ERROR "Missing NP21 feature list")
endif()

set(np_sources)
foreach(dir bios cbus codecnv common diskimage diskimage/fd embed embed/menu embed/menubase
        fdd font io io/pci lio mem sdl sound/getsnd sound/mame sound/vermouth trap vram wab
        i386c i386c/ia32 i386c/ia32/instructions i386c/ia32/instructions/fpu/softfloat
        i386c/ia32/instructions/fpu/softfloat3 i386c/ia32/instructions/mmx
        i386c/ia32/instructions/sse i386c/ia32/instructions/sse2 i386c/ia32/instructions/sse3
        i386c/ia32/instructions/ssse3 i386c/ia32/instructions/sse4 i386c/ia32/instructions/sse4a)
    file(GLOB sources "${np}/${dir}/*.c")
    list(APPEND np_sources ${sources})
endforeach()
file(GLOB fm_sources "${np}/sound/fmgen/*.cpp" "${np}/sound/mamebsd/*.cpp")
set(extra calendar keystat nevent pccore statsave timing debugsnapshot debugsub386 np2_thread np2_tickcount
    diskimage/cd/cdd_ccd diskimage/cd/cdd_cue diskimage/cd/cdd_iso diskimage/cd/cdd_mds diskimage/cd/cdd_nrg
    generic/cmjasts generic/cmndraw generic/cmver generic/dipswbmp generic/hostdrvs generic/hostdrv
    generic/keydisp generic/memdbg32 generic/np2info generic/softkbd generic/unasm
    i386c/ia32/instructions/fpu/fpdummy i386c/ia32/instructions/fpu/fpemul_dosbox
    i386c/ia32/instructions/fpu/fpemul_dosbox2 i386c/ia32/instructions/fpu/fpemul_softfloat
    sdl/libretro/libretro sdl/libretro/rsemaphore)
foreach(name adpcmc adpcmg beepc beepg cs4231c cs4231g ct1741c ct1741g fmboard opl3 oplgenc oplgeng
        opngenc opngeng opna opntimer pcm86c pcm86g pcmmix psggenc psggeng rhythmc s98 sndcsec
        sound soundrom tms3631c tms3631g)
    list(APPEND extra sound/${name})
endforeach()
foreach(name IN LISTS extra)
    list(APPEND np_sources "${np}/${name}.c")
endforeach()
file(READ "${np}/sdl/Makefile.libretro" common_make)
string(REGEX REPLACE "#[^\n]*" "" common_make "${common_make}")
string(REGEX MATCHALL "libretro-common/[a-z0-9_/-]+[.]c" common_files "${common_make}")
foreach(item IN LISTS common_files)
    if(item AND NOT item MATCHES "nbio_linux|implementation_uwp")
        list(APPEND np_sources "${retro}/${item}")
    endif()
endforeach()
list(REMOVE_DUPLICATES np_sources)
add_library(np2kai SHARED ${np_sources} ${fm_sources}
    "${np}/i386c/ia32/instructions/fpu/fpemul_softfloat3.cpp")
target_compile_definitions(np2kai PRIVATE ${np_features} __LIBRETRO__ LR_VS2017 NST_NO_ZLIB
    SUPPORT_NP2_THREAD SUPPORT_NP2_TICKCOUNT _CRT_SECURE_NO_WARNINGS _CRT_NONSTDC_NO_WARNINGS
    NP2KAI_GIT_TAG="NEC-Mobile" NP2KAI_GIT_HASH="windows")
target_compile_options(np2kai PRIVATE /source-charset:utf-8 /MP3 /wd4819)
target_include_directories(np2kai PRIVATE "${retro}" "${common}/include" "${np}" native/compat)
foreach(dir cbus common diskimage diskimage/cd diskimage/fd embed embed/menu embed/menubase fdd font
        generic io mem sound sound/vermouth sound/mame sound/fmgen trap vram wab sdl i386c i386c/ia32
        i386c/ia32/instructions i386c/ia32/instructions/fpu i386c/ia32/instructions/fpu/softfloat
        i386c/ia32/instructions/mmx i386c/ia32/instructions/sse)
    target_include_directories(np2kai PRIVATE "${np}/${dir}")
endforeach()
foreach(dir array audio audio/conversion compat dynamic encodings features file formats gfx gfx/math
        gfx/scaler glsm glsym glsym/switch libchdr lists math net queues rthreads streams string utils vfs vulkan)
    target_include_directories(np2kai PRIVATE "${common}/include/${dir}")
endforeach()
target_link_libraries(np2kai PRIVATE winmm ws2_32 shlwapi psapi iphlpapi userenv)
