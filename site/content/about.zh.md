## 项目

NEC Mobile 将 M88 的 PC-88 内核与 NP2kai 的 PC-98 内核整合到 Android 应用中，围绕触屏游玩、游戏管理和进度恢复提供统一的使用流程。

当前发行面向 Android 8.0 及以上的 ARM64 设备。应用支持离线游玩，游戏文件由使用者准备。

## 内核与组件

| 组件 | 用途 |
| --- | --- |
| M88 | PC-88 机器、CPU、软驱与音源模拟 |
| NP2kai | PC-98 机器与外设模拟 |
| TinySoundFont | SF2 MIDI 合成 |
| FatFs / FreeDOS(98) | DOS 磁盘准备与默认启动环境 |

原作者与修改说明保留在[项目源码和许可索引](https://github.com/yy487/NEC-Mobile/blob/main/LICENSE.md)中。

## 许可与资源

NEC Mobile 自有代码使用 GPL v2，组件保留各自许可。`builtin-bios` 安装包中的原版 BIOS 与 N88-BASIC 是独立运行资源，版权归原权利人，应用的 GPL 许可不覆盖原 ROM。详细来源随安装包提供。

## 社区

[GitHub 仓库](https://github.com/yy487/NEC-Mobile)提供源码与发行文件。[Issues](https://github.com/yy487/NEC-Mobile/issues)用于问题反馈、兼容性记录和功能建议。反馈时附上应用版本、设备、介质格式与复现步骤，便于定位。
