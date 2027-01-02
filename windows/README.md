# NEC Mobile · Windows 1.0.1 x64

这是从 Android 1.4（33）源码基线 `deb563a` 开发的 Windows 桌面端。使用说明见 [使用说明](使用说明.md)。主程序为 `NEC.Desktop.exe`。普通构建使用系统的 .NET 10 Desktop Runtime x64，自包含便携包已附带此运行时。

## 1.0.1 补丁

本次单文件补丁在 Windows 1.0 x64 便携包上使用。退出游戏和游戏库后只替换 `NEC.Desktop.exe`，保留所有配套文件及 `UserData`。PC-98 启动时优先使用游戏专用及公共固件，缺少系统 BIOS 时从补丁提取。旧会话需在游戏详情选择「重新启动」。在「设置 → 关于」可手动检查 GitHub Windows 稳定版。

构建包含 BIOS 的补丁时，在下方自包含发布所用的 `dotnet publish` 命令参数中加入 `-p:Pc98BiosFile=<96 KiB 系统 BIOS 的绝对路径>`。仅使用有权分发的固件。常规构建不嵌入该资源。

## 1.0 版功能

- 通过游戏库管理 PC-88 与 PC-98 游戏、机型、字体、声卡、盘位和进度。支持拖入文件夹、磁盘或 ZIP，识别 DOS 启动目录及引导盘与 CUE/BIN 光盘组合。
- 使用独立进程运行游戏，支持双软驱换盘、内置 MIDI、CD-DA、自动会话、即时档、撤销、倒带、截图和内存工具。
- 支持 NECZ 压缩磁盘、游戏备份、进度回收站及 Android 备份迁移。原始游戏文件保持只读。
- 智能捕获鼠标，按中键或 Ctrl+H 释放。Ctrl+T 切换 CRT 滤镜，Ctrl+Shift+D 打开独立 Debug 面板，可单步执行一帧并检查寄存器、内存、光驱及 DOS 文件访问。

Windows 版本由 `NEC.Desktop.csproj` 中的 `Version` 定义，可在「设置 → 关于」查看。仓库根目录的 `version.properties` 用于 Android。

## 自包含便携包

在 NEC Nexus 根目录执行 `pwsh -NoProfile -File .\build-windows.ps1 -Package`，生成 `release/` 下的 x64 ZIP。首次发布需从 NuGet 官方源获取与 SDK 配套的运行时和发布工具。后续可使用项目的依赖缓存。打包使用独立的暂存目录，保留 `portable.mode`，不从现用目录收集游戏、存档或配置。

