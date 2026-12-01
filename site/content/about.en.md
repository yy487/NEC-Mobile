## The project

NEC Mobile combines the M88 PC-88 core and the NP2kai PC-98 core in an Android application, with a shared workflow for touch controls, game management, and session recovery.

The current release targets ARM64 devices running Android 8.0 or later. Games run offline and game files are supplied by the player.

## Cores and components

| Component | Purpose |
| --- | --- |
| M88 | PC-88 machine, CPU, floppy, and sound emulation |
| NP2kai | PC-98 machine and peripheral emulation |
| TinySoundFont | SF2 MIDI synthesis |
| FatFs / FreeDOS(98) | DOS disk preparation and the default startup environment |

Original authors and modification notices are retained in the [source and license index](https://github.com/yy487/NEC-Mobile/blob/main/LICENSE.md).

## Licenses and resources

Original NEC Mobile code uses GPL version 2. Components keep their own licenses. The original BIOS and N88-BASIC in a `builtin-bios` APK are separate runtime resources owned by their original rightsholders; the app's GPL license does not cover the ROM. Provenance is included in the package.

## Community

The [GitHub repository](https://github.com/yy487/NEC-Mobile) contains source code and releases. Use [Issues](https://github.com/yy487/NEC-Mobile/issues) for bug reports, compatibility records, and feature suggestions. Include the app version, device, media format, and steps to reproduce.
