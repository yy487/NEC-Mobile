# NEC Mobile 验证

在独立测试设备上安装同一轮构建的 ARM64 应用和 `work/instrumentation/check.apk`，二者需签名一致。使用 Android 11 Google APIs x86_64 模拟器时需有 ARM64 转译支持。检查会创建游戏、改动测试盘副本和存档，请勿对日常游玩目录执行。

## 本地

用 JDK 17 或以上版本编译 `tests/java/org/necmobile/*Check.java`，指定 `-sourcepath app/src/main/java`，分别运行 D88Check、MachineOptionsCheck、MousePadCheck 和 PlayerSessionCheck。C++17 的 host_input.cpp 独立编译。midi_state.cpp 需要链接 native/midi_synth.cpp，传入测试 SF2 路径和暂存目录。machine_config.cpp 读取指定目录的 machine.cfg，字段预期见源码。

## 设备检查

先按主 README 构建应用和功能检查包。将自备样本副本放在测试应用私有目录 `files/testset`，确保测试进程可读写。每轮全新导入使用独立设备或全新的测试用户。不要把游戏镜像提交到仓库。

| 本地测试名 | 测试副本 |
| --- | --- |
| chrome | 银白色的乐园 8 张原盘，按顺序命名 d1.d88 到 d8.d88 |
| hr | High Reward 日版原始 5 MB 数据硬盘，命名 hr.hdi |
| tr | 原始汉化数据硬盘 tr.hdi 和配套 font.bmp |
| before | 使用单分区 FreeDOS 模板安装、尚未处理 B 盘的 before.hdi |
| tbs | tbs/TwiBusters_1.fdi 至 TwiBusters_10.fdi，使用未安装的原始盘 |
| ug | ug/ugetuksy.FDI、ugetukd1.FDI 至 ugetukd5.FDI、user_Disk.fdi 和 font.bmp |
| samples | samples 目录，每个镜像独立命名。仅用于检查文件系统和启动标记 |

```text
adb shell am instrument -w -e test all org.necmobile.check/org.necmobile.BootFeatureCheck
adb shell am instrument -w -e game chrome org.necmobile.check/org.necmobile.BootPlaybackCheck
adb shell am instrument -w -e game hr org.necmobile.check/org.necmobile.BootPlaybackCheck
adb shell am instrument -w -e game tr org.necmobile.check/org.necmobile.BootPlaybackCheck
adb shell am instrument -w -e test all org.necmobile.check/org.necmobile.MediaFeatureCheck
adb shell am instrument -w -e test all org.necmobile.check/org.necmobile.ExtrasCheck
adb shell am instrument -w -e test survey org.necmobile.check/org.necmobile.ExtrasCheck
adb shell am instrument -w -e test pending org.necmobile.check/org.necmobile.ExtrasCheck
adb shell am instrument -w -e game tbs org.necmobile.check/org.necmobile.BootPlaybackCheck
adb shell am instrument -w -e game tbs -e platform 98 org.necmobile.check/org.necmobile.BackupFeatureCheck
```

BootFeatureCheck 的 test 也可传入 missing、malformed 或单款测试名。BootPlaybackCheck 通过真实内核采集 `files/testset/<测试名>-menu.png` 和 `<测试名>-story.png`。以截图内容判断是否进入正文，出帧数量仅说明内核持续运行。

MediaFeatureCheck 尝试逐张缺失 TBS 安装盘，按逆序导入完整盘组，回读全新硬盘并比对 Rust 参考输出。再次执行使用新来源，避免把已写入的存档和空白盘比较。通用安装器用夹具模拟文件写入，验证安装目标和运行副本切换。TBS 的开始菜单另见 tbs-start.png，文件访问见 tbs-dos.txt。

ExtrasCheck 的 all 需要先导入 tbs 并准备 chrome 盘组，检查追加、去重、缩放、截图、变速和 DOS 文件访问。survey 输出 sample-results.json，统计包含推断 FAT 的只读探测，不能用来计算游戏启动率。BackupFeatureCheck 也可指定 tr 或 ug。CoreFeatureCheck 传入 `-e history yes` 检查缩略图、读档撤销、故障回滚和倒带。

pending 在测试设备上故意保留缺第六张的游戏。打开管理页检查缺盘信息、追加入口和启动盘选择。用正常游戏创建快速档并正常退出，核对进度页的展开读档、详情页四栏，以及从系统设置和存储清理返回时的层级。

旧存档检查使用 CoreFeatureCheck，在测试应用的 `files/check024` 下准备独立的游戏目录，放入按平台命名的 ROM、测试盘副本。传入 platform、directory、first 以及可选的 second 和 secondIndex。在旧版执行一次，覆盖安装新版后使用同一路径加 `-e cold yes` 测试跨版本读档。普通测试会故意损坏该测试目录的第 2 槽。
