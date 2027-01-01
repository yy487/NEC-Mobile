## Installation and requirements

Use an ARM64 device running Android 8.0 or later. Download the stable APK and allow installation from that source when Android asks. Updating over the existing app preserves its games and states. Uninstalling removes app-managed data.

The bundled-BIOS APK prepares PC-98 BIOS, N88-BASIC, the standard font, and sound resources. After upgrading an older installation, choose a fresh restart once to use the new ROM instead of an older automatic session.

## Importing games

Select PC-98 or PC-88 at the top, then tap **添加游戏**.

The first-launch guide covers importing, changing disks, controls, and saving. Reopen it under **设置 → 新手引导**.

- **Files and folders.** Use **选文件** for disk images or ZIPs and **选文件夹** for a complete game directory. Select a game's loose disks together. Enable **导入前修改游戏名** before choosing the source to enter a different title.
- **Folder or ZIP:** import a complete game package, including companion fonts.
- **PC-98 DOS folder:** import the complete BAT / EXE / COM game directory, confirm its entry, and create a private writable HDI using FreeDOS(98). Advanced settings contain the working directory, drive letter, and initialization commands.

The app runs imported copies; in-game saves are written to those copies. Selecting only an HDI does not grant access to a neighboring font file. Import that font separately through game management.

## PC-98 CD-ROM games

Import the boot floppy or hard disk, CUE, all referenced BIN files and companion fonts as one folder or ZIP. Keep subfolders intact. The app looks for a bootable disk with DOS and CD drivers. If you see “No system files”, check drive A, the hard disk and CD-ROM under **磁盘 → 启动环境与盘位**, then save and restart. Loading a state restores its disc selection.

CDs are read-only. Mixed-mode tracks and CD-DA are supported. On first launch the touchpad can activate when a CD game starts reading the mouse. Manual choices and presets take priority.

## Progress, details and backups

Use **游戏库** to find a game by name, favorite or category. Choose **进度 → 查看存档** to load a state from its preview. Tap a title to open the overview, disk, configuration and files tabs. The configuration tab includes the game’s controls and fonts.

After exiting the game, choose **资料 → 备份完整游戏**. Store the resulting `.necsave` file privately. It includes the game’s disk copies, states and settings. **管理 → 恢复游戏备份** restores it as a new entry.

## Missing PC-98 disks and installers

1. Import the disks for one title together. If setup is incomplete, open **管理 → 待配置**, choose **追加磁盘**, and select images, a ZIP or a folder. The app skips duplicates and checks dependencies again.
2. When DOS files are missing and the startup program and its dependencies can be verified, the app can prepare a separate writable environment. The verified ten-FDI edition of *Tokyo Twilight Busters* supports automatic installation.
3. For other installers, open **磁盘 → 启动环境与盘位 → 手动安装到新硬盘**. Install to hard disk A from floppy B. Swap disks when prompted. Exit, select **启动已安装程序** and enter the installed program’s path.
4. For a custom filesystem, try booting the original media with **使用现有盘位**. The player can display recent DOS file requests. Direct sector reads may leave no DOS records.

**配置 → 智能内存建议** recommends 3, 7 or 13 MB of extended memory. This cannot replace conventional memory or missing drivers.

## Desktop and hardware exhibit

Switch to the computer desktop under **设置 → 外观 → 主界面**. Double-click a game to start or resume it. Settings, updates, storage and game management open in desktop windows. Open **实机展厅** to rotate the two computer models and operate their drives, power switches and keyboards offline.

## Touch and keyboard controls

Choose controls through **菜单 → 操作方式 / 鼠标**. Assign keys, disk swaps or individual drives to the eight tool-ball positions under **设置 → 外观 → 自定义工具球**. Hold the ball during play for a game-specific layout. The portrait Enter and Space controls can be collapsed.

| Mode | Action |
| --- | --- |
| Touchpad mouse | Slide to move, tap to left-click, tap with two fingers to right-click |
| Mouse drag | Hold about 350 ms then slide, or hold a bottom-left mouse button while sliding with another finger |
| Swipe keys | Swipe for one direction input; maintain contact for 420 ms to hold; lift to release |
| Confirm tap | Send the selected Enter or Space key; two fingers send the other key |
| Tool ball | Expand for Esc, Enter, Space, quick save/load, keyboard, and menu; drag to reposition |

