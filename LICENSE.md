# Licenses and copyright notices

The original NEC Mobile Android application, integration code, and build scripts are licensed under the GNU General Public License, version 2 only (GPL-2.0-only). [GPL version 2](COPYING)

As an additional permission, the copyright holders of that code permit linking it with M88, FMGEN, AndroidX, and the Kotlin runtime used by this project and distributing the resulting application. GPL version 2 applies to the original NEC Mobile code. The linked components remain subject to their own license terms. If you modify the NEC Mobile code, you may extend this exception to your version or remove it.

The original copyright notices and licensing terms of the components below accompany the source and application.

| Component | Copyright and terms | Original notices |
| --- | --- | --- |
| M88 PC-88 core | Copyright (C) cisc 1998, 2003. Original M88 terms, with BSD terms for additions identified by the upstream fork | [M88 original notice](app/src/main/assets/licenses/M88-original-readme.txt), [fork notice](third_party/m88/README.md) |
| FMGEN | Copyright (C) cisc 1998, 2003. Original FMGEN terms | [FMGEN notice](app/src/main/assets/licenses/M88-FMGEN-readme.txt) |
| OPNA rhythm PCM resources | Samples from the supplied M88 2.12a distribution, with the RYM sample supplied under its RIM alias | [Resource provenance](app/src/main/assets/licenses/OPNA-rhythm.txt) |
| FreeDOS(98) | PC-98 FreeDOS kernel, SYS tool, and FreeCOM DBCS command shell, GNU GPL v2 or later | [Provenance](app/src/main/assets/licenses/DOS-system.txt), [Corresponding source](third_party/freedos98/README.md), [GPL](COPYING) |
| Optional local PC-98 MS-DOS resources | Microsoft and NEC system disks, drivers and maintenance tools supplied by the builder | [System provenance](app/src/main/assets/licenses/DOS-system.txt) |
| Optional PC-98 system BIOS and N88-BASIC ROM | Original NEC / Microsoft ROM supplied by the builder for `builtin-bios` builds; separate from the application and core licenses | [ROM provenance and copyright](app/src/main/assets/licenses/PC98-BIOS.txt) |
| NP2kai PC-98 core | Copyright (c) 2017 AZO and the contributors named in its source. MIT license and the component-specific terms retained in the source tree | [NP2kai license](third_party/np2kai-source/LICENSE), [component notices](third_party/np2kai-source/LICENSES/), [application notices](app/src/main/assets/licenses/) |
| TinySoundFont v0.9 | Copyright (C) 2017–2025 Bernhard Schelling, based on SFZero by Steve Folta. MIT license | [TinySoundFont notice](app/src/main/assets/licenses/TinySoundFont-MIT.txt) |
| TimGM6mb General MIDI SoundFont | Copyright 2004 Tim Brechbill and 2010 David Bolton. GPL-2.0-only. The editable SF2 is included unmodified in the source package | [SoundFont notice](app/src/main/assets/licenses/TimGM6mb.txt), [GPL version 2](COPYING) |
| FatFs R0.16 | Copyright (C) 2025, ChaN. Redistribution with the original notice | [FatFs notice](app/src/main/assets/licenses/FatFs.txt) |
| libretro API headers | Copyright (C) 2010–2024 The RetroArch team. MIT license | [libretro notice](app/src/main/assets/licenses/libretro-header.txt) |

The M88 and FMGEN terms require attribution, publication of the applicable source, and a description of modifications. Their original notices also specify conditions for commercial use. NEC Mobile's Android integration and core changes are described in the accompanying source and modification notice. [M88 modifications](third_party/m88/README.necmobile.md)

NP2kai retains additional notices for CPU implementations, FM synthesis, SoftFloat, DOSBox-derived code, and other included components. These notices are provided with their source files and in the application's license directory. [Application license directory](app/src/main/assets/licenses/)

NEC Mobile's NP2kai changes include real floppy control and media status, state-file results, MIDI forwarding, complete sound BIOS loading and interrupt return handling, a sound BIOS switch, font-format reporting and translated-font handling, and NFD signature detection and read bounds. The modified source and preparation script accompany this release. [Preparation script](scripts/prepare_np2kai.py)

Version 1.3 also adds a bounded, local trace of selected real-mode DOS file operations in the NP2kai interrupt and libretro paths. The [trace implementation](third_party/np2kai-source/sdl/libretro/nec_dos_trace.h) ships with the modified core sources.
