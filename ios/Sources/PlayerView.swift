import SwiftUI
import UIKit
import AVFoundation

import BackgroundTasks

final class OrientationDelegate: NSObject, UIApplicationDelegate {
    func application(_ application:UIApplication,didFinishLaunchingWithOptions options:[UIApplication.LaunchOptionsKey:Any]? = nil)->Bool {
        BGTaskScheduler.shared.register(forTaskWithIdentifier:ReleaseUpdates.job,using:.main){ task in
            let work=Task { @MainActor in
                ReleaseUpdates.shared.schedule()
                let success=await ReleaseUpdates.shared.check()
                task.setTaskCompleted(success:success && !Task.isCancelled)
            }
            task.expirationHandler={work.cancel()}
        }
        return true
    }
    static var mask = UIInterfaceOrientationMask.all
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask { Self.mask }
    static func apply(_ value: String) {
        mask = value == "LANDSCAPE" ? .landscape : value == "PORTRAIT" ? .portrait : .all
        if #available(iOS 16.0, *) {
            for case let scene as UIWindowScene in UIApplication.shared.connectedScenes { scene.windows.first?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations(); scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in } }
        } else { UIViewController.attemptRotationToDeviceOrientation() }
    }
}
final class GameDisplayController: UIViewController {
    let surface: TouchDisplay
    init(session: PlayerSession) {
        surface = TouchDisplay(session: session)
        super.init(nibName: nil, bundle: nil)
        surface.controller = self
    }
    required init?(coder: NSCoder) { return nil }
    override func loadView() { view = surface }
    override var prefersPointerLocked: Bool { surface.session?.pointerCaptured == true }
}