The screen keyboard has a full layout and physical keyboards are supported. In mouse mode, click the game with an external mouse to capture it. Use the middle button, Back, or Ctrl+H to release. App menu names are currently displayed in Chinese.

A short PC-98 direction press lasts one emulated frame by default. Games that miss short presses can use the eight-frame setting under **完整机器设置 → 手机输出与速度 → 方向键轻点**.

## Changing disks during play

Open **菜单 → 更换 / 取出磁盘**, choose floppy A or B as requested, and mount the required disk. Empty drives offer mount; occupied drives also offer eject. Select PC-88 D88 embedded disks by title or index.

The picker can create a 1.2 MB save disk or swap a recognized user disk into B and back to the previous disk. One floppy cannot occupy both drives at once.

## States and resuming

Each game has **6 manual slots, 1 quick slot, and 1 automatic session slot**. **快存** overwrites the quick slot and **快读** loads it. Manage manual slots through **菜单 → 即时存档 / 读档**.

Backgrounding and normal exit save an automatic session. Choose resume or fresh restart on the next launch. States restore the machine and media selection while disks keep their current in-game saves. Restart after replacing BIOS or startup resources.

States use streaming compression and older formats remain readable. To back up in-game saves, export the relevant disk through **游戏详情 → 磁盘 → 管理磁盘文件 → 导出磁盘副本**.

Select a saved slot to edit its note. Overwriting the slot starts a new snapshot with an empty note.

**菜单 → 撤销读档 / 倒带** can undo up to three loads. Optional rewind keeps six checkpoints about ten seconds apart. Disk writes remain in place. Pinch to zoom, or use the menu to change speed, take a screenshot or reset zoom. Full speed mutes audio.

## Fonts and Japanese disk names

Select a font under **配置 → 字库设置 · BMP / ROM** in game details. Supported fonts include uncompressed 2048×2048 1-bit ANEX86 / NP2 / FREECG98 BMP files and FONT.ROM. The next fresh boot uses a copy. Check the loaded font in the player diagnostics.

If Japanese disk names were decoded as GBK when extracted, **修复磁盘名称编码** previews GBK → Shift_JIS recovery. It changes library labels only.

## Audio and MIDI

Choose a game's sound board and mixer levels in game management. All six OPNA rhythm samples are bundled. Platform settings contain the phone output rate and buffer controls.

Enable MIDI for the game and select MIDI music in its own settings. The app uses the included TimGM6mb soundfont automatically and respects an existing custom selection. To change sounds, use **设置 → MIDI 音色库**. PC-98 defaults to MPU-98 at E0D0/E0D2, IRQ 6.

Disconnecting headphones pauses play. Resume from the menu, or rebuild audio manually through **更多设置 → 恢复声音输出**.

## CRT filters and Debug

Compare Original, Soft and Classic on the same frame under **菜单 → 截图 / 相册 / 画面 → CRT 滤镜**. Each game remembers its setting. Screenshots and save previews use the original pixels.

Open **菜单 → Debug · 运行调试** to pause, advance one frame or watch registers, read-only memory and recent events live. PC-98 also shows optical drive activity and DOS file access. Check disk names and DOS paths before sharing a report.

## Value editor

Open **数值修改器** in the running menu and search the current value. Play until it changes, then narrow by its new value, increase, decrease, change, or no change until the candidates are clear.

Integers and BCD support writes, locks, undo, and named tables. Save a state before editing if needed. State loads, resets, and restarts clear search results and locks while preserving tables. The search working-memory budget is 64 MB; select a smaller RAM area or one format for large-memory configurations.

## Storage and cleanup

Open **管理 → 存储清理** and select a category and game to see file sizes and disk references. Select unused disks, states or leftovers to remove, or select individual states to recompress. The open page updates the list and reports how much space was freed. Original downloads use space separately.

Export important disks before removing games or uninstalling. Android's Clear storage action removes the entire app library and its states.

## Checking for updates

Open **设置 → 最近更新** to see the latest Android release, source and last check time. Manual checks bypass the 12-hour cache. Automatic checks run when the app opens or resumes, and Android schedules background checks. In-app alerts work without notification permission. The app checks GitHub Releases and falls back to the official website. Enter an optional publisher-provided HTTPS mirror under **更新源与通知**. Android asks for confirmation before installing an update.
