# NEC Mobile for iPhone and iPad

iOS 15 或更新系统，ARM64 设备。PC-88 使用 M88，PC-98 使用 NP2kai，与 Android 共用模拟循环、键鼠输入队列、音频混音、换盘及 DOS 文件系统代码。

## 云端构建

GitHub Actions 的 **iOS build** 工作流使用 macOS 和 Xcode。手动运行后默认构建设备 IPA；取消“仅构建设备 IPA”可同时生成模拟器 App。

选择完整构建时，Mac 会启动 iPhone 模拟器，使用系统文件选择器走导入、游玩、存读档和退出流程。运行日志与画面在 iOS-playthrough 工件中。推到 ios-port 的提交消息带 [ios-ci] 时，也会触发完整构建。

设备安装包位于该次运行的 **Artifacts → NEC-Mobile-iOS-device**；选择构建模拟器时，还会提供 **NEC-Mobile-iOS**。

- `NEC-Mobile-iOS-unsigned.ipa` 用于设备持有人进行个人签名后安装。
- `NEC-Mobile-iOS-simulator.zip` 包含模拟器 App。

## Windows 朋友测试

1. 从工作流产物下载 ZIP 并取出 IPA。
2. 设备持有人在自己的 Windows 电脑准备 Apple 设备驱动和 Sideloadly。
3. 连接 iPhone / iPad，信任该电脑，在 Sideloadly 中选择 IPA，使用设备持有人自己的 Apple ID 签名安装。
4. 按系统提示信任个人开发者。iOS 16 或更新系统开启开发者模式。
5. 打开应用，通过“添加游戏”选择镜像、文件夹或 ZIP。多盘游戏可以一次选入多张镜像。PC-98 DOS 目录可生成独立 HDI。

个人免费签名通常需要每 7 天续签。TestFlight 分发使用 Apple Developer Program 团队的签名和 App Store Connect 配置。

## 游戏与资源

应用在 Documents/NECMobile 内保存独立可写磁盘、资源和存档，可通过系统“文件”App 或电脑文件共享访问。导出磁盘副本可备份游戏内存档。

PC-98 提供内置 FreeDOS(98) 软盘、硬盘模板和空白存档盘。自备 DOS 系统 HDI / FDI 可从设置导入。XMS / EMS 配置使用匹配的自备 DOS 内存驱动。

内置 FreeCOM 无法执行部分日文名 BAT 文件。此类游戏请选择英文名启动脚本，或导入兼容的 DOS 系统模板；磁盘中的原文件名与数据会保留。

ROM、字库和 OPNA 节奏 WAV 可全局或按游戏导入。FREECG98.BMP 使用 2048×2048、1 位未压缩 BMP。MIDI 使用 SF2 音色库。

运行时通过环形工具球使用 Esc、Enter、空格、快存、快读、键盘与菜单。支持滑动方向持续按住、鼠标触控板、实体键盘、换盘和退盘。

六个手动槽、快速槽和自动会话独立保存。切后台时申请有限的后台执行时间完成会话保存，重新启动时可继续游戏。即时档采用流式压缩，读取时临时展开。

从设置可重看新手引导。添加游戏默认使用来源名称，打开“手动填写游戏名”可自定义。即时档可添加至多 120 字的备注，备注属于对应快照。底栏“存储清理”按游戏和文件显示磁盘、即时档、字体、音源、模板和残留，可在退出游戏后深度压缩已有存档。

“最近更新”仅提示包含 IPA 的公开稳定 Release。可以启用系统通知，在系统允许的后台刷新时机检查，或手动检查。发行方可提供 HTTPS 镜像清单以改善国内连接。Actions 工件用于测试，侧载 IPA 需使用个人或团队签名。

## 本地 macOS 编译

需要 Xcode、CMake、Python 3 和 JDK 17。

```sh
python3 scripts/build_ios.py
python3 scripts/build_ios.py --simulator
```

应用和内核资源沿用项目许可。许可文件位于应用“设置 → 来源与许可”。内置 FreeDOS(98) 对应源码位于仓库 third_party/freedos98。