托管程序集打入主程序，原生库单独放置，运行时无需释放到系统临时目录。[Windows 1.0 便携包](https://github.com/yy487/NEC-Mobile/releases/download/windows-v1.0/NEC-Mobile-1.0-Windows-x64-portable.zip) 的应用、内核和 FreeDOS 对应源码见 [windows-v1.0](https://github.com/yy487/NEC-Mobile/tree/windows-v1.0)。正式打包时向 `windows/package.ps1` 传入 `-PublishedTag windows-v1.0`，运行说明将包含该版本的源码链接。省略此参数时，离线包在 `sources/` 内附带源码。

从离线包的源码构建时，把程序随附的 `firmware/` 复制到源码的 `app/src/main/assets/firmware/`，在源码根目录执行 `pwsh -NoProfile -File .\windows\build.ps1 -SelfContained -TempRoot .\temp\build -OutputDirectory .\release\portable`。输出路径须为新目录。

## 构建

安装 PowerShell 7.4+、.NET 10 SDK、MSVC x64 桌面开发工具、Windows SDK 和匹配 Visual Studio 的 CMake。这里使用 Visual Studio 2026、MSVC 19.51 和 CMake 4.2。源代码路径可含空格。使用独立的 PowerShell 进程运行脚本。

从 NEC Nexus 根目录构建时，入口会按 Git 分支自动定位工作区，并启用便携模式。Release 和 Debug 分别写入根目录下的 `Windows/` 和 `Windows-Debug/`，各自使用程序目录中的 `UserData/`。请勿将这个个人数据目录包含在分发包里。

```powershell
pwsh -NoProfile -File .\build-windows.ps1
```

从独立检出根目录构建时，默认生成 `windows/bin/Release/net10.0-windows/`。可加 `-Portable` 启用便携模式。工作区已有便携模式标记时，独立构建也会启用便携模式。

```powershell
pwsh -NoProfile -File .\windows\build.ps1
```

传入 `-Configuration Debug` 可生成调试构建。`-TempRoot` 和 `-OutputDirectory` 可为独立入口指定临时目录和成品目录。构建脚本准备所有内核、宿主、资源和许可，单独执行 dotnet build 只会构建桌面层。构建前请关闭同目录下正在运行的程序。默认构建只生成文件，不启动应用、安装或发布。可选的 `-Check` 沿用已有合成镜像检查。

## 代码分层

- `windows/CMakeLists.txt` 分开构建文件与 FAT 接口 `nec_media.dll`、桌面宿主 `nec_session.dll`、M88 `pc88.dll`、PC-98 适配层 `pc98.dll` 和 `np2kai.dll`。文件与内核适配使用 C++17。桌面宿主使用 C++20 的位运算支持游戏内存工具。
- Windows 与 Android 使用 `native/core_api.h` 的 `nec_core_v2`。新增只读调试快照和光驱能力。宿主检查 ABI、结构大小及平台，须一起更新宿主、两个内核和 NP2kai。iOS 保留自己的构建。
- `CdRom` 负责导入和校对光盘成员。`native/pc98/` 负责轨道偏移、读盘、驱动接口和 CD-DA。NP2kai 的 IDE 次通道主设备、FD80:262E 请求入口及空闲的 PC-9801-55 SCSI ID 0 共享同一张盘。`DebugPanel` 通过会话队列在模拟线程读取快照。
- `native/media.cpp` 和 `native/dos_disk.cpp` 复用 NECZ 逻辑读写与 FAT 检查。Windows 以卷序号和文件 ID 区分已打开的磁盘，并使用 64 位偏移。Windows 文件适配、FatFs 接口、播放和音频均在 `windows/native/`。
- `GameImport` 和 `MediaProbe` 在独立暂存目录准备磁盘。`DiskInventory`、`DosLaunch`、`DosGame` 和 `TbsInstaller` 处理盘组、脚本、DOS 模板和安装包。目录与脚本仅作静态检查，DOS 程序只在模拟环境内运行。
- `MainWindow` 负责导航。游戏库、详情、管理和设置由不同文件实现。每次游玩使用独立进程，在私有游戏目录中启动。模拟线程串行处理内核、输入、换盘和即时档。WPF 用 WriteableBitmap 显示帧，Windows 音频通过 waveOut 输出。音量只影响应用产生的采样。
- `PlayerMouse` 负责系统指针、游戏相对移动与缩放拖动。模拟线程通过 `nec_session.dll` 的 `nec_mouse_reads` 读取内核已有的鼠标通信计数，桌面程序和会话库须配套更新。原有 `HidePointer` 设置控制智能捕获。
- `native/crt_filter.h` 与 Android 使用相同的显示滤镜。桌面端通过 `nec_crt` 直接写到 WPF 位图后备缓冲区。两倍采样的位图使用 192 DPI，画面尺寸、整数缩放和鼠标位移仍以原始分辨率计算。
- `States` 以独立快照和原子替换的槽位表保存进度。切盘、读档和正常退出通过宿主同步磁盘。程序不会为压缩整理或导出而改写外部原件。`Backup` 生成 Windows 副本，`MobileArchive` 迁移 Android 逻辑磁盘和兼容资料。

## 兼容性

没有光驱字段的旧游戏和即时档按空光驱读取。含光盘的 Windows 备份使用格式 2，仍可读取格式 1。Android 备份可迁移光盘组合和选中的 CUE。重新启动会应用新盘位，读档会检查记录中的光盘。游戏需要自带可用的引导环境和 CD-ROM 驱动。

配置和磁盘识别规则参照 Android 的 GameImport、DiskInventory、DosLaunchAnalyzer、BootEnvironment 和 MachineOptions。为让两个内核都能换盘，Windows 导入时会把 D88 内嵌盘拆成可独立选择的工作副本。压缩盘引用的 FreeDOS v2 硬盘模板必须保留。不能把 Android、iOS 和 Windows 的二进制即时档或内核文件直接混用。

TBS 十盘路径按文件名、安装入口、记录边界、目录和解压结果判定，不做哈希校验。无法识别时保留盘组，可由 DOS 安装到新硬盘。没有把本机私有系统固件、签名或个人游戏加入构建。Windows 端使用项目内已有固件和 FreeDOS(98)。依赖特定系统、驱动、原版 BIOS 或专有格式的游戏可能仍需手动配置。

本机构建目录供本地使用。对外分发前应按仓库许可和第三方要求整理对应源码、修改说明及资源授权，并单独执行发布流程。
