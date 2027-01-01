export const copy = {
  zh: {
    nav: { home: '首页', features: '功能', download: '下载', changelog: '更新日志', docs: '文档', compatibility: '兼容性', about: '关于', roadmap: '路线图' },
    project: '项目', menu: '导航菜单', language: '网站语言', skip: '跳到正文', github: 'GitHub 仓库',
    titles: { home: 'PC-98 与 PC-88，在 Android 上', features: '功能与操作体验', download: '下载 NEC Mobile', changelog: '更新日志', docs: '使用文档', compatibility: '兼容性记录', about: '关于 NEC Mobile', roadmap: '项目方向' },
    descriptions: { home: 'NEC Mobile 是面向 Android 的 PC-98 / PC-88 模拟器，整合游戏库、触屏输入、存档与运行环境。', features: '了解虚拟鼠标、滑动按键、游戏管理、即时存档和数值修改。', download: '下载 Android 安装包或 Windows x64 便携版，查看历史版本与预发布版本。', changelog: '与 GitHub Release 同步的版本更新记录。', docs: '从安装、导入到换盘、字库与即时存档的完整使用说明。', compatibility: '查看支持的镜像格式与实际启动记录。', about: '项目、内核来源、开源许可与社区。', roadmap: '已发布功能和项目持续关注的方向。' },
    downloadWindows: '下载 Windows 便携版 ZIP',
    windowsInstall: '已包含 .NET 10 桌面运行时。完整解压到可写目录后运行 NEC.Desktop.exe。更新前请先备份 UserData，保留 portable.mode。',
    eyebrow: 'ANDROID · PC-98 / PC-88', hero: 'PC-98 与 PC-88，\n在 Android 上。', intro: '游戏库、触屏输入和进度管理，整合在一个 Android 应用中。准备好游戏，按自己的节奏继续游玩。',
    downloadApk: '下载 APK', getStarted: '开始使用', requirements: 'Android 8.0 及以上 · ARM64', stable: '正式版', latest: '最新正式版', prerelease: '预发布', all: '全部版本', source: '源码包', releasePage: 'GitHub Release', notes: '更新内容', allNotes: '全部更新记录', published: '发布日期', package: '安装包', size: '文件大小', downloads: 'APK 下载次数', fileDownloads: '下载次数', synced: '数据更新时间', syncedNote: '版本信息来自 GitHub，下载次数每小时同步。', noStable: '暂无正式版本', noRelease: '暂无符合条件的版本。', files: '发布文件', version: '版本', channel: '类型', history: '所有版本', viewNotes: '查看更新内容', originalNotes: '以下保留 Release 原文。',
    quickFacts: [['按盘号补齐游戏', '检查启动依赖，追加缺盘，保留原盘与存档。'], ['触屏操作', '双指缩放画面，按游戏设置鼠标和快捷键。'], ['按画面找进度', '从缩略图读档，也可以撤销读档或开启倒带。']],
    observed: [
      ['Chrome Paradise', 'D88 × 8', '补齐缺盘后生成 HDI，进入开场对白。'],
      ['High Reward', 'HDI', '日文版和配套字库的汉化版均进入开始菜单。'],
      ['雨月奇譚', 'FDI × 7', '进入菜单，确认用户盘切换和快速读档。'],
      ['東京トワイライトバスターズ', 'FDI × 10', '原版安装盘自动展开至 HDI，进入新游戏对话框。']
    ],
    observedNote: '1.3 记录来自 Android 11 虚拟设备，仅覆盖表中的场景。专用格式的磁盘即使无法提取文件，也可能从原盘启动。',
    controlsTitle: '让触屏成为合适的输入方式。', controlsIntro: '鼠标游戏用触控板，按键游戏用滑动方向。两种方式可以在运行时切换。', demoLabel: '操作示意', mouse: '触控板鼠标', keys: '滑动按键', mouseHint: '在右侧区域滑动移动光标，轻触完成点击。', keysHint: '滑动先输入一次方向，保持 420 毫秒后持续按住，松手释放。', demoIdle: '在此滑动或轻触', demoMove: '正在移动', demoClick: '左键点击', demoSingle: '单次方向', demoHold: '持续按住', demoRelease: '已释放', demoEnter: '确认键', demoAccessible: '触屏操作演示区域', moreFeatures: '了解全部功能',
    startTitle: '从一款游戏开始。', steps: [['导入游戏', '选择镜像、完整文件夹或 ZIP，多盘游戏可以一起导入。'], ['确认运行环境', '选择启动盘位与机型，按需要使用游戏配套字库。'], ['开始游玩', '选择鼠标或按键模式，下次启动可继续上次会话。']],
    currentUpdate: '近期更新', docsLink: '阅读使用文档', report: '反馈兼容性问题', platform: '平台', format: '介质', progress: '确认进度', config: '配置与资源', recordVersion: '应用版本', compatibilityIntro: '镜像格式与游戏运行情况分开记录。每条游戏记录注明实际进度、使用版本和必要配置。', supportedFormats: '支持的镜像格式', gameRecords: '游戏运行记录', game: '游戏', menuReached: '已进入主菜单', tauhidoNote: 'NFD R0，使用原版 BIOS 中的 N88-BASIC；1.0 已确认 CG、菜单显示和触屏推进。1.1.0 在标题菜单轻扫一次，选项从「ゲーム」移到下一行「ロード」。', compatibilityFoot: '欢迎提交游戏名、应用版本、镜像格式、设备型号与具体表现，帮助补充记录。',
    featureGroups: [
      ['游戏库与运行环境', '点游戏名称，管理盘位、配置和资料。', ['按名称、收藏、分类或介质筛选 PC-88 与 PC-98 游戏。', '导入多盘、文件夹或 ZIP，核对 PC-98 启动脚本和缺盘提示。', '可为支持的游戏建立可写 HDI，其他安装程序可手动安装。']],
      ['进度与备份', '从进度页查看上次画面。', ['支持三级撤销读档和可选的定时倒带。已写入磁盘的数据会保留。', '备份单款游戏的磁盘、正式存档和设置，恢复为新副本。', '运行时可以双指缩放、调速或把画面保存到本游戏相册。']],
      ['存档、续玩与数据管理', '手动保存和自动会话各有独立位置。', ['6 个手动槽、1 个快速槽、1 个自动会话槽，统一采用流式压缩。', '切后台或正常退出时自动保存，下次可以继续或重新启动。', '记录实际游玩时长，提供磁盘导出、占用明细和残留清理。']],
      ['多盘、字库与声音', '把常用调整放进游戏管理。', ['运行中换盘、退盘和创建存档盘；PC-88 支持 D88 内嵌多盘。', '按内容识别 ANEX86 / NP2 / FREECG98 BMP，提供字库选择和磁盘名称编码恢复。', '内置六个 OPNA 节奏采样，支持 SF2 MIDI、输出设备切换和音频恢复。']],
      ['内置数值修改器', '直接从当前数值逐次缩小候选。', ['支持 8 / 16 / 32 位整数和 BCD，精确值、未知值、范围及变化量筛选。', '修改、锁定、撤销、候选分页与已知地址添加，修改表按游戏保存。', 'PC-98 基础与扩展 RAM、PC-88 主 RAM / 副 CPU RAM / 扩展 Bank 分区呈现。']]
    ],
    footer: 'Android 上的 PC-88 / PC-98 模拟器', cores: '基于 M88 与 NP2kai', license: '源码与许可', issues: '问题反馈', guideTitle: '文档目录', up: '返回页首', notFound: '这个页面不存在。', backHome: '返回首页'
  },
  en: {
    nav: { home: 'Home', features: 'Features', download: 'Download', changelog: 'Changelog', docs: 'Docs', compatibility: 'Compatibility', about: 'About', roadmap: 'Roadmap' },
    project: 'Project', menu: 'Navigation', language: 'Website language', skip: 'Skip to content', github: 'GitHub repository',
    titles: { home: 'PC-98 and PC-88 on Android', features: 'Features and controls', download: 'Download NEC Mobile', changelog: 'Changelog', docs: 'Documentation', compatibility: 'Compatibility records', about: 'About NEC Mobile', roadmap: 'Project direction' },
    descriptions: { home: 'An Android PC-98 / PC-88 emulator with a game library, touch controls, save states, and managed startup environments.', features: 'Explore touchpad mouse, swipe keys, game management, save states, and the value editor.', download: 'Get the Android APK or the portable Windows x64 ZIP, and browse previous releases and prereleases.', changelog: 'Release notes synchronized from GitHub.', docs: 'Installation, importing, controls, disk changes, fonts, and save states.', compatibility: 'Supported image formats and observed game progress.', about: 'The project, its emulator cores, licenses, and community.', roadmap: 'Published features and ongoing areas of focus.' },
    downloadWindows: 'Download Windows ZIP',
    windowsInstall: 'Includes the .NET 10 Desktop Runtime. Extract the entire ZIP to a writable folder and run NEC.Desktop.exe. Back up UserData before updating and keep portable.mode.',
    eyebrow: 'ANDROID · PC-98 / PC-88', hero: 'PC-98 and PC-88.\nNow on Android.', intro: 'Your game library, touch controls, and progress in one Android app. Bring your games and continue at your own pace.',
    downloadApk: 'Download APK', getStarted: 'Getting started', requirements: 'Android 8.0 or later · ARM64', stable: 'Stable', latest: 'Latest stable', prerelease: 'Prerelease', all: 'All releases', source: 'Source code', releasePage: 'GitHub Release', notes: 'Release notes', allNotes: 'All release notes', published: 'Published', package: 'Package', size: 'File size', downloads: 'APK downloads', fileDownloads: 'Downloads', synced: 'Data updated', syncedNote: 'Release data comes from GitHub. Download counts refresh hourly.', noStable: 'No stable release yet', noRelease: 'No releases in this category.', files: 'Release files', version: 'Version', channel: 'Channel', history: 'All versions', viewNotes: 'Read release notes', originalNotes: 'Release notes are shown in their original language.',
    quickFacts: [['Complete a disk set', 'Check startup files and add missing disks while keeping your saves.'], ['Made for touch', 'Pinch to zoom and customize controls for each game.'], ['Find a save by its preview', 'Load a state, undo a load or enable rewind.']],
    observed: [
      ['Chrome Paradise', 'D88 × 8', 'Added the missing disk, prepared an HDI and reached the opening dialogue.'],
      ['High Reward', 'HDI', 'Reached the start menu in Japanese and in Chinese with the matching font.'],
      ['雨月奇譚', 'FDI × 7', 'Reached the menu, swapped the user disk and loaded a quick save.'],
      ['東京トワイライトバスターズ', 'FDI × 10', 'Installed the original disks to an HDI and reached the first dialogue box.']
    ],
    observedNote: 'Version 1.3 results cover the listed scenes on an Android 11 virtual device. Custom media may boot directly even when file extraction is unavailable.',
    controlsTitle: 'Touch controls that fit the game.', controlsIntro: 'Use a touchpad for mouse games or swipe directions for keyboard games. Switch while playing.', demoLabel: 'Control illustration', mouse: 'Touchpad mouse', keys: 'Swipe keys', mouseHint: 'Slide in the area to move the cursor. Tap to click.', keysHint: 'A swipe sends one direction. Hold for 420 ms to keep it pressed, then lift to release.', demoIdle: 'Slide or tap here', demoMove: 'Moving', demoClick: 'Left click', demoSingle: 'One direction press', demoHold: 'Holding direction', demoRelease: 'Released', demoEnter: 'Confirm key', demoAccessible: 'Interactive touch-control illustration', moreFeatures: 'Explore all features',
    startTitle: 'Start with one game.', steps: [['Import your game', 'Select images, a complete folder, or a ZIP. Import a disk set together.'], ['Check the environment', 'Choose boot media and machine settings, then select companion fonts if needed.'], ['Play and continue', 'Choose mouse or key controls. Resume your session the next time you launch.']],
    currentUpdate: 'Recent updates', docsLink: 'Read the documentation', report: 'Report compatibility', platform: 'Platform', format: 'Media', progress: 'Observed progress', config: 'Settings and resources', recordVersion: 'App version', compatibilityIntro: 'Image-format support and observed game progress are listed separately. Game records include the app version and required settings.', supportedFormats: 'Supported disk formats', gameRecords: 'Game records', game: 'Game', menuReached: 'Main menu reached', tauhidoNote: 'NFD R0 with N88-BASIC from the original BIOS. Version 1.0 displayed CG and menus and accepted touch input. In 1.1.0, one downward swipe on the title menu moved the selection from ゲーム to the next row, ロード.', compatibilityFoot: 'Include the game, app version, image format, device, and observed behavior when submitting a report.',
    featureGroups: [
      ['Game library and startup', 'Tap a title for media, settings and files.', ['Browse PC-88 and PC-98 libraries by name, favorite, category or media type.', 'Import images, folders or ZIPs. Check PC-98 startup scripts and missing disk numbers.', 'Prepare a writable HDI for supported games or run an installer manually.']],
      ['Progress and backups', 'Find saves by their previews.', ['Undo up to three loads or enable timed rewind. Disk writes stay in place.', 'Back up a game’s media, states and settings, then restore them as a new copy.', 'Pinch to zoom, adjust speed or save a screenshot while playing.']],
      ['States, sessions, and storage', 'Separate slots for manual and automatic progress.', ['6 manual slots, 1 quick slot, and 1 automatic session slot use streaming compression.', 'Backgrounding or normal exit saves a session. Resume or start fresh next time.', 'Track active play time, export disks, inspect storage use, and clean abandoned files.']],
      ['Disks, fonts, and audio', 'Common adjustments stay in game management.', ['Swap or eject disks and create save disks during play; PC-88 D88 containers can hold multiple disks.', 'Identify ANEX86 / NP2 / FREECG98 BMP fonts by contents and repair misdecoded disk labels.', 'Six OPNA rhythm samples, SF2 MIDI, output-device handling, and audio recovery.']],
      ['Built-in value editor', 'Narrow the candidates as a value changes.', ['8 / 16 / 32-bit integers and BCD, with exact, unknown, range, and change filters.', 'Write, lock, undo, page through results, add known addresses, and save a table per game.', 'Separate PC-98 main/extended RAM and PC-88 main/sub CPU RAM/expansion banks.']]
    ],
    footer: 'PC-88 / PC-98 emulation on Android', cores: 'Built on M88 and NP2kai', license: 'Source and licenses', issues: 'Report an issue', guideTitle: 'On this page', up: 'Back to top', notFound: 'This page could not be found.', backHome: 'Back to home'
  },
  ja: {
    nav: { home: 'ホーム', features: '機能', download: 'ダウンロード', changelog: '更新履歴', docs: '使い方', compatibility: '互換性', about: 'プロジェクト', roadmap: '開発方針' },
    project: 'プロジェクト', menu: 'ナビゲーション', language: 'サイトの言語', skip: '本文へ移動', github: 'GitHub リポジトリ',
    titles: { home: 'PC-98 と PC-88 を Android で', features: '機能と操作', download: 'NEC Mobile をダウンロード', changelog: '更新履歴', docs: '使い方', compatibility: '動作確認記録', about: 'NEC Mobile について', roadmap: '開発方針' },
    descriptions: { home: 'ゲーム管理、タッチ操作、ステート保存、起動環境をまとめた Android 用 PC-98 / PC-88 エミュレーター。', features: '仮想マウス、スワイプキー、ゲーム管理、ステート、数値変更機能を紹介します。', download: 'Android 版 APK、Windows x64 ポータブル版 ZIP、旧バージョンとプレリリース。', changelog: 'GitHub Release と同期した更新履歴。', docs: 'インストール、取り込み、操作、ディスク交換、フォント、セーブの手順。', compatibility: '対応イメージ形式とゲームの動作確認記録。', about: 'プロジェクト、エミュレーターのコア、ライセンスとコミュニティ。', roadmap: '提供済みの機能と継続して取り組む分野。' },
    downloadWindows: 'Windows 版 ZIP をダウンロード',
    windowsInstall: '.NET 10 デスクトップランタイムを同梱しています。書き込み可能なフォルダーにすべて展開し、NEC.Desktop.exe を起動してください。更新前に UserData をバックアップし、portable.mode を残してください。',
    eyebrow: 'ANDROID · PC-98 / PC-88', hero: 'PC-98 と PC-88 を、\nAndroid で。', intro: 'ゲーム管理、タッチ操作、進行状況を一つの Android アプリに。ゲームを用意して、自分のペースで続きを楽しめます。',
    downloadApk: 'APK をダウンロード', getStarted: '使い始める', requirements: 'Android 8.0 以降 · ARM64', stable: '正式版', latest: '最新正式版', prerelease: 'プレリリース', all: 'すべて', source: 'ソースコード', releasePage: 'GitHub Release', notes: '更新内容', allNotes: 'すべての更新履歴', published: '公開日', package: 'パッケージ', size: 'ファイルサイズ', downloads: 'APK ダウンロード数', fileDownloads: 'ダウンロード数', synced: 'データ更新', syncedNote: 'GitHub のリリース情報を使用し、ダウンロード数は毎時更新します。', noStable: '正式版はまだありません', noRelease: '該当するバージョンはありません。', files: '公開ファイル', version: 'バージョン', channel: '種別', history: 'すべてのバージョン', viewNotes: '更新内容を読む', originalNotes: 'Release の原文を表示しています。',
    quickFacts: [['不足ディスクの追加', '必要なファイルを確認し、セーブを残してディスクを追加。'], ['タッチで操作', 'ピンチで拡大し、操作方法をゲームごとに設定。'], ['画面から続きを探す', 'サムネイルからのロード、取り消し、巻き戻しに対応。']],
    observed: [
      ['Chrome Paradise', 'D88 × 8', '不足ディスクを追加し、作成した HDI で冒頭の会話まで確認。'],
      ['High Reward', 'HDI', '日本語版と対応フォントを使った中国語版で開始メニューまで確認。'],
      ['雨月奇譚', 'FDI × 7', 'メニュー表示、ユーザーディスクの交換、クイックロードを確認。'],
      ['東京トワイライトバスターズ', 'FDI × 10', 'オリジナルのインストールディスクを HDI に展開し、最初の会話画面まで確認。']
    ],
    observedNote: '1.3 の記録は Android 11 仮想端末で表中の場面まで確認したものです。ファイルを抽出できない独自形式でも元のディスクで起動できる場合があります。',
    controlsTitle: 'ゲームに合わせたタッチ操作。', controlsIntro: 'マウス操作にはタッチパッド、キー操作にはスワイプ方向を使います。プレイ中にも切り替えられます。', demoLabel: '操作イメージ', mouse: 'タッチパッド', keys: 'スワイプキー', mouseHint: '右の領域でスライドしてカーソルを移動し、タップでクリックします。', keysHint: 'スワイプで方向を 1 回入力。420 ms 保持すると押し続け、離すと解除します。', demoIdle: 'スライド・タップしてみる', demoMove: '移動中', demoClick: '左クリック', demoSingle: '方向を 1 回入力', demoHold: '方向キーを保持', demoRelease: '解除しました', demoEnter: '確定キー', demoAccessible: 'タッチ操作のインタラクティブな説明', moreFeatures: 'すべての機能',
    startTitle: 'まずは一つのゲームから。', steps: [['ゲームを取り込む', 'イメージ、完全なフォルダー、ZIP を選択。複数ディスクをまとめて取り込めます。'], ['起動環境を確認', '起動ディスクと機種を選び、必要ならゲーム付属のフォントを指定します。'], ['遊んで、続きを再開', 'マウスかキー操作を選択。次回は保存したセッションから再開できます。']],
    currentUpdate: '最近の更新', docsLink: '使い方を読む', report: '動作状況を報告', platform: '機種', format: 'メディア', progress: '確認した進行状況', config: '設定とリソース', recordVersion: 'アプリ版', compatibilityIntro: '対応形式とゲームの動作状況を分けて記録します。各記録にアプリの版、確認した進行状況、必要な設定を示します。', supportedFormats: '対応イメージ形式', gameRecords: 'ゲームの確認記録', game: 'ゲーム', menuReached: 'メインメニューに到達', tauhidoNote: 'NFD R0 と原版 BIOS の N88-BASIC を使用。1.0 で CG、メニュー表示、タッチ操作を確認。1.1.0 のタイトルメニューでは、下方向に一度スワイプすると「ゲーム」から次の行の「ロード」に移動しました。', compatibilityFoot: '報告にはゲーム名、アプリ版、形式、端末、具体的な症状を記載してください。',
    featureGroups: [
      ['ゲーム管理と起動環境', 'タイトルをタップしてディスクと設定を管理。', ['機種別のライブラリを名前、お気に入り、分類、メディアで絞り込み。', 'イメージ、フォルダー、ZIP を取り込み、PC-98 の起動スクリプトと不足ディスクを確認。', '対応ゲームでは書き込み可能な HDI を作成。手動インストールも可能。']],
      ['進行状況とバックアップ', '前回の画面を見ながらステートを選択。', ['最大 3 回のロード取り消しと巻き戻しに対応。ディスクへの書き込みは維持。', 'ディスク、ステート、設定をまとめてバックアップし、別のコピーとして復元。', 'ピンチ操作による拡大、速度変更、画面保存に対応。']],
      ['ステート、再開、データ管理', '手動保存と自動セッションは別々の枠。', ['手動 6 枠、クイック 1 枠、自動 1 枠をストリーミング圧縮で保存。', 'バックグラウンド移行・通常終了で保存し、次回は再開か再起動を選択。', '実際のプレイ時間、ディスク書き出し、容量表示と一時ファイルの整理。']],
      ['ディスク、フォント、音声', 'よく使う調整をゲーム管理に集約。', ['プレイ中の交換・取り出し・セーブディスク作成。PC-88 の D88 内蔵複数ディスクにも対応。', 'ANEX86 / NP2 / FREECG98 BMP を内容から識別し、文字化けしたディスク名を修復。', 'OPNA リズム 6 音、SF2 MIDI、出力先切り替えと音声復帰。']],
      ['内蔵の数値変更機能', '数値の変化に合わせて候補を絞り込み。', ['8 / 16 / 32 ビット整数と BCD、既知値・未知値・範囲・変化量で検索。', '書き換え、固定、取り消し、候補ページ、既知アドレス追加、ゲーム別の変更表。', 'PC-98 の主・拡張 RAM、PC-88 の主・副 CPU RAM と拡張 Bank を区別。']]
    ],
    footer: 'Android 用 PC-88 / PC-98 エミュレーター', cores: 'M88・NP2kai ベース', license: 'ソースとライセンス', issues: '不具合の報告', guideTitle: 'ページ内目次', up: 'ページの先頭へ', notFound: 'ページが見つかりません。', backHome: 'ホームへ戻る'
  }
} as const;