struct MetalSurface: UIViewControllerRepresentable {
    @ObservedObject var session: PlayerSession
    func makeUIViewController(context: Context) -> GameDisplayController { GameDisplayController(session: session) }
    func updateUIViewController(_ controller: GameDisplayController, context: Context) {
        let view = controller.surface
        let aspect = session.game.options["display_aspect"] ?? "4:3"
        if view.aspect != aspect || view.crtMode != session.crt {
            view.aspect = aspect
            view.crtMode = session.crt
            view.render()
        }
    }
    static func dismantleUIViewController(_ controller: GameDisplayController, coordinator: ()) { controller.surface.cancelInput() }
}
private struct CRTComparison: View {
    @ObservedObject var session: PlayerSession
    var body: some View {
        HStack {
            Picker("CRT 滤镜", selection: Binding(get: {session.crt}, set: session.changeCRT)) {
                Text("原画").tag(0); Text("柔和").tag(1); Text("经典").tag(2)
            }.pickerStyle(.segmented)
            Button("完成") { session.previewingCRT = false }.frame(minHeight: 44)
        }.padding(.horizontal, 12).padding(.vertical, 4).frame(maxWidth: 460)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
            .padding(8).frame(maxWidth: .infinity, alignment: .center)
    }
}
struct PlayerView: View {
    @ObservedObject var session: PlayerSession
    @EnvironmentObject private var library: LibraryStore
    @State private var exit = false
    @State private var reset = false
    @State private var position = CGPoint(x: 1, y: 0.9)
    @State private var drag = CGSize.zero
    @State private var dragOrigin: CGPoint?
    @State private var landscape = false
    @AppStorage("portraitQuickKeys") private var portraitKeys = true
    var body: some View {
        GeometryReader { geometry in
            ZStack(alignment: .bottomTrailing) {
                Color.black.ignoresSafeArea(); MetalSurface(session: session).ignoresSafeArea()
                if session.previewingCRT { CRTComparison(session: session) }
                else {
                if !landscape && !session.keyboardVisible && !session.toolsExpanded && session.game.options["display_aspect"] != "FILL" &&
                    geometry.size.height - geometry.size.width * 0.75 > 170 {
                    HStack {
                        if portraitKeys {
                            EmulatedKey(session: session, name: "Enter", code: 13).frame(width: 84).background(necSurface).cornerRadius(10)
                            EmulatedKey(session: session, name: "空格", code: 32).frame(width: 84).background(necSurface).cornerRadius(10)
                        }
                        Button { portraitKeys.toggle() } label: { Image(systemName: portraitKeys ? "chevron.down" : "chevron.up").padding(12) }
                            .accessibilityLabel(portraitKeys ? "收起快捷键" : "展开快捷键")
                    }.frame(maxWidth: .infinity).padding(.bottom, 26)
                }
                if session.keyboardVisible { KeyboardOverlay(session: session).frame(width: min(360, geometry.size.width - 16), height: min(geometry.size.height * (landscape ? 0.8 : 0.48), 400)).padding(.bottom, 65).padding(.trailing, 8) }
                if session.mouseMode && !session.keyboardVisible { HStack { mouseButton("左键", 1); mouseButton("右键", 2) }.frame(maxWidth: .infinity, alignment: .leading).padding(8) }
                if session.busy || session.closing { VStack { ProgressView(); Text(session.closing ? "正在保存并退出…" : session.message) }.padding(20).background(necSurface.opacity(0.95)).cornerRadius(15).frame(maxWidth: .infinity, maxHeight: .infinity) }
                toolWheel(geometry)
                if session.pointerCaptured {
                    Button("释放鼠标") { session.releasePointer() }.buttonStyle(.bordered)
                        .background(.regularMaterial, in: Capsule()).padding(8)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                }
                if !session.message.isEmpty && !session.busy && !session.closing { Text(session.message).font(.caption).padding(10).background(necSurface.opacity(0.9)).cornerRadius(10).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top).padding(.top, 8).allowsHitTesting(false) }
                }
            }.onAppear { landscape = geometry.size.width > geometry.size.height; loadPosition(); OrientationDelegate.apply(session.game.options["display_orientation"] ?? "AUTO") }
                .onChange(of: geometry.size) { size in session.cancelTouches?(); session.toolsExpanded = false; landscape = size.width > size.height; loadPosition() }
        }
        .statusBar(hidden: true).preferredColorScheme(.dark).tint(necAccent)
        .sheet(item: $session.panel) { panel in NavigationView { panelView(panel).toolbar { ToolbarItem(placement: .navigationBarTrailing) { Button("返回游戏") { session.panel = nil }.disabled(session.busy || library.busy || session.memoryBusy) } } }.navigationViewStyle(.stack).interactiveDismissDisabled(session.busy || library.busy || session.memoryBusy)
            .alert("操作未完成", isPresented: showingError(inPanel: true)) { errorActions } message: { Text(session.error ?? "") } }
        .alert("操作未完成", isPresented: showingError(inPanel: false)) { errorActions } message: { Text(session.error ?? "") }
        .onDisappear { session.cancelTouches?(); OrientationDelegate.apply("AUTO"); if !session.closing { session.stop() } }
        .onReceive(session.store.$error) { value in if let value = value { session.error = value; session.store.error = nil } }
    }
    private func showingError(inPanel: Bool) -> Binding<Bool> { Binding(get: { session.error != nil && (session.panel != nil) == inPanel }, set: { if !$0 { session.error = nil } }) }
    @ViewBuilder private var errorActions: some View {
        if session.error?.hasPrefix("退出保存未完成") == true { Button("重试退出") { session.error = nil; session.stop() }; Button("退出但不保存", role: .destructive) { session.error = nil; session.stop(save: false) } }
        if !session.ready { Button("返回游戏库") { session.error = nil; session.stop(save: false) } }
        Button("知道了", role: .cancel) { session.error = nil }
    }
    @ViewBuilder private func panelView(_ panel: PlayerPanel) -> some View {
        switch panel {
        case .menu:
            Form {
                Section { Text(session.game.name).font(.headline); Text("本次 \(duration(session.elapsed)) · 累计 \(duration(session.game.playMillis + session.elapsed))").font(.caption) }
                Button(session.userPaused ? "继续运行" : "暂停") { session.userPaused.toggle(); session.panel = nil }
                Button("即时存档 / 读档") { session.panel = .states }
                Button("撤销读档 / 倒带") { session.panel = .history }
                Button("数值修改器") { session.panel = .memory }
                Button("Debug · 运行调试") { session.panel = .debug }.disabled(!session.ready)
                Button("更换 / 取出磁盘") { session.focusedDrive = nil; session.panel = .disks }
                Picker("运行速度", selection: Binding(get: { session.speed }, set: session.changeSpeed)) {
                    ForEach([50, 100, 150, 200], id: \.self) {
                        Text("\($0)%").tag($0)
                    }
                    Text("全速（静音）").tag(0)
                }.pickerStyle(.menu).disabled(library.busy)
                Button("屏幕方向与画面") { session.panel = .display }
                Button("操作方式 / 鼠标") { session.panel = .input }
                Button("本游戏音源设置") { session.panel = .sound }
                Button("自定义工具球") { session.panel = .tools }
                if session.game.platform == 98 { Button("DOS 文件访问与启动诊断") { session.panel = .diagnostics } }
                Button("提交磁盘写入") { NECBridge.flush(); session.message = "磁盘写入已提交" }
                Button("恢复声音输出") { NECBridge.audioChanged(); session.message = "正在重建音频输出" }
                Button("保存游戏截图") { capture(cover: false) }
                Button("将当前画面设为封面") { capture(cover: true) }
                DisclosureGroup("实际音频输出与机器配置") { Text(NECBridge.audioInfo()).font(.caption); Text(AVAudioSession.sharedInstance().currentRoute.outputs.map(\.portName).joined(separator: " / ")).font(.caption); Text(session.machineInfo).font(.caption) }
                Button("复位机器", role: .destructive) { reset = true }
                    .confirmationDialog("复位机器？", isPresented: $reset, titleVisibility: .visible) { Button("复位", role: .destructive) { session.reset() }; Button("取消", role: .cancel) {} } message: { Text("未保存的机器进度会丢失。") }
                Button("退出游戏", role: .destructive) { exit = true }
                    .confirmationDialog("退出游戏？", isPresented: $exit, titleVisibility: .visible) { Button("保存并退出") { session.panel = nil; session.stop() }; Button("继续游玩", role: .cancel) {} }
            }.navigationTitle("游戏菜单")
        case .states: StateSlotsView(session: session)
        case .history: HistoryView(session: session)
        case .memory: MemoryPanel(session: session)
        case .debug: RuntimeDebug(session: session)
        case .diagnostics: RuntimeDiagnostics(session: session)
        case .tools:
            Form {
                NavigationLink("编辑本游戏布局") { ToolRingEditor(store: library, game: session.game) { session.game.input.toolRing = $0 } }
                NavigationLink("编辑全局布局") { ToolRingEditor(store: library, game: nil) { _ in session.objectWillChange.send() } }
                Button("打开游戏菜单") { session.panel = .menu }
            }.navigationTitle("自定义工具球")
        case .disks: RuntimeDisksView(session: session)
        case .input: InputSettingsView(session: session)
        case .sound: PlayerSoundView(session: session)
        case .display:
            Form {
                Button("CRT 滤镜 · " + ["原画","柔和","经典"][session.crt]) {
                    session.previewingCRT = true
                    session.panel = nil
                }
                Text("在暂停的画面上切换对比，选择按游戏保存。").font(.caption)
                Button("还原缩放与位置") {
                    session.display?.magnification = 1; session.display?.pan = .zero; session.display?.render()
                }
                Text("用双指捏合缩放，放大后双指平移画面。截图和封面始终使用原画面。").font(.caption)
                Picker("屏幕方向", selection: Binding(get: { session.game.options["display_orientation"] ?? "AUTO" }, set: { value in session.game.options["display_orientation"] = value; OrientationDelegate.apply(value); saveOption("display_orientation", value) })) { Text("自动旋转").tag("AUTO"); Text("固定横屏").tag("LANDSCAPE"); Text("固定竖屏").tag("PORTRAIT") }
                Picker("画面比例", selection: Binding(get: { session.game.options["display_aspect"] ?? "4:3" }, set: { value in session.game.options["display_aspect"] = value; saveOption("display_aspect", value) })) { Text("4:3").tag("4:3"); Text("原始像素比例").tag("NATIVE"); Text("填满屏幕").tag("FILL"); Text("整数缩放").tag("INTEGER") }
            }.navigationTitle("画面设置")
        case .keyboard: KeyboardOverlay(session: session)
        }
    }
    private func saveOption(_ key: String, _ value: String) { let game = session.game; session.store.queue.async { try? session.store.files.update(game.id, platform: game.platform) { $0.options[key] = value } } }
    private func capture(cover: Bool) {
        guard let data = session.display?.snapshotPNG() else { session.error = "未能取得当前画面"; return }
        let game = session.game
        session.store.perform("正在保存画面…", operation: {
            try session.store.files.savePicture(data, game: game, cover: cover)
        }) { _ in
            session.message = cover ? "已设为游戏封面" : "截图已保存到游戏相册"
            session.panel = nil
        }
    }
    private func loadPosition() { let key = landscape ? "wheel.landscape" : "wheel.portrait"; position = CGPoint(x: UserDefaults.standard.object(forKey: key + ".x") as? Double ?? 1, y: UserDefaults.standard.object(forKey: key + ".y") as? Double ?? 0.9) }
    private func toolWheel(_ geometry: GeometryProxy) -> some View {
        let width = geometry.size.width, height = geometry.size.height, expanded = session.toolsExpanded
        let diameter = min(272.0, min(width - geometry.safeAreaInsets.leading - geometry.safeAreaInsets.trailing, height - geometry.safeAreaInsets.top - geometry.safeAreaInsets.bottom) - 16)
        let radius = expanded ? diameter / 2 : 24
        let baseX = dragOrigin?.x ?? (position.x < 0.5 ? 32 + geometry.safeAreaInsets.leading : width - 32 - geometry.safeAreaInsets.trailing)
        let baseY = dragOrigin?.y ?? (geometry.safeAreaInsets.top + 32 + position.y * max(1, height - 64 - geometry.safeAreaInsets.top - geometry.safeAreaInsets.bottom))
        let centerX = max(radius + 8 + geometry.safeAreaInsets.leading, min(width - radius - 8 - geometry.safeAreaInsets.trailing, baseX + drag.width))
        let centerY = max(radius + 8 + geometry.safeAreaInsets.top, min(height - radius - 8 - geometry.safeAreaInsets.bottom, baseY + drag.height))
        return ZStack {
            if expanded {
                Circle().fill(necBackground.opacity(0.94)).frame(width: diameter, height: diameter)
                ForEach(0..<8) { index in
                    let angle = Double(index) * Double.pi / 4 - Double.pi / 2, distance = (diameter - 56) / 2 - 8
                    let action = ToolRing.effective(session.game)[index]
                    if action != "empty" {
                        wheelAction(action).frame(width: 56, height: 56).background(necSurface).clipShape(Circle()).offset(x: cos(angle) * distance, y: sin(angle) * distance)
                    }
                }
            }
            Button { session.toolsExpanded.toggle() } label: { Text(expanded ? "×" : "≡").font(.system(size: expanded ? 30 : 24, weight: .bold)).frame(width: expanded ? 68 : 48, height: expanded ? 68 : 48).background(necSurface.opacity(expanded ? 0.95 : 0.6)).clipShape(Circle()) }
                .accessibilityLabel(expanded ? "收起工具栏" : "展开工具栏")
                .simultaneousGesture(LongPressGesture(minimumDuration: 0.55, maximumDistance: 10).onEnded { _ in
                    session.toolsExpanded = false; session.panel = .tools
                })
                .highPriorityGesture(DragGesture(minimumDistance: 12).onChanged { value in if dragOrigin == nil { dragOrigin = CGPoint(x: centerX, y: centerY) }; session.toolsExpanded = false; drag = value.translation }.onEnded { value in
                    let origin = dragOrigin ?? CGPoint(x: centerX, y: centerY)
                    position.x = origin.x + value.translation.width < width / 2 ? 0 : 1; position.y = max(0, min(1, (origin.y + value.translation.height - geometry.safeAreaInsets.top - 32) / max(1, height - 64 - geometry.safeAreaInsets.top - geometry.safeAreaInsets.bottom))); drag = .zero; dragOrigin = nil
                    let key = landscape ? "wheel.landscape" : "wheel.portrait"; UserDefaults.standard.set(Double(position.x), forKey: key + ".x"); UserDefaults.standard.set(Double(position.y), forKey: key + ".y")
                })
        }.frame(width: diameter, height: diameter).position(x: centerX, y: centerY).foregroundColor(.white).disabled(!session.ready || session.busy || session.closing || library.busy)
    }
    @ViewBuilder private func wheelAction(_ id: String) -> some View {
        let title = ToolRing.labels[id] ?? "菜单"
        if id.hasPrefix("k"), let code = Int(id.dropFirst()) {
            EmulatedKey(session: session, name: title, code: code)
        } else if id == "input" {
            Button(session.mouseMode ? "鼠标" : session.mouseSuggested ? "试用鼠标" : "按键") { session.toggleInput() }
                .font(.caption).highPriorityGesture(LongPressGesture().onEnded { _ in session.toolsExpanded = false; session.panel = .input })
        } else {
            Button(title) { performTool(id) }.font(.caption).lineLimit(2).minimumScaleFactor(0.8)
        }
    }
    private func performTool(_ id: String) {
        session.toolsExpanded = false
        switch id {
        case "save", "load": session.state(7, load: id == "load")
        case "keyboard": session.cancelTouches?(); session.keyboardVisible.toggle()
        case "disks", "driveA", "driveB":
            session.focusedDrive = id == "disks" ? nil : (id == "driveA" ? 0 : 1)
            session.panel = .disks
        case "states": session.panel = .states
        case "pause": session.userPaused.toggle()
        case "speed":
            let speeds = [50,100,150,200,0]
            let next = speeds[((speeds.firstIndex(of: session.speed) ?? 1) + 1) % speeds.count]
            session.changeSpeed(next); session.message = next == 0 ? "全速（静音）" : "速度 \(next)%"
        case "shot": capture(cover: false)
        case "rewind": session.restoreLatest(StateStore.rewind)
        case "undo": session.restoreLatest(StateStore.undo)
        case "previous": session.previousDisk()
        case "user": session.changeUserDisk()
        default: session.panel = .menu
        }
    }
    private func mouseButton(_ name: String, _ mask: Int) -> some View {
        Text(name).font(.caption).padding(12).background(necSurface.opacity(0.85)).cornerRadius(10).gesture(DragGesture(minimumDistance: 0).onChanged { _ in if session.interactive { session.mouseButtons |= mask; session.sendMouse() } }.onEnded { _ in session.mouseButtons &= ~mask; session.sendMouse() })
    }
}

