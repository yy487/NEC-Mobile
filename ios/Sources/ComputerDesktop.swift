import SwiftUI

private struct IconFrames: PreferenceKey {
    static let defaultValue: [String:CGRect] = [:]
    static func reduce(value: inout [String:CGRect], nextValue: () -> [String:CGRect]) {
        value.merge(nextValue()) { _, current in current }
    }
}

struct ComputerDesktop: View {
    @ObservedObject var store: LibraryStore
    let choose: ImportAction
    let present: (LibrarySheet) -> Void
    @AppStorage("desktopMode") private var desktop = true
    @State private var selection: String?
    @State private var window: Window?
    @State private var pointer = CGPoint(x: 100, y: 100)
    @State private var pointerOrigin: CGPoint?
    @State private var trackpad = false
    @State private var frames = [String:CGRect]()
    @State private var previousTap: TimeInterval = 0
    @State private var search = ""
    @State private var favorites = false
    @State private var about = false
    private static let wallpaper = UIImage(contentsOfFile: LibraryFiles.assets.appendingPathComponent("museum/desktop_coast.webp").path)
    private enum Window: String { case detail = "游戏管理", progress = "进度", management = "管理", settings = "设置", museum = "实机展厅", storage = "存储清理", updates = "最近更新" }
    private var selected: Game? { store.games.first { $0.id == selection } }
    private var canResume: Bool { selected.map { StateStore(store.files.directory($0)).hasAuto() } ?? false }
    private var games: [Game] {
        store.games.filter { game in
            (!favorites || game.favorite == true) && (search.isEmpty || game.name.localizedCaseInsensitiveContains(search)
                || game.category?.localizedCaseInsensitiveContains(search) == true || game.media.contains { $0.name.localizedCaseInsensitiveContains(search) })
        }
    }
    private func run(_ game: Game) {
        store.start(game, slot: StateStore(store.files.directory(game)).hasAuto() ? 0 : nil)
    }
    private func tap(_ id: String) {
        let now = ProcessInfo.processInfo.systemUptime
        if selection == id && now - previousTap < 0.42, let game = selected { run(game); previousTap = 0 }
        else { selection = id; previousTap = now }
    }
    var body: some View {
        ZStack {
            necBackground.ignoresSafeArea()
            if let wallpaper = Self.wallpaper {
                GeometryReader { geo in
                    Image(uiImage: wallpaper).resizable().scaledToFill().frame(width: geo.size.width,height: geo.size.height).clipped()
                }.ignoresSafeArea()
            }
            VStack(spacing: 8) {
                topBar
                if store.busy { ProgressView(store.progress).padding(8).background(.regularMaterial, in: Capsule()) }
                if let window = window {
                    VStack(spacing: 0) {
                        HStack {
                            Text(window.rawValue).font(.headline)
                            Spacer()
                            Button { self.window = nil } label: { Image(systemName: "xmark.circle.fill").font(.title2) }
                                .accessibilityLabel("返回游戏目录")
                        }.padding(10).background(necSurface)
                        NavigationView { content(window) }.navigationViewStyle(.stack).id(window)
                    }.clipShape(RoundedRectangle(cornerRadius: 12)).padding(.horizontal, 10)
                } else { desktopGrid }
                taskbar
            }
        }
        .onChange(of: store.platform) { _ in selection = nil; window = nil; search = ""; favorites = false }
        .onChange(of: store.games.map(\.id)) { ids in
            if window == .detail && selected == nil { window = nil }
            if let last = ids.last, !ids.contains(selection ?? "") { selection = last }
        }
        .alert("NEC Mobile", isPresented: $about) { Button("关闭") {} } message: {
            Text("iOS \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")\n作者 yy487\nPC-88 · M88    PC-98 · NP2kai")
        }
    }
    private var topBar: some View {
        HStack(spacing: 12) {
            Menu {
                Button("PC-98") { store.platform = 98 }
                Button("PC-88") { store.platform = 88 }
                Button("实机展厅") { window = .museum }
                Button("最近更新") { window = .updates }
                Button("存储清理") { window = .storage }
                Button("经典列表") { desktop = false }
                Button("关于 NEC Mobile") { about = true }
            } label: { Label("PC-\(store.platform)", systemImage: "desktopcomputer").font(.headline) }
            Spacer()
            if window == nil {
                Button { favorites.toggle() } label: { Image(systemName: favorites ? "star.fill" : "star") }
                Button { trackpad.toggle() } label: { Image(systemName: trackpad ? "cursorarrow.click.2" : "cursorarrow") }
                    .accessibilityLabel("触控板")
            }
            Menu {
                Button("选文件 / ZIP") { choose(.games, [.data], true) }
                Button("游戏文件夹") { choose(.games, [.folder], false) }
                Button("从本机目录导入") { choose(.games, [], false) }
                Button("还原游戏备份") { choose(.backup, [.data], false) }
            } label: { Image(systemName: "plus.circle.fill").font(.title2) }.accessibilityLabel("添加游戏")
        }.padding(.horizontal, 16).frame(height: 48).background(.thickMaterial)
    }
    private var desktopGrid: some View {
        VStack {
            HStack {
                Image(systemName: "magnifyingglass")
                TextField("搜索游戏 / 分类", text: $search)
                Text("\(games.count) 款").font(.caption)
            }.padding(10).background(.thinMaterial, in: RoundedRectangle(cornerRadius: 12)).padding(.horizontal)
            GeometryReader { geo in
                ZStack(alignment: .topLeading) {
                    ScrollView {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 84,maximum: 132),spacing: 12)], spacing: 16) {
                            ForEach(games) { game in
                                Button { tap(game.id) } label: {
                                    VStack(spacing: 5) {
                                        if let cover = UIImage(contentsOfFile: store.files.directory(game).appendingPathComponent("cover.png").path) {
                                            Image(uiImage: cover).resizable().scaledToFill().frame(width: 58,height: 48).clipped().cornerRadius(7)
                                        } else {
                                            Image(systemName: game.mediaType == 1 ? "externaldrive.fill" : "internaldrive.fill").font(.system(size: 36)).frame(height: 48)
                                        }
                                        Text(game.name).font(.caption.bold()).lineLimit(2).multilineTextAlignment(.center)
                                    }.foregroundColor(.white).shadow(radius: 3).frame(maxWidth: .infinity,minHeight: 96)
                                        .background(selection == game.id ? Color.blue.opacity(0.66) : Color.black.opacity(0.18)).cornerRadius(10)
                                }.buttonStyle(.plain)
                                    .background(GeometryReader { item in
                                        Color.clear.preference(key: IconFrames.self, value: [game.id:item.frame(in: .named("desktop"))])
                                    })
                            }
                        }.padding(.horizontal, 15)
                        if games.isEmpty { Text("从右上角添加游戏").padding().background(.thinMaterial, in: Capsule()) }
                    }
                    if trackpad {
                        Color.clear.contentShape(Rectangle()).gesture(trackpadGesture(geo.size))
                        Image(systemName: "cursorarrow").font(.title).foregroundColor(.white).shadow(radius: 2)
                            .offset(x: pointer.x,y: pointer.y).allowsHitTesting(false)
                    }
                }.coordinateSpace(name: "desktop").onPreferenceChange(IconFrames.self) { frames = $0 }
            }
            if let game = selected {
                HStack {
                    Text(game.name).font(.callout.bold()).lineLimit(1)
                    Spacer()
                    Button("详情") { window = .detail }
                    Button(canResume ? "继续" : "运行") { run(game) }.buttonStyle(.borderedProminent)
                }.padding(10).background(.thickMaterial, in: RoundedRectangle(cornerRadius: 12)).padding(.horizontal)
            }
        }
    }
    private func trackpadGesture(_ size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 0).onChanged { value in
            let start = pointerOrigin ?? pointer
            pointerOrigin = start
            pointer = CGPoint(x: min(max(0, size.width-12), max(0, start.x + 1.45 * value.translation.width)),
                              y: min(max(0, size.height-16), max(0, start.y + 1.45 * value.translation.height)))
        }.onEnded { value in
            pointerOrigin = nil
            if hypot(value.translation.width,value.translation.height) < 7, let id = frames.first(where: { $0.value.contains(pointer) })?.key { tap(id) }
        }
    }
    private var taskbar: some View {
        HStack {
            shortcut("游戏库", "square.grid.2x2", nil); shortcut("进度", "clock", .progress)
            shortcut("管理", "tray.full", .management); shortcut("设置", "gearshape", .settings)
        }.padding(.vertical,8).background(.thickMaterial)
    }
    private func shortcut(_ name: String, _ icon: String, _ target: Window?) -> some View {
        Button { window = target } label: {
            VStack(spacing: 4) { Image(systemName: icon); Text(name).font(.caption2) }
                .frame(maxWidth: .infinity).foregroundColor(window == target ? necAccent : .white)
        }
    }
    @ViewBuilder private func content(_ window: Window) -> some View {
        switch window {
        case .detail: if let selected = selected { GameDetailView(store: store, initial: selected, choose: choose, present: present) }
        case .progress: GameProgressView(store: store)
        case .management: ManagementView(store: store, choose: choose, present: present)
        case .settings: PlatformSettingsView(store: store, choose: choose)
        case .museum: MachineExhibit(platform: store.platform)
        case .storage: StorageView(store: store)
        case .updates: UpdatesView()
        }
    }
}
