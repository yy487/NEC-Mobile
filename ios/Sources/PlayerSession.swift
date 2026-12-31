import Foundation
import Combine
import UIKit
import AVFoundation

enum PlayerPanel: String, Identifiable { case menu, states, history, disks, input, keyboard, sound, display, memory, diagnostics, debug, tools; var id: String { rawValue } }
final class PlayerSession: ObservableObject, Identifiable {
    let id = UUID()
    unowned let store: LibraryStore
    @Published var game: Game
    @Published var ready = false
    @Published var busy = true
    @Published var closing = false
    @Published var userPaused = false { didSet { applyPause() } }
    @Published var foreground = true { didSet { applyPause(); if !foreground { saveAutomatic() } } }
    @Published var panel: PlayerPanel? {
        didSet {
            if panel != .debug && debugLive { debugLive = false }
            applyPause()
        }
    }
    @Published var debugLive = false { didSet { applyPause() } }
    @Published var previewingCRT = false { didSet { applyPause() } }
    @Published var keyboardVisible = false { didSet { if keyboardVisible { releasePointer() } } }
    @Published var toolsExpanded = false { didSet { if toolsExpanded { releasePointer() } } }
    @Published var pointerCaptured = false
    private var detectCDMouse = false
    @Published var message = "正在准备游戏…"
    @Published var error: String?
    @Published var elapsed: Int64 = 0
    @Published var machineInfo = ""
    @Published var mouseSuggested = false
    @Published private(set) var previousDisks: [Int: DiskRef] = [:]
    @Published var focusedDrive: Int?
    private var lastDrive = 1
    var userDisk: DiskRef? {
        let item = game.media.first { $0.file == game.userDisk && !$0.hard } ?? game.media.first { $0.role == "save" }
        return item.map { DiskRef(file: $0.file) }
    }
    func changeUserDisk() {
        if let disk = userDisk { mount(1, ref: disk) }
        else { focusedDrive = 1; panel = .disks }
    }
    func previousDisk() {
        let drive = previousDisks[lastDrive] != nil ? lastDrive : 1 - lastDrive
        if let ref = previousDisks[drive] { mount(drive, ref: ref) }
        else { focusedDrive = nil; panel = .disks }
    }
    @Published var modifiers = Set<Int>()
    private var timer: Timer?
    private var observers: [NSObjectProtocol] = []
    private var appliedPause = true
    private var audioInterrupted = false
    private var autoSaving = false
    private var revision: Int64 = 0
    private var savedRevision: Int64 = -1 // Accessed on store.queue.
    private var restoredSlot: Int?
    private var started = false
    private var everRunning = false
    private var runningSince: TimeInterval?
    private var accumulated: TimeInterval = 0
    private var lastCheckpoint: TimeInterval = 0
    private var rewindAt: Int64 = 10_000
    @Published private(set) var recording = false
    @Published var rewindEnabled = false
    @Published var memoryBusy = false
    func memoryChanged() { revision += 1 }
    private let playSession = UUID().uuidString
    var cancelTouches: (() -> Void)?
    weak var display: NECDisplayView?
    func releasePointer() { (display as? TouchDisplay)?.releasePointer() }
    var hardwareButtons = 0
    var mouseButtons = 0
    var gestureButtons = 0
    var allButtons: Int { mouseButtons | gestureButtons | hardwareButtons }
    func sendMouse(_ x: Int = 0, _ y: Int = 0) {
        if interactive { NECBridge.mouseX(x, y: y, buttons: allButtons) }
    }
    var crt: Int { min(2, max(0, game.crtMode ?? 0)) }
    func changeCRT(_ value: Int) {
        game.crtMode = value
        let current = game
        store.queue.async {
            do { try self.store.files.update(current.id, platform: current.platform) { $0.crtMode = value } }
            catch { DispatchQueue.main.async { self.error = error.localizedDescription } }
        }
    }
    var mouseMode: Bool {
        if game.input.mode == "auto" { return store.files.schema.presets.first { $0.id == game.input.preset }?.mouse ?? (game.input.last == "mouse") }
        return game.input.mode == "mouse"
    }
    var suggestedPreset: String? {
        let title = game.name.precomposedStringWithCompatibilityMapping.lowercased()
            .replacingOccurrences(of: #"\([^)]*\)|\[[^]]*\]|【[^】]*】"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"[\s_☆・·]"#, with: "", options: .regularExpression)
        if game.platform == 98 && ["妖刀伝説", "妖刀传说", "youtoudensetsu"].contains(title) { return "keypad-enter" }
        if game.platform == 88 && ["カサブランカに愛を", "casablanca"].contains(title) { return "text" }
        return nil
    }
    var interactive: Bool { ready && !appliedPause && !busy && !closing && panel == nil && !previewingCRT }
    var canInspect: Bool { ready && foreground && !busy && !autoSaving && !closing && !audioInterrupted && panel == .debug }
    func stepped() { revision += 1; everRunning = true }
    init(store: LibraryStore, game: Game, restoreSlot: Int?) {
        self.store = store; self.game = game; restoredSlot = restoreSlot
        detectCDMouse = game.played == nil && game.input.mode == "auto" && game.input.preset.isEmpty && game.optical != nil
        rewindEnabled = UserDefaults.standard.bool(forKey: "rewind." + game.id)
    }
    deinit { timer?.invalidate(); observers.forEach { NotificationCenter.default.removeObserver($0) } }
    func begin() {
        guard !started && !closing else { return }; started = true
        UIApplication.shared.isIdleTimerDisabled = true
        observers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] note in
            guard let self = self else { return }
            if let reason = note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt, reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { self.userPaused = true; self.message = "耳机已断开，游戏已暂停" }
            NECBridge.audioChanged()
        })
        observers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            guard let self = self else { return }; let type = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            self.audioInterrupted = type == AVAudioSession.InterruptionType.began.rawValue
            if !self.audioInterrupted {
                let options = AVAudioSession.InterruptionOptions(rawValue:note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0)
                if !options.contains(.shouldResume) {self.userPaused=true}
            }
            self.applyPause()
            if !self.audioInterrupted { NECBridge.audioChanged() }
        })
        observers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.mediaServicesWereResetNotification, object: nil, queue: .main) { _ in NECBridge.audioChanged() })
        timer = Timer.scheduledTimer(withTimeInterval: 0.7, repeats: true) { [weak self] _ in self?.tick() }
        open(game, slot: restoredSlot)
    }
    private func open(_ original: Game, slot: Int?) {
        previousDisks.removeAll()
        busy = true; ready = false; applyPause()
        store.queue.async {
            do {
                let configured = try slot.map { try self.store.files.restored(original, slot: $0) } ?? original
                try self.store.files.prepare(configured,restoring:slot != nil)
                DispatchQueue.main.async { self.message = "正在启动游戏…" }
                let first = configured.hardDisk ?? configured.floppyA
                let result = NECBridge.start(configured.platform, directory: self.store.files.directory(configured).path,
                    first: try self.store.files.path(configured, first), second: try self.store.files.path(configured, configured.floppyB),
                    mode: configured.mode, firstIndex: first?.index ?? 0, secondIndex: configured.floppyB?.index ?? 0)
                try checked(result)
                let deadline = ProcessInfo.processInfo.systemUptime + 45
                while NECBridge.startupState() == 1 && ProcessInfo.processInfo.systemUptime < deadline { Thread.sleep(forTimeInterval: 0.02) }
                guard NECBridge.startupState() == 2 else { throw NECError(message: NECBridge.startupError().isEmpty ? "内核启动超时" : NECBridge.startupError()) }
                if let slot = slot { DispatchQueue.main.async { self.message = "正在恢复上次进度…" }; try StateStore(self.store.files.directory(configured)).load(slot) }
                try self.store.files.update(original.id, platform: original.platform) { $0.played = Date(); $0.lastMachineInfo = NECBridge.machineInfo() }
                DispatchQueue.main.async { self.game = configured; self.machineInfo = NECBridge.machineInfo(); self.busy = false; self.ready = true; self.message = ""; self.applyPause() }
            } catch {
                NSLog("NEC startup error: %@",error.localizedDescription)
#if NEC_FLOW_CHECK
                let diagnostic=self.store.files.root.deletingLastPathComponent().appendingPathComponent("ios-startup-error.txt")
                try? Data((original.name+"\n"+error.localizedDescription+"\n"+NECBridge.startupError()).utf8).write(to:diagnostic,options:.atomic)
#endif
                NECBridge.stop(); DispatchQueue.main.async { self.busy = false; self.error = error.localizedDescription; self.message = "启动未完成" }
            }
        }
    }
    private func updateTime(_ running: Bool) {
        let now = ProcessInfo.processInfo.systemUptime
        if running && runningSince == nil { runningSince = now }
        if !running, let since = runningSince { accumulated += max(0, now - since); runningSince = nil }
        elapsed = Int64((accumulated + (runningSince.map { max(0, now - $0) } ?? 0)) * 1000)
    }
    func applyPause() {
        let hold = panel == .debug ? !debugLive : (userPaused || panel != nil)
        let paused = hold || previewingCRT || !foreground || busy || autoSaving || !ready || closing || audioInterrupted
        if paused {
            mouseButtons = 0; gestureButtons = 0; hardwareButtons = 0
            cancelTouches?(); modifiers.removeAll()
        }
        if ready && paused != appliedPause { NECBridge.pause(paused); if !paused { revision += 1; everRunning = true } }
        appliedPause = paused; updateTime(!paused && panel == nil)
    }
    private func tick() {
        guard !closing else { return }; updateTime(interactive)
        if detectCDMouse && interactive && game.optical != nil && NECBridge.mouseActive() {
            if game.input.mode != "auto" || !game.input.preset.isEmpty || mouseMode { detectCDMouse = false }
            else if let surface = display as? TouchDisplay, !surface.inputInUse && !toolsExpanded && !keyboardVisible {
                detectCDMouse = false
                cancelTouches?(); NECBridge.releaseKeys()
                game.input.last = "mouse"; persistInput()
                let hint = "已检测到鼠标 · 轻触左击，双指右击"
                message = hint
                DispatchQueue.main.asyncAfter(deadline: .now()+3) { [weak self] in
                    if self?.message == hint { self?.message = "" }
                }
            }
        }
        mouseSuggested = !mouseMode && game.input.mode == "auto" && game.input.preset.isEmpty && suggestedPreset == nil && (game.mouseSuggestion == true || NECBridge.mouseActive())
        let warning = NECBridge.takeWarning(); if !warning.isEmpty { message = warning == "Sound BIOS ROM missing" ? "需要声卡 BIOS 的游戏请导入 sound86.rom 或 sound.rom" : warning }
        if ProcessInfo.processInfo.systemUptime - lastCheckpoint >= 60 { lastCheckpoint = ProcessInfo.processInfo.systemUptime; checkpoint() }
        if interactive && rewindEnabled && !recording && elapsed >= rewindAt {
            rewindAt = elapsed + 10_000
            recording = true
            let game = game, preview = display?.snapshotPNG()
            store.queue.async {
                let result = Result { try StateStore(self.store.files.directory(game)).checkpoint(preview: preview) }
                DispatchQueue.main.async {
                    self.recording = false
                    if case .failure(let issue) = result {
                        self.rewindEnabled = false
                        self.message = "倒带已暂停。\(issue.localizedDescription)"
                    }
                }
            }
        }
    }
    func setRewind(_ enabled: Bool) {
        rewindEnabled = enabled
        rewindAt = elapsed + 10_000
        UserDefaults.standard.set(enabled, forKey: "rewind." + game.id)
    }
    func restoreLatest(_ group: [Int]) {
        guard !recording else { message = "正在记录倒带，请稍候"; return }
        if let item = StateStore(store.files.directory(game)).history(group).first { state(item.0, load: true) }
        else { panel = .history }
    }
    private func checkpoint() {
        let time = elapsed, game = game, session = playSession
        store.queue.async {
            do { try self.store.files.update(game.id, platform: game.platform) { current in
                let previous = current.lastPlaySession == session ? current.lastPlayMillis : 0
                current.playMillis += max(0, time - previous); current.lastPlaySession = session; current.lastPlayMillis = max(previous, time)
            } } catch { DispatchQueue.main.async { self.message = "游玩时长记录未完成" } }
        }
    }
    func persistInput() {
        let input = game.input, game = game
        store.queue.async { try? self.store.files.update(game.id, platform: game.platform) { $0.input = input } }
    }
    func toggleInput() {
        detectCDMouse = false
        cancelTouches?(); NECBridge.releaseKeys(); game.input.last = mouseMode ? "keys" : "mouse"; game.input.mode = game.input.last; persistInput()
    }
    func saveAutomatic() {
        guard ready && everRunning && !closing && !autoSaving else { return }; checkpoint(); autoSaving = true; applyPause()
        let game = game, revision = revision, preview = display?.snapshotPNG()
        var task = UIBackgroundTaskIdentifier.invalid
        func endTime() {
            guard task != .invalid else {return}
            let finished=task;task = .invalid;UIApplication.shared.endBackgroundTask(finished)
        }
        task = UIApplication.shared.beginBackgroundTask(withName:"NEC session save",expirationHandler:endTime)
        store.queue.async {
            var message: String?
            if self.savedRevision != revision {
                do { try StateStore(self.store.files.directory(game)).save(0, preview: preview); self.savedRevision = revision }
                catch { message = error.localizedDescription }
            }
            DispatchQueue.main.async { self.autoSaving = false; endTime(); if let message = message { self.error = "自动存档未完成：\(message)" }; self.applyPause() }
        }
    }
    func state(_ slot: Int, load: Bool) {
        guard ready && !busy && !closing else { return }; busy = true; panel = nil; message = load ? "正在读取…" : "正在保存…"; applyPause()
        let game = game, preview = display?.snapshotPNG()
        store.queue.async {
            do {
                let slots = StateStore(self.store.files.directory(game))
                if load { try slots.loadWithUndo(slot, preview: preview) } else { try slots.save(slot, preview: preview) }
                DispatchQueue.main.async { if load { self.revision += 1; self.previousDisks.removeAll() }; self.busy = false; self.message = (load ? "已读取 · " : "已保存 · ") + StateStore.title(slot); self.applyPause() }
            } catch is StateNeedsRestart {
                do {
                    _ = try self.store.files.restored(game,slot:slot)
                    try StateStore(self.store.files.directory(game)).save(slot == 0 ? 8 : 0, preview: preview)
                    NECBridge.stop(); DispatchQueue.main.async { self.ready = false; self.open(game, slot: slot) }
                } catch { DispatchQueue.main.async { self.busy=false; self.error=error.localizedDescription; self.applyPause() } }
            } catch { DispatchQueue.main.async { self.busy = false; self.error = error.localizedDescription; self.applyPause() } }
        }
    }
    func removeState(_ slot: Int) {
        let game = game; store.perform("正在删除存档…", operation: { try StateStore(self.store.files.directory(game)).remove(slot) }) { _ in self.objectWillChange.send() }
    }
    func mountedDisk(_ drive: Int) -> DiskRef? {
        let path = NECBridge.disk(drive)
        guard !path.isEmpty else { return nil }
        return DiskRef(file: (path as NSString).lastPathComponent, index: NECBridge.diskIndex(drive))
    }
    func mount(_ drive: Int, ref: DiskRef?) {
        guard !busy && ready && !closing, drive == 0 || drive == 1 else { return }
        let previous = mountedDisk(drive)
        if let ref = ref, mountedDisk(1 - drive) == ref { error = "这张盘已在另一台软驱中"; return }
        busy = true; applyPause(); let game = game
        store.queue.async {
            do {
                try checked(NECBridge.mount(drive, path: try self.store.files.path(game, ref), index: ref?.index ?? 0))
                DispatchQueue.main.async {
                    if let previous = previous, previous != ref { self.previousDisks[drive] = previous }
                    else if self.previousDisks[drive] == ref { self.previousDisks[drive] = nil }
                    self.lastDrive = drive
                    self.revision += 1; self.busy = false; self.message = ref == nil ? "磁盘已取出" : "磁盘已装入"; self.applyPause()
                }
            }
            catch { DispatchQueue.main.async { self.busy = false; self.error = error.localizedDescription; self.applyPause() } }
        }
    }
    func reset() { revision += 1; NECBridge.reset() }
    var speed: Int {
        game.options["host_fullspeed"] == "ON" ? 0 : (Int(game.options["host_speed"] ?? "100") ?? 100)
    }
    func changeSpeed(_ percent: Int) {
        let unlimited = percent == 0 ? "ON" : "OFF"
        let value = percent == 0 ? (game.options["host_speed"] ?? "100") : String(percent)
        game.options["host_fullspeed"] = unlimited
        game.options["host_speed"] = value
        NECBridge.speed(percent)
        let current = game
        store.perform("正在保存速度…", operation: {
            try self.store.files.update(current.id, platform: current.platform) {
                $0.options["host_fullspeed"] = unlimited
                $0.options["host_speed"] = value
            }
        })
    }
    func clickMouse(_ mask: Int) { NECBridge.mouseX(0, y: 0, buttons: allButtons | mask); sendMouse() }
    func stop(save: Bool = true) {
        guard !closing else { return }; closing = true; applyPause(); timer?.invalidate(); checkpoint(); let game = game, revision = revision, running = ready && everRunning
        let preview = save && running ? display?.snapshotPNG() : nil
        store.queue.async {
            do {
                if save && running && self.savedRevision != revision { try StateStore(self.store.files.directory(game)).save(0, preview: preview); self.savedRevision = revision }
                NECBridge.stop()
                DispatchQueue.main.async { UIApplication.shared.isIdleTimerDisabled = false; if self.store.player?.id == self.id { self.store.player = nil }; self.store.reload() }
            } catch { DispatchQueue.main.async { self.closing = false; self.userPaused = true; self.error = "退出保存未完成：\(error.localizedDescription)"; self.timer = Timer.scheduledTimer(withTimeInterval: 0.7, repeats: true) { [weak self] _ in self?.tick() }; self.applyPause() } }
        }
    }
}