struct EmulatedKey: View {
    @ObservedObject var session: PlayerSession
    let name: String; let code: Int; var sticky = false
    @State private var down = false
    @State private var holdDirection: DispatchWorkItem?
    private var shortDirection: Bool { session.game.platform==98 && (273...276).contains(code) && session.game.options["startup_direction_frames"] != "8" }
    var body: some View {
        Text(name).font(.system(size: 12)).foregroundColor(session.modifiers.contains(code) || down ? necAccent : .white).frame(maxWidth: .infinity, minHeight: 38)
            .background(down ? necAccent.opacity(0.2) : Color.clear).contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { _ in
                guard session.interactive, !down else { return }; down = true
                if !sticky {
                    NECBridge.key(code, down: true)
                    if shortDirection {
                        NECBridge.key(code,down:false)
                        let hold=DispatchWorkItem{if down && session.interactive{NECBridge.key(code,down:true)}}
                        holdDirection=hold; DispatchQueue.main.asyncAfter(deadline:.now()+0.42,execute:hold)
                    }
                }
            }.onEnded { _ in
                holdDirection?.cancel(); holdDirection=nil
                if sticky && down { if session.modifiers.contains(code) { session.modifiers.remove(code); NECBridge.key(code, down: false) } else { session.modifiers.insert(code); NECBridge.key(code, down: true) } }
                else { NECBridge.key(code, down: false) }; down = false
            }).onDisappear { holdDirection?.cancel(); if down || (sticky && session.modifiers.contains(code)) { NECBridge.key(code, down: false); session.modifiers.remove(code); down = false } }
    }
}
struct KeyboardOverlay: View {
    @ObservedObject var session: PlayerSession
    private func row(_ names: [String], _ codes: [Int], sticky: Bool = false) -> some View {
        HStack(spacing: 2) { ForEach(names.indices, id: \.self) { index in EmulatedKey(session: session, name: names[index], code: codes[index], sticky: sticky).background(necSurface).cornerRadius(5) } }
    }
    var body: some View {
        ScrollView { VStack(spacing: 3) {
            if session.game.input.fullKeyboard {
                ForEach(["1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm"], id: \.self) { letters in row(letters.map { String($0).uppercased() }, letters.unicodeScalars.map { Int($0.value) }) }
                row(["@", "[", "]", "\\", "-", "^", ":", ";", ",", ".", "/", "_"], [64,91,93,92,45,94,58,59,44,46,47,95])
            }
            row(["Esc","F1","F2","F3","F4","F5"], [27,282,283,284,285,286])
            if session.game.platform == 88 && !session.game.input.fullKeyboard { row((0...9).map(String.init), Array(48...57)) }
            if session.game.input.fullKeyboard { row(["F6","F7","F8","F9","F10"], [287,288,289,290,291]) }
            row(["←","↑","↓","→","空格","Enter"], [276,273,274,275,32,13]); row(["SHIFT","CTRL","KANA"], [304,306,302], sticky: true)
            row(["BS","TAB","STOP"], [8,9,19])
            Button(session.game.input.fullKeyboard ? "精简键盘" : "完整键盘") { NECBridge.releaseKeys(); session.modifiers.removeAll(); session.game.input.fullKeyboard.toggle(); session.persistInput() }.font(.caption).padding(8)
        }.padding(5) }.background(necBackground.opacity(0.92)).cornerRadius(12)
    }
}
