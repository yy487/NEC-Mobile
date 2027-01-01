# NEC Mobile

[简体中文](README.md) | **English** | [日本語](README.ja.md)

[Website](https://yy487.github.io/NEC-Mobile/en/) · [Documentation](https://yy487.github.io/NEC-Mobile/en/docs/) · [Downloads](https://yy487.github.io/NEC-Mobile/en/download/)

Play PC-88 and PC-98 games on Android. NEC Mobile brings the M88 PC-88 core and the NP2kai PC-98 core into one app, with separate game libraries, resources, and machine settings for each platform.

**v1.5 stable release** (versionCode 34), for **ARM64 devices running Android 8.0 or later**.

This release supports PC-98 boot disks with CUE/BIN CDs, a Debug panel, external mouse capture, CRT filters and NECZ disk compression. It also fixes update notifications. Install over your current copy to keep games and saves.

- [Download the Android 1.5 APK with bundled BIOS](https://github.com/yy487/NEC-Mobile/releases/download/v1.5/NEC-Mobile-1.5-builtin-bios-arm64.apk)
- [Latest release](https://github.com/yy487/NEC-Mobile/releases/latest) · [Changelog](CHANGELOG.md)

## Features

- Import multiple disk images, folders, or ZIPs, and browse a compact library with covers, play time, name search, and media filters.
- Swap and eject floppy disks during play, including multiple disks embedded in a PC-88 D88 file.
- Relative touchpad mouse, on-screen keyboard, physical keyboard input, and automatic screen rotation.
- Per-game machine, CPU, memory, sound board, and mixer settings.
- Six manual save-state slots per game, plus separate quick-save and automatic session slots.
- SF2 MIDI synthesis and audio recovery after backgrounding or output-device changes.
- A dark-green Compose / Material 3 interface with platform switching, a recent-game card, game management, and launch-media sheets.
- Open **设置 → 最近更新** for release notes, the installed and published versions, and the last check time. Only stable releases with an ARM64 APK trigger an update. Manual checks bypass the 12-hour cache. In-app indicators work without Android notification permission.
- An independent automatic session slot, speed and aspect controls, and phone audio settings.
- Import PC-98 DOS folders into private HDI disks and use ANEX86, FREECG98, or NP2 BMP fonts. The bundled-BIOS APK also provides N88-BASIC.

## Why choose NEC Mobile

- **Controls designed for phones.** Slide to move the virtual mouse and tap to click, or hold a swipe direction for continuous key input. The radial tool ball includes Esc, Enter, Space, quick save, and quick load.
- **A complete setup for each game.** Separate PC-88 and PC-98 libraries keep disk sets, boot options, machine settings, fonts, covers, and memory-edit tables with each game.
- **Pause and continue later.** Backgrounding and normal exit save an automatic session. Resume it or start fresh next time. Six manual slots and a separate quick slot use streaming compression.
- **Less startup preparation.** Import disk sets, folders, or ZIPs. Turn a PC-98 DOS folder into a private writable HDI, then swap or eject disks and create save disks during play.
- **Translation resources and value editing in one place.** Identify BMP fonts by their contents, repair misdecoded disk names, and search, filter, edit, or lock integer and BCD values.

## Comparison with common PC-98 setups

The PC-98 core is based on NP2kai. NEC Mobile combines it with M88 and builds its Android workflow around touch controls, game management, and session recovery.

| Setup | Main focus | NEC Mobile's approach on phones |
| --- | --- | --- |
| NP21/W | PC-98 emulation on Windows with detailed machine and peripheral options | A native Android interface keeps machine settings, disks, and resources per game, with touchpad mouse and swipe-key controls |
| RetroArch + NP2kai | A cross-platform, multi-core frontend with states, rewind, disk control, and layered configuration | One game-management workflow handles PC-88/PC-98 imports, fonts, boot environments, control presets, automatic sessions, and value editing |
| DOSBox-X | A cross-platform environment for DOS, older Windows software, and PC-98, with configuration and debugging tools | A phone-focused PC-88/PC-98 workflow adds DOS-folder-to-HDI import, a dedicated quick slot, background recovery, and mobile audio routing |

References: [NP21/W](https://simk98.github.io/np21w/) · [NP2kai core features](https://docs.libretro.com/library/neko_project_ii_kai/) · [RetroArch overrides](https://docs.libretro.com/guides/overrides/) · [DOSBox-X](https://github.com/joncampbell123/dosbox-x)

## Getting started

Menu labels below match the app's Chinese interface.

1. Install the APK and use the top **PC-88 / PC-98** selector. The app remembers the last platform.
2. The app prepares default boot firmware and fonts. The bundled-BIOS APK also prepares N88-BASIC. Import game-specific firmware through **设置 → 系统 ROM / 字库**, or include it in the game's folder or ZIP.
3. In **添加游戏**, use **选文件** for disk images or ZIPs and **选文件夹** for a game directory. Select a game's loose disks together. Enable **导入前修改游戏名** before picking a source to enter your own title.
4. Tap Play to start or resume a game. Tap its title and open **磁盘** to configure the boot drive, floppy A, floppy B and the hard disk.

In v1.3, **进度** shows session previews and save slots. Open **管理** to add missing disks, restore a game backup or review storage. Tap a title to see the overview, media, settings and files for that game.

Import a complete PC-98 disk set together. The app can prepare a separate writable HDI when the startup files and dependencies are known. It can unpack the verified ten-disk edition of *Tokyo Twilight Busters*. Other installers may need manual installation. Keep the original drive layout for custom boot disks. The [guide](https://yy487.github.io/NEC-Mobile/en/docs/) covers installation and diagnostics.

Rewind is optional and uses up to six checkpoints about ten seconds apart. Loading a state leaves disk writes intact. Stop the game and use **资料 → 备份完整游戏** to save its disks, states and settings to a private `.necsave` file.

| Platform | Accepted disk formats |
| --- | --- |
| PC-88 | D88, 88D, with up to 64 embedded disks per file |
| PC-98 floppy | D88, 88D, D98, 98D, FDI, NFD (R0/R1), XDF, HDM |
| PC-98 hard disk | HDI, NHD, HDD, THD, loaded through the boot configuration |

Game details let you rename a game, adjust the machine and audio, export disks or remove the game. For a cover, use a PNG, JPEG, or WebP image named `cover`, `folder`, `front`, or `title`. You can also capture the current game screen through **菜单 → 截图 / 相册 / 画面 → 将当前画面设为封面**.

## PC-98 CD-ROM and Debug

Import a folder or ZIP containing a boot floppy or hard disk, the CUE sheet, all referenced BIN files and any matching font. You can also select the disk, CUE and BIN files together. The read-only drive supports a data track followed by audio tracks, multiple BINARY files, INDEX 00/01 and PREGAP. Paths are relative to the sheet and matched without regard to case. Automatic setup checks the DOS system and CD drivers. Some games boot from a prepared USER disk. Select the disc in **磁盘 → 启动环境与盘位 → 光驱** and restart. Saves retain their own disc selection.

Open **菜单 → Debug · 运行调试** to pause, step a frame, observe live registers and media counters, view RAM, or examine recent events and DOS calls. A copied report includes disk names and guest paths. RAM is excluded. Review it before sharing.

## Controls

Under **设置 → 外观**, switch between the classic list and a computer desktop, or assign keys and actions to the eight positions of the tool ball. Hold the ball during play to set a game-specific layout. Double-click a desktop shortcut to start or resume a game. The offline hardware exhibit lets you rotate a PC-9801VM2 or PC-8801mkIISR Model 30 and operate its drives, power switch, and keyboard.

In **存储清理**, select individual files or save slots to clean or compress. The open window updates the list and shows how much space was freed.

Tap the translucent floating button to expand or collapse the shortcuts. Drag it to either edge. Portrait and landscape positions are saved separately. The radial panel provides Esc, Enter, Space, quick save, quick load, keyboard, input mode, and menu. Back closes the expanded panel.

Choose automatic configuration, virtual mouse, or swipe keys through **菜单 → 操作方式 / 鼠标**. Automatic configuration uses an applied preset, then the previous control mode, with swipe keys as the initial default. Complete guest mouse transactions offer a **试用鼠标** suggestion. Tap it to select and remember mouse mode for this game. Tap the in-game control-mode button to switch, or hold it to open settings. A pending switch takes effect when the current touch ends.

In mouse mode, click the game with an external mouse to capture the pointer. The first click only captures it. Use the middle button, Back, or Ctrl+H to release. Opening the tool ball, pausing, or leaving the app also releases the pointer.

Use **菜单 → 截图 / 相册 / 画面 → CRT 滤镜** to compare Original, Soft, and Classic on the same paused frame. Soft keeps text readable with light scanlines. Classic adds stronger scanlines and a fine phosphor mask. The selection defaults to Original and is remembered per game. Screenshots and save previews use the original pixels.

**操作预设** provides keypad or arrow controls with Enter/Space, a mouse touchpad, and text-command input. Recognized titles offer a preset suggestion for confirmation and association with the imported game.

| Action | Result |
| --- | --- |
| Slide in virtual mouse mode | Move the game cursor relatively |
| Tap with one finger | Left-click at the cursor's current position |
| Tap with two fingers | Right-click |
| Hold for about 350 ms, then slide | Drag with the left button held |
| Use the bottom-left mouse buttons | Click or hold a button while sliding with another finger |
| Tap 确认 / 空格 / 键盘 | Send Enter, send Space, or open the on-screen keyboard |

In swipe-key mode, each up/down/left/right gesture first sends one keypad 2/4/6/8 or arrow key. Keep touching for 420 ms to hold the direction, lift to release, or swipe in another direction to turn. A one-finger tap sends the selected Enter or Space key, and a two-finger tap sends the other confirmation key. The expanded tool ball has a central close button surrounded by Enter, Esc, Space, quick save, quick load, keyboard, control mode, and menu. Choose automatic rotation, landscape, or portrait through **菜单 → 屏幕方向**.

The game pauses when the app moves to the background or loses audio focus. It resumes in the foreground once audio focus is available and manual pause is off. After headphones disconnect, select **继续运行** from the menu. To restart audio output manually, use **菜单 → 更多设置 → 恢复声音输出**.

## Changing disks during play

1. When the game requests another disk, open **菜单 → 更换 / 取出磁盘**.
2. Select floppy drive A or B as requested by the game, or use a tool-ball shortcut assigned to that drive.
3. Select the requested disk, return to the game, and follow its prompt.

The list contains floppy disks imported for that game. For a D88 file containing several disks, choose by internal disk title or number. Use **装入磁盘** for an empty drive and **取出当前盘** to eject a disk. Disk changes take effect in the current session. Hard-disk images are selected through the boot configuration.

## Saves and progress

Open **菜单 → 即时存档 / 读档** to manage six manual slots, the quick slot, and the automatic session slot. You can load an existing state after starting the game again.

Manual, quick, and automatic states use fast streaming compression. Older states remain readable and are compressed after a successful load. After exiting the game, open **存储清理 → 即时存档 → 深度压缩已有存档** to compact existing snapshots and see the space saved. Each snapshot can have its own note.

A save state contains the CPU, memory, device state, mounted disk selection, and MIDI channels. Loading a state combines the restored machine state with the disks' current contents. The game's own save function writes progress to the disk copies.

Loading a state restores its disk selection. A different machine or hard-disk environment triggers a player-process restart with the saved configuration. Earlier managed system-disk instances remain available, and disk removal checks save-state references.

To keep in-game saves, export the relevant disk through **管理 → 管理磁盘文件 → 导出磁盘副本**. Removing a game or uninstalling the app deletes its app-managed disks and save states.

Use **快存** and **快读** on the tool ball to overwrite or load the game's independent quick slot directly.

Open **数值修改器** from the in-game menu to pause and search game RAM. Play until a value changes, then narrow the results by its new value, increase, decrease, change, or no change. The editor supports 8/16/32-bit signed and unsigned integers, packed BCD, ranges, exact changes, writes, undo, and value locks. Named entries and manually entered addresses are saved per game; PC-88 expansion banks remain separate. Loading a state, resetting, or restarting stops locks. Search snapshots stay in memory, while edited values may be included in in-game saves.

Backgrounding and normal exit automatically save the session. The next **启动** asks whether to resume or restart. Resume restores the machine and mounted media, while restart boots with the default media.

Cards show accumulated foreground running time. Pauses, menus, state operations, and background time are excluded. The in-game menu also shows the current session's duration. Existing games begin accumulating time after this update.

Open **存储清理** to view disk, state, resource, template, and temporary-file usage. Successful DOS-to-HDI imports remove their staged source files, and overwriting a state reclaims its old snapshot. The cleanup action removes historical import copies, abandoned imports, and unreferenced snapshots.

## Machine, sound, and MIDI settings

Open **游戏管理 → 完整机器设置** from the game card. Changes take effect the next time you start the game.

- **PC-88** offers N88-V1(S), N88-V1(H), N88-V2, N, N80, and N80-V2 modes, 4/8 MHz operation, expansion memory, OPN/OPNA, and FM, SSG, ADPCM, and rhythm levels.
- **PC-98** offers VX/VM/PC-286 models, CPU/FPU profiles, memory settings, and sound boards such as the 86, 26K, 118, and SB16 with board combinations. Mixer controls cover FM, SSG, ADPCM, PCM, rhythm, and BEEP.

PC-88 also offers main/sub CPU ratios, sub CPU scheduling, CPU/floppy waits, DIP switches, PCG, and display timing. PC-98 adds sound BIOS, GDC, scanline, palette, and LCD settings.

Speed settings are 50%, 100%, 150%, and 200%; audio pitch follows speed. Full-speed mode is muted. Aspect settings include 4:3, native pixels, fill, and integer scaling. Small screens fall back to proportional downscaling. Orientation is saved per game.

**设置 → 手机音频输出** sets the shared output rate and buffer for subsequent launches. **更多设置 → 实际音频输出** in the player shows the active route and actual AAudio parameters. Core PCM is resampled to the output rate.

Select or import PC-98 fonts through **游戏管理 → 字库设置 · BMP / ROM**. ANEX86, FREECG98 and NP2 uncompressed 2048×2048 1-bit BMP fonts and FONT.ROM are supported. BMP fonts are identified by their contents, so companion files in folders and ZIPs keep their original names. Imports are selected for the next launch. Priority is manual choice, game package, global import, then bundled font. The app prepares a runtime copy and preserves the original. The last-start information shows the format accepted by the core.

Companion BMP fonts can use extended Shift_JIS codes and full-width punctuation in half-width banks. The core adapts recognized font conversion routines automatically, without changing disk images.

If Japanese disk names were decoded as GBK during extraction, **游戏管理 → 修复磁盘名称编码** previews their recovery from Shift_JIS bytes. It updates display labels without reimporting the disks.

### MIDI

1. The app includes TimGM6mb and prepares it the first time a game uses MIDI. To use different instruments, import your own SF2 under **设置 → MIDI 音色库** (up to 64 MB per file).
2. Enable MIDI in that game's **音源设置**.
3. Start the game and select MIDI music in its own settings.

TinySoundFont synthesizes General MIDI music using the selected SF2. PC-98 uses MPU-98 at E0D0/E0D2 with IRQ 6 by default. PC-88 uses the C2/C3 serial interface. The bundled soundfont provides 128 General MIDI instruments and eight drum kits.

## PC-98 DOS folders

In the PC-98 library, use **添加游戏 → 选文件夹** for a DOS directory or **选文件** for a DOS ZIP. If the source also contains disk images, select **建立 DOS 游戏硬盘**. The default template uses FreeDOS(98). Confirm the BAT/EXE/COM entry and create the disk. The working directory, drive letter, initialization commands, and alternative templates are available in advanced startup settings.

Each game gets a private writable HDI. Names must follow DOS 8.3 rules in code page 932. Incompatible names, collisions, or insufficient space stop the import. PC-98 FAT12/FAT16 templates support IO.SYS, MSDOS.SYS and COMMAND.COM, or the FreeDOS KERNEL.SYS and COMMAND.COM pair. Export the game HDI through disk management to back up its in-game saves.

The app creates a writable system copy for each game. Import your own PC-98 HDI template for games that require a particular commercial DOS version.

### Startup environments and save disks

PC-98 imports inspect boot records and DOS files. A clear missing-DOS layout with an identifiable entry gets a generated system disk. Games with their own boot environment use their supplied disks.

When a clear launch script depends on programs on other disks and the complete DOS data set can be merged safely, the app builds a private game hard disk while retaining the original images. Boot-media management always shows system selection and preparation; source, entry, and memory-driver options remain in advanced settings. Choose a fresh restart to re-evaluate older automatic startup records.

Open **游戏管理 → 启动环境与盘位** for automatic preparation or FreeDOS(98). For multiple entries, choose the data disk, enter the program path inside it and tap **准备启动环境**. Local builds can include supplied MS-DOS 2.1, 3.3D, 5.0A and 6.2 disks and the DOS 6.2 HIMEM / EMM386 drivers.

Use **管理磁盘文件 → 添加内置磁盘** to create a writable 1.2 MB FAT12 save disk or a DOS maintenance disk. The in-game disk picker can also create save disks and mount them in either floppy drive. Created disks stay in the game's disk list for reuse and export. Boot the FreeDOS maintenance disk in floppy A to use commands such as DIR, COPY, TYPE and SYS.

## Runtime resources

The APK includes the emulator cores and runtime libraries. Phones require Android 8.0 or later on ARM64.

| Resource | Current availability |
| --- | --- |
| Game disks, complete DOS folders, and game-specific drivers | Supplied by the player, including launch scripts and resident programs |
| PC-88 BASIC, floppy, character, and kanji ROMs | Bundled for the six supported BASIC modes |
| PC-98 compatible BIOS, standard font, and default sound BIOS | Supplied by the core and APK for the default configuration |
| Original PC-98 system BIOS and N88-BASIC | Included and prepared automatically in this release's `builtin-bios` APK; choose a fresh restart after upgrading to use the new ROM |
| DOS system | Bundled FreeDOS(98), with support for importing alternative PC-98 HDI templates |
| MIDI soundfont | TimGM6mb is included and used automatically. Custom SF2 files are optional |
| Fonts for translations or custom character mappings | Supplied with the game; standard fonts are bundled |
| Other sound BIOS, PC-88 dictionary, or expansion ROMs | Needed only by software or configurations that use them |
| OPNA rhythm samples, `2608_*.WAV` | The APK bundles all six samples and supports lowercase imported names and RYM/RIM aliases |

## Building

The Windows build requires **Python 3.11+, Node.js 22+, JDK 17+, and CMake 3.22+**. Run the following commands from the project root, replacing the placeholders with local paths.

```powershell
node scripts/download.mjs
python -X utf8 scripts/extract.py
python -X utf8 scripts/build.py --jdk '<JDK_PATH>' --cmake '<CMAKE_EXE>'
```

The build uses Gradle Wrapper 9.1.0, AGP 9.0.0, Kotlin/Compose compiler 2.2.10, API 36 Extension 19, and NDK r28c. The scripts install SDK/NDK files in `.cache/` and use Gradle to compile the Kotlin UI and four native libraries. Output goes to `release/`. Versions are defined in `version.properties`.

Restore the original `.cache/signing/development.jks` for an upgrade. For a new project, create your own RSA keystore at that path with alias `necmobile` and development password `android`. Private keys are excluded from source archives.

The default build includes FreeDOS(98). To package your own MS-DOS resources locally, run `scripts/build.py --bundle-dos --dos-assets <asset-directory>` with the DOS files in its `dos/` subdirectory. The [Chinese build guide](README.md) lists the supported asset names.

To bundle an original PC-98 BIOS locally, place `bios.rom` under `firmware/pc98/` in an asset directory and run `scripts/build.py --bundle-bios --bios-assets <asset-directory>`. The `builtin-bios` APK prepares BIOS and N88-BASIC automatically. Choose a fresh restart when replacing a ROM used by an older session.

### Source archive

```powershell
python -X utf8 scripts/package_sources.py
```

## Code layout

The library and settings use Kotlin with Compose / Material 3; business logic and the player use Java 17. The emulation host uses C/C++, JNI, ANativeWindow, and AAudio. DOS disk writing uses FatFs.

| Directory | Contents |
| --- | --- |
| `app/` | Game library, player interface, input, and settings |
| `native/` | Emulation thread, video, audio, MIDI, and core adapters |
| `third_party/` | M88, NP2kai, TinySoundFont, and FatFs sources |
| `scripts/` | Dependency downloads, source adaptations, builds, and packaging |
| `tests/` | Java, native, and Android feature checks |
| `release/` | APK and source archives |

## Credits and licenses

- The PC-88 core is based on M88 by cisc. [M88](https://github.com/rururutan/m88)
- The PC-98 core is based on NP2kai. [NP2kai](https://github.com/libretro/NP2kai)
- MIDI synthesis uses TinySoundFont v0.9 under the MIT license. [TinySoundFont](https://github.com/schellingb/TinySoundFont)

The original NEC Mobile code uses GPL version 2. The license index lists third-party terms and the linking exception. [License index](LICENSE.md) · [FreeDOS(98) source](third_party/freedos98/README.md)
