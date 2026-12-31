import SwiftUI
import UniformTypeIdentifiers
import OSLog

let necBackground = Color(red: 22/255, green: 27/255, blue: 25/255)
let necSurface = Color(red: 32/255, green: 39/255, blue: 36/255)
let necAccent = Color(red: 199/255, green: 236/255, blue: 170/255)

enum ImportPurpose { case games, append(Binding<Game>), backup, dos, resource(Game?), soundfont, template }
struct ImportRequest: Identifiable {
    let id = UUID()
    var purpose: ImportPurpose; var types: [UTType]; var multiple: Bool; var platform: Int
    var copyFiles: Bool {
        switch purpose {
        case .games, .append: return types != [.folder]
        case .resource: return multiple
        default: return false
        }
    }
}
enum LibrarySheet: Identifiable {
    case local(ImportRequest), naming(GameImportPlan, Binding<Game>?), dos(DosDraft), share(URL), export(GameExport), repair(Binding<Game>)
    var id: String {
        switch self {
        case .local(let request): return "local-\(request.id)"
        case .naming(let plan, _): return "naming-\(plan.id)"
        case .dos(let draft): return "dos-\(draft.id)"
        case .share(let url): return "share-" + url.path
        case .export(let item): return "export-" + item.file.path
        case .repair(let game): return "repair-" + game.wrappedValue.id
        }
    }
}
final class LibraryPresentation: NSObject, ObservableObject, UIDocumentPickerDelegate, UIAdaptivePresentationControllerDelegate {
    private let log = Logger(subsystem: "org.necmobile.ios", category: "Import")
    weak var anchor:UIViewController?
    private var activePicker:UIDocumentPickerViewController?
    private var selected:((SelectedDocuments)->Void)?
    @Published var sheet: LibrarySheet?
    @Published private(set) var presenting = false
    @Published var cancelledMultiSelection = false
    private var afterDismiss: (() -> Void)?
    func show(_ value: LibrarySheet) { presenting = true; sheet = value }
    func close() { sheet = nil }
    func transition(_ action: @escaping () -> Void) {
        afterDismiss = action; sheet = nil
        if !presenting { finishTransition() }
    }
    func didDismiss() { presenting = false; finishTransition() }
    private func finishTransition() {
        let action = afterDismiss; afterDismiss = nil
        if let action = action { DispatchQueue.main.async(execute: action) }
    }
    func pick(_ request:ImportRequest, overPreview: Bool = false, complete:@escaping(SelectedDocuments)->Void) -> Bool {
        guard activePicker == nil, let root = anchor?.viewIfLoaded?.window?.rootViewController else { return false }
        let host: UIViewController
        if overPreview {
            guard case .naming? = sheet, let preview = root.presentedViewController, !preview.isBeingDismissed,
                  preview.presentedViewController == nil else { return false }
            host = preview
        } else {
            guard !presenting, root.presentedViewController == nil else { return false }
            host = root
        }
        // On iPadOS DocumentManager can report an empty materialization list
        // and never call the delegate for a multi-file Open. Accumulate in-app.
        let pad = UIDevice.current.userInterfaceIdiom == .pad
        let multiple = request.multiple && !pad
        let copy = request.copyFiles && !pad
        let picker=UIDocumentPickerViewController(forOpeningContentTypes:request.types,asCopy:copy)
        picker.allowsMultipleSelection=multiple;picker.delegate=self
        picker.modalPresentationStyle = .fullScreen
#if NEC_FLOW_CHECK
        if ProcessInfo.processInfo.arguments.contains("--import-ui-fixtures"){
            picker.directoryURL=FileManager.default.urls(for:.documentDirectory,in:.userDomainMask)[0].appendingPathComponent("ImportUI",isDirectory:true)
        }
#endif
        presenting=true;activePicker=picker
        selected = { [weak self] documents in
            if documents.urls.isEmpty {
                if case .games = request.purpose, request.multiple { self?.cancelledMultiSelection = true }
            } else { complete(documents) }
        }
        copying = copy
        host.present(picker,animated:true) { [weak self] in
            self?.log.notice("Files presented, copy=\(copy), multiple=\(multiple)")
        }
        picker.presentationController?.delegate=self
        return true
    }
    private var copying = false
    func documentPicker(_ picker:UIDocumentPickerViewController,didPickDocumentsAt urls:[URL]) {
        log.notice("Files returned \(urls.count) items")
        finishPicker(picker,urls)
    }
    func documentPickerWasCancelled(_ picker:UIDocumentPickerViewController) {finishPicker(picker,[])}
    func presentationControllerDidDismiss(_ controller:UIPresentationController) {
        if let picker=controller.presentedViewController as? UIDocumentPickerViewController {finishPicker(picker,[])}
    }
    private func finishPicker(_ picker:UIDocumentPickerViewController,_ urls:[URL]) {
        guard activePicker===picker,let callback=selected else{return}
        selected=nil
        // Files can revoke provider access once its controller is dismissed.
        let documents = SelectedDocuments(urls, copied: copying)
        let finished = { [weak self] in
            guard let self=self,self.activePicker===picker else{return}
            self.activePicker=nil;self.presenting = self.sheet != nil
            self.log.notice("Files dismissed, \(urls.count) items")
            DispatchQueue.main.async { callback(documents) }
        }
        // UIKit may start its own dismissal just after the delegate returns.
        DispatchQueue.main.async {
            if picker.isBeingDismissed {
                if let coordinator = picker.transitionCoordinator,
                   coordinator.animate(alongsideTransition: nil, completion: { _ in finished() }) { return }
                finished()
            } else if picker.presentingViewController != nil {
                picker.dismiss(animated: true, completion: finished)
            } else { finished() }
        }
    }
}
struct GameImportNameView: View {
    @State private var plan: GameImportPlan
    let target: Game?
    let addDisk: (GameImportPlan, @escaping (GameImportPlan) -> Void) -> Void
    let submit: (GameImportPlan, String, [URL]) -> Void
    let dos: () -> Void
    let cancel: () -> Void
    @State private var name: String
    @State private var manual=false
    @State private var excluded = Set<URL>()
    private var selected: [URL] { plan.disks.filter { !excluded.contains($0) } }
    init(plan: GameImportPlan, target: Game?, addDisk: @escaping (GameImportPlan, @escaping (GameImportPlan) -> Void) -> Void,
         submit: @escaping (GameImportPlan, String, [URL]) -> Void,
         dos: @escaping () -> Void, cancel: @escaping () -> Void) {
        _plan = State(initialValue: plan); self.addDisk = addDisk; self.target = target; self.submit = submit; self.dos = dos; self.cancel = cancel
        _name = State(initialValue: plan.title)
    }
    var body: some View {
        NavigationView { Form {
            if let target = target {
                Text("追加到「\(target.name)」。同名磁盘会跳过，原盘、默认盘位和存档保持不变。")
            } else {
                Section("游戏名称") {
                    if manual {
                        TextField("游戏名称",text:$name).accessibilityIdentifier("library.importName")
                        Button("使用来源名称"){manual=false}
                    } else {
                        Text(plan.title).accessibilityIdentifier("library.suggestedName")
                        Button("手动填写游戏名"){manual=true}.accessibilityIdentifier("library.useManualName")
                    }
                }
                if plan.hasDOS { Button("改为从整个目录建立 DOS 硬盘", action: dos) }
            }
            if plan.loose && UIDevice.current.userInterfaceIdiom == .pad {
                Button { addDisk(plan) { value in
                    plan = value
                    if !manual { name = value.title }
                } } label: { Label("继续添加磁盘", systemImage: "plus.circle") }
                    .accessibilityIdentifier("library.addAnotherDisk")
                Text("逐张点选直到盘组齐全，最后一次入库。也可以从“文件”将多张磁盘一起拖到游戏库。").font(.caption)
            }
            Button(target == nil ? "添加到游戏库" : "追加所选磁盘") {
                submit(plan, manual ? name : plan.title, selected)
            }.accessibilityIdentifier("library.confirmImport")
                .disabled(selected.isEmpty || (manual && (name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || name.count > 80)))
            Text("已选择 \(selected.count) 个文件").foregroundColor(.secondary)
            if plan.disks.contains(where: { $0.pathExtension.lowercased() == "cue" }) || !plan.bins.isEmpty {
                Text("选择引导盘和 CUE，自动带入引用的 BIN（已找到 \(plan.bins.count) 个）。也可以直接导入整款游戏的 ZIP 或文件夹。").font(.caption)
            }
            ForEach(plan.disks, id: \.self) { file in
                Toggle(plan.label(file), isOn: Binding(get: { !excluded.contains(file) }, set: {
                    if $0 { excluded.remove(file) } else { excluded.insert(file) }
                }))
            }
        }.navigationTitle(target == nil ? "添加游戏" : "追加磁盘").toolbar { Button("取消", action: cancel) } }.navigationViewStyle(.stack)
    }
}
struct ShareView: UIViewControllerRepresentable {
    let url: URL
    let complete: () -> Void
    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in DispatchQueue.main.async { complete() } }
        return controller
    }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
private struct PickerAnchor:UIViewControllerRepresentable {
    let presentation:LibraryPresentation
    func makeUIViewController(context:Context)->UIViewController {let host=UIViewController();presentation.anchor=host;return host}
    func updateUIViewController(_ host:UIViewController,context:Context){presentation.anchor=host}
}

@main struct NECMobileApp: App {
    @UIApplicationDelegateAdaptor(OrientationDelegate.self) private var delegate
    @StateObject private var store = LibraryStore()
    @Environment(\.scenePhase) private var phase
    init() {
        let nav = UINavigationBarAppearance(); nav.configureWithOpaqueBackground(); nav.backgroundColor = UIColor(necBackground)
        nav.titleTextAttributes = [.foregroundColor: UIColor.white]; nav.largeTitleTextAttributes = [.foregroundColor: UIColor.white]
        UINavigationBar.appearance().standardAppearance = nav; UINavigationBar.appearance().scrollEdgeAppearance = nav
        let tab = UITabBarAppearance(); tab.configureWithOpaqueBackground(); tab.backgroundColor = UIColor(necBackground)
        UITabBar.appearance().standardAppearance = tab; UITabBar.appearance().scrollEdgeAppearance = tab
    }
    var body: some Scene {
        WindowGroup {
            RootView(store: store).preferredColorScheme(.dark).tint(necAccent)
                .onChange(of: phase) { state in
                    store.player?.foreground = state == .active
                    if state == .active {Task{_ = await ReleaseUpdates.shared.check()}}
                    if state == .background {ReleaseUpdates.shared.schedule()}
                }
#if NEC_FLOW_CHECK
                .task {
                    if ProcessInfo.processInfo.arguments.contains("--smoke-test") { IOSSmoke.start(store) }
                    if ProcessInfo.processInfo.arguments.contains("--import-ui-fixtures") {
                        let temp=store.files.root.appendingPathComponent("dos-import-00000000-0000-4000-8000-000000000088")
                        try? fileManager.createDirectory(at:temp,withIntermediateDirectories:true)
                        try? Data(repeating:0,count:4096).write(to:temp.appendingPathComponent("pending"))
                        let fixture=store.files.root.deletingLastPathComponent().appendingPathComponent("ImportUI")
                        if !fileManager.fileExists(atPath:fixture.path) {
                            do {try fileManager.copyItem(at:LibraryFiles.assets.appendingPathComponent("ImportUI"),to:fixture)}
                            catch {store.error="测试文件准备失败："+error.localizedDescription}
                        }
                    }
                }
#endif
        }
    }
}

struct RootView: View {
    @ObservedObject var store: LibraryStore
    @StateObject private var presentation = LibraryPresentation()
    @State private var query88 = ""
    @State private var query98 = ""
    @State private var filter88 = 0
    @State private var filter98 = 0
    @State private var favoritesOnly = false
    @State private var category = ""
    @State private var resume: Game?
    @State private var tab = 0
    @AppStorage("guideSeen") private var guideSeen=false
    @State private var showGuide=false
    @AppStorage("desktopMode") private var desktop = false
    @State private var guideImport = false
    @State private var remaining: [SelectedDocuments] = []
    @State private var pendingRequest: ImportRequest?
    @State private var dropTarget = false
    private func choose(_ purpose: ImportPurpose, types: [UTType], multiple: Bool = false) {
        guard !store.busy && !presentation.presenting else { return }
        remaining = []; pendingRequest = nil
        let request=ImportRequest(purpose:purpose,types:types,multiple:multiple,platform:store.platform)
        presentation.cancelledMultiSelection = false
        if types.isEmpty { presentation.show(.local(request)); return }
        if !presentation.pick(request,complete:{receive($0,request:request)}) {store.error="文件选择器暂不可用，请关闭当前弹层再试"}
    }
    private func errorPresented(inSheet: Bool) -> Binding<Bool> {
        Binding(get: { store.error != nil && store.player == nil && (inSheet ? presentation.sheet != nil : !presentation.presenting) }, set: { if !$0 { store.error = nil } })
    }
    private var library: some View {
        NavigationView {
                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        platformSwitch
                        if UIDevice.current.userInterfaceIdiom == .pad && store.games.isEmpty && !store.busy {
                            Label("多盘游戏可从“文件”一起拖入，或选第一张后点“继续添加磁盘”。", systemImage: "tray.and.arrow.down")
                                .font(.callout).foregroundColor(.secondary)
                        }
                        if presentation.cancelledMultiSelection && !store.busy {
                            VStack(alignment: .leading, spacing: 6) {
                                Text("本次多选未收到文件。如果点“打开”后没有反应，可改用本机目录。").font(.caption)
                                Button("从本机目录导入") { choose(.games, types: []) }
                            }
                        }
                        if store.busy { ProgressView(store.progress).frame(maxWidth: .infinity) }
                        if let recent = store.games.first(where: { $0.played != nil }) { recentCard(recent) }
                        HStack { Text("全部游戏").font(.headline); Spacer(); Text("\(visible.count) / \(store.games.count) 款").font(.caption).foregroundColor(.secondary) }
                        HStack {
                            TextField("搜索游戏", text: store.platform == 88 ? $query88 : $query98).textFieldStyle(.roundedBorder).autocapitalization(.none)
                            Button { favoritesOnly.toggle() } label: { Image(systemName: favoritesOnly ? "star.fill" : "star") }
                                .accessibilityLabel(favoritesOnly ? "显示所有游戏" : "只看收藏")
                            Menu {
                                ForEach(0..<(store.platform == 88 ? 2 : 4), id: \.self) { value in
                                    Button(["全部类型", "软盘", "硬盘", "混合介质"][value]) {
                                        if store.platform == 88 { filter88 = value } else { filter98 = value }
                                    }
                                }
                                if !categories.isEmpty {
                                    Picker("分类", selection: $category) {
                                        Text("全部分类").tag("")
                                        ForEach(categories, id: \.self) { Text($0).tag($0) }
                                    }
                                }
                            } label: { Image(systemName: filter != 0 || !category.isEmpty ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle").font(.title2) }.accessibilityLabel("按镜像类型或分类筛选")
                        }
                        if !category.isEmpty { Button("分类 · \(category)  ×") { category = "" } }
                        LazyVStack(spacing: 0) { ForEach(visible) { game in gameRow(game) } }
                        if visible.isEmpty { Text(store.games.isEmpty ? "添加镜像、游戏文件夹或 ZIP 以建立游戏库" : "没有符合条件的游戏").foregroundColor(.secondary).frame(maxWidth: .infinity).padding() }
                    }.padding(20)
                }.background(necBackground).navigationTitle("NEC Mobile").navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        Menu {
                            Button("选择单张磁盘镜像") { choose(.games, types: [.data]) }.accessibilityIdentifier("library.importSingle")
                            Button("选择多张磁盘镜像") { choose(.games, types: [.data], multiple: true) }.accessibilityIdentifier("library.importImages")
                            Button("游戏文件夹") { choose(.games, types: [.folder]) }
                                .accessibilityIdentifier("library.importFolder")
                                .accessibilityHint(store.platform == 98 ? "可同时导入引导盘、CUE 和配套 BIN" : "选择游戏所在目录")
                            Button("从本机目录导入") { choose(.games, types: []) }
                            Button("游戏 ZIP") { choose(.games, types: [.zip], multiple: true) }.accessibilityIdentifier("library.importZip")
                            if store.platform == 98 { Button("DOS 游戏目录") { choose(.dos, types: [.folder]) }.accessibilityIdentifier("library.importDOS"); Button("DOS 游戏 ZIP") { choose(.dos, types: [.zip]) } }
                        } label: { Label("添加游戏", systemImage: "plus") }
                            .accessibilityIdentifier("library.addGame").disabled(store.busy)
                    }
        }.navigationViewStyle(.stack).id(store.platform)
    }
    private var tabs: some View {
        TabView(selection: $tab) {
            library.tabItem { Label("游戏库", systemImage: "books.vertical") }.tag(0)
            NavigationView { GameProgressView(store: store) }.navigationViewStyle(.stack).tabItem { Label("进度", systemImage: "clock.arrow.circlepath") }.tag(1)
            NavigationView { ManagementView(store: store, choose: choose, present: presentation.show) }.navigationViewStyle(.stack).tabItem { Label("管理", systemImage:"tray.full") }.tag(2)
            NavigationView { PlatformSettingsView(store: store, choose: choose) }.navigationViewStyle(.stack).tabItem { Label("设置", systemImage: "gearshape") }.tag(3)
        }
    }
    var body: some View {
        Group {
            if desktop { ComputerDesktop(store: store, choose: choose, present: presentation.show) }
            else { tabs }
        }
        .background(PickerAnchor(presentation:presentation).frame(width:0,height:0))
        .onDrop(of: [UTType.data], isTargeted: $dropTarget, perform: acceptDrop)
        .overlay {
            if dropTarget && store.player == nil {
                Label("松开以导入 PC-\(store.platform) 游戏", systemImage: "tray.and.arrow.down")
                    .padding(24).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16)).allowsHitTesting(false)
            }
        }
        .onChange(of: store.platform) { _ in category = ""; favoritesOnly = false }
        .disabled(store.busy && store.player == nil)
        .alert("第一次使用 NEC Mobile？",isPresented:Binding(get:{!guideSeen},set:{if !$0 {guideSeen=true}})){
            Button("开始引导"){guideSeen=true;tab=0;showGuide=true};Button("跳过"){guideSeen=true}
        } message:{Text("用四步了解导入、换盘、操作与存档。以后可在设置中重新查看。")}
        .sheet(isPresented:$showGuide, onDismiss: {
            if guideImport { guideImport = false; tab = 0; choose(.games, types: [.data], multiple: true) }
        }) {
            NavigationView { GuideView(addGame: { guideImport = true; showGuide = false }).toolbar { Button("关闭") { showGuide = false } } }.navigationViewStyle(.stack)
        }
        .sheet(item: $presentation.sheet, onDismiss: {
            presentation.didDismiss()
            if pendingRequest != nil { advanceBatch() }
        }) { active in
            sheetContent(active).disabled(store.busy).interactiveDismissDisabled(store.busy || !remaining.isEmpty)
                .alert("操作未完成", isPresented: errorPresented(inSheet: true)) { Button("知道了") { store.error = nil } } message: { Text(store.error ?? "") }
        }
        .fullScreenCover(item: $store.player) { PlayerView(session: $0).id($0.id).environmentObject(store) }
        .alert("操作未完成", isPresented: errorPresented(inSheet: false)) { Button("知道了") { store.error = nil } } message: { Text(store.error ?? "") }
        .confirmationDialog("继续上次游戏？", isPresented: Binding(get: { resume != nil }, set: { if !$0 { resume = nil } }), titleVisibility: .visible) {
            if let game = resume { Button("继续游戏") { resume = nil; store.start(game, slot: 0) }; Button("重新启动") { resume = nil; store.start(game) } }
        }
    }
    @ViewBuilder private func sheetContent(_ active: LibrarySheet) -> some View {
        switch active {
        case .local(let request):
            LocalGameFiles(store: store, select: { url in
                presentation.transition { receive(SelectedDocuments([url], local: true), request: request) }
            }, cancel: presentation.close)
        case .naming(let plan, let target):
            GameImportNameView(plan: plan, target: target?.wrappedValue, addDisk: addDisk, submit: { current, name, disks in
                let gameID = target?.wrappedValue.id
                presentation.transition {
                    store.perform(gameID == nil ? "正在导入游戏…" : "正在追加磁盘…", operation: {
                        try current.commit(store.files, name: name, disks: disks, gameID: gameID)
                    }) { game in
                        if let target = target {
                            let attached = target.wrappedValue.discs.isEmpty && !game.discs.isEmpty
                            target.wrappedValue.cds = game.cds
                            if attached { target.wrappedValue.cd = game.cd }
                            target.wrappedValue.media = game.media
                            target.wrappedValue.diagnostics = game.diagnostics
                            target.wrappedValue.userDisk = game.userDisk
                            if (target.wrappedValue.startupReady == false || attached) && game.startupReady == true {
                                target.wrappedValue.floppyA = game.floppyA; target.wrappedValue.floppyB = game.floppyB
                                target.wrappedValue.hardDisk = game.hardDisk; target.wrappedValue.bootDevice = game.bootDevice
                                target.wrappedValue.startupHint = game.startupHint; target.wrappedValue.startupReady = true
                            }
                        } else { imported(plan.platform); advanceBatch() }
                    }
                }
            }, dos: { presentation.transition { prepareDOS(plan) } }, cancel: cancelBatch)
        case .dos(let draft): DOSWizard(store: store, draft: draft, imported: {
            imported(98)
            if !remaining.isEmpty { pendingRequest = ImportRequest(purpose: .games, types: [.zip], multiple: false, platform: 98) }
        }, cancelled: { remaining = [] })
        case .share(let url): ShareView(url: url, complete: presentation.close)
        case .export(let item): ShareView(url: item.file) { withExtendedLifetime(item) { presentation.close() } }
        case .repair(let game): RepairNamesView(store: store, game: game)
        }
    }
    private func imported(_ platform: Int) { if platform == 88 { query88 = ""; filter88 = 0 } else { query98 = ""; filter98 = 0 }; favoritesOnly = false; category = ""; tab = 0 }
    private var query: String { (store.platform == 88 ? query88 : query98).trimmingCharacters(in: .whitespacesAndNewlines) }
    private var filter: Int { store.platform == 88 ? filter88 : filter98 }
    private var categories: [String] { Set(store.games.compactMap(\.category)).filter { !$0.isEmpty }.sorted() }
    private var visible: [Game] {
        store.games.filter { game in
            (!favoritesOnly || game.favorite == true) && (category.isEmpty || game.category == category)
                && (filter == 0 || game.mediaType == filter)
                && (query.isEmpty || game.name.localizedCaseInsensitiveContains(query) || game.media.contains { $0.name.localizedCaseInsensitiveContains(query) })
        }
    }
    private var platformSwitch: some View { Picker("游戏平台", selection: $store.platform) { Text("PC-98").tag(98); Text("PC-88").tag(88) }.pickerStyle(.segmented) }
    private func start(_ game: Game) { if StateStore(store.files.directory(game)).hasAuto() { resume = game } else { store.start(game) } }
    private func recentCard(_ game: Game) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("最近启动").font(.headline)
            ZStack(alignment: .trailing) {
                Image(systemName: game.mediaType == 1 ? "externaldrive.fill" : "internaldrive.fill").font(.system(size: 90)).rotationEffect(.degrees(15)).foregroundColor(necAccent.opacity(0.35)).padding(20)
                VStack(alignment: .leading, spacing: 8) {
                    Text(game.name).font(.title2.bold()).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading).padding(.trailing, 65)
                    Text(game.mediaInfo).font(.caption).foregroundColor(.secondary)
                    Button { if StateStore(store.files.directory(game)).hasAuto() { store.start(game, slot: 0) } else { store.start(game) } } label: { Label(StateStore(store.files.directory(game)).hasAuto() ? "继续游戏" : "启动游戏", systemImage: "play.fill") }.buttonStyle(.borderedProminent)
                }.padding(18)
            }.background(LinearGradient(colors: [Color(red: 37/255, green: 46/255, blue: 38/255), Color(red: 45/255, green: 61/255, blue: 45/255)], startPoint: .leading, endPoint: .trailing)).cornerRadius(17)
        }
    }
    private func gameRow(_ game: Game) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 11) {
                NavigationLink { GameDetailView(store: store, initial: game, choose: choose, present: presentation.show) } label: {
                    HStack(spacing: 11) {
                        if let image = UIImage(contentsOfFile: store.files.directory(game).appendingPathComponent("cover.png").path) { Image(uiImage: image).resizable().scaledToFill().frame(width: 43, height: 43).clipped().cornerRadius(11) }
                        else { Image(systemName: game.mediaType == 1 ? "externaldrive" : "internaldrive").frame(width: 43, height: 43).background(necSurface).cornerRadius(11) }
                        if game.favorite == true { Image(systemName: "star.fill").foregroundColor(necAccent) }
                        VStack(alignment: .leading, spacing: 3) { Text(game.name).font(.system(size: 15, weight: .semibold)).lineLimit(2); Text(game.mediaInfo).font(.caption).foregroundColor(.secondary); if game.playMillis > 0 { Text("游玩 \(duration(game.playMillis))").font(.caption2).foregroundColor(.secondary) } }.frame(maxWidth: .infinity, alignment: .leading)
                    }
                }.buttonStyle(.plain)
                Button { start(game) } label: { Image(systemName: "play.fill").frame(width: 44, height: 44).background(necAccent.opacity(0.1)).clipShape(Circle()) }.accessibilityLabel("启动 \(game.name)")
                NavigationLink { GameDetailView(store: store, initial: game, choose: choose, present: presentation.show) } label: { Image(systemName: "ellipsis").frame(width: 30, height: 44) }.accessibilityLabel("游戏管理")
            }.padding(.vertical, 10)
            Divider()
        }
    }
    private func prepareDOS(_ plan: GameImportPlan) {
        store.perform("正在准备 DOS 目录…", operation: { try plan.stageDOS(store.files) }) { presentation.show(.dos($0)) }
    }
    private func acceptDrop(_ items: [NSItemProvider]) -> Bool {
        guard !items.isEmpty, !store.busy, store.player == nil, !presentation.presenting, !showGuide else { return false }
        let request = ImportRequest(purpose: .games, types: [.data], multiple: true, platform: store.platform)
        remaining = []; pendingRequest = nil
        store.busy = true; store.progress = "正在接收拖入的文件…"
        GameFileDrop(items) { result in
            store.busy = false; store.progress = ""
            switch result {
            case .success(let documents): receive(documents, request: request)
            case .failure(let error): store.error = error.localizedDescription
            }
        }.receive()
        return true
    }
    private func addDisk(_ plan: GameImportPlan, done: @escaping (GameImportPlan) -> Void) {
        let request = ImportRequest(purpose: .games, types: [.data], multiple: false, platform: plan.platform)
        let shown = presentation.pick(request, overPreview: true) { documents in
            store.perform("正在加入盘组…", operation: {
                let next = try documents.stageLooseFile()
                let combined = try SelectedDocuments(combining: plan.documents, with: next)
                return try GameImportPlan(documents: combined, platform: plan.platform, files: store.files)
            }, complete: done)
        }
        if !shown { store.error = "文件选择器暂不可用，已保留当前盘组" }
    }
    private func cancelBatch() { remaining = []; pendingRequest = nil; presentation.close() }
    private func advanceBatch() {
        guard !remaining.isEmpty else { pendingRequest = nil; return }
        let next = remaining.removeFirst()
        let request = pendingRequest ?? ImportRequest(purpose: .games, types: [.zip], multiple: false, platform: store.platform)
        pendingRequest = nil
        receive(next, request: request)
    }
    private func receive(_ documents: SelectedDocuments, request: ImportRequest) {
        let urls=documents.urls
        let purpose = request.purpose, platform = request.platform
        switch purpose {
        case .backup:
            store.perform("正在还原独立游戏副本…", operation: {
                try documents.read { try store.files.restoreBackup($0[0]) }
            }) { game in store.platform = game.platform; imported(game.platform) }
        case .games, .append:
            if case .games = purpose, urls.count > 1 && urls.contains(where: { $0.pathExtension.lowercased() == "zip" }) {
                guard urls.count <= 512 else { store.error = "一次最多选择 512 项"; return }
                let loose = urls.filter { $0.pathExtension.lowercased() != "zip" }
                let groups = (loose.isEmpty ? [] : [loose]) + urls.filter { $0.pathExtension.lowercased() == "zip" }.map { [$0] }
                remaining = groups.map { SelectedDocuments(subset: $0, owner: documents) }
                advanceBatch()
                return
            }
            let target: Binding<Game>?
            if case .append(let game) = purpose { target = game } else { target = nil }
            store.perform("正在识别游戏文件…", operation: {
                let inputs = request.types == [.data] ? try documents.stageLooseFile() : documents
                return try GameImportPlan(documents: inputs, platform: platform, files: store.files)
            }) { plan in
                if plan.disks.isEmpty && !plan.bins.isEmpty && plan.loose {
                    if UIDevice.current.userInterfaceIdiom == .pad { presentation.show(.naming(plan, target)) }
                    else { store.error = "请同时选择引导盘、CUE 和全部配套 BIN" }
                }
                else if plan.disks.isEmpty && target == nil { prepareDOS(plan) }
                else if plan.disks.isEmpty { store.error = "没有找到可追加的磁盘" }
                else { presentation.show(.naming(plan, target)) }
            }
        case .dos:
            guard !urls.isEmpty else { return }; store.perform("正在准备 DOS 目录…", operation: { try documents.read { try store.files.stageDOS($0[0]) } }) { presentation.show(.dos($0)) }
        default:
            store.perform("正在导入资源…", operation: {
                try documents.read { selected in
                for url in selected {
                    switch purpose {
                    case .resource(let game):
                        let effectivePlatform = game?.platform ?? platform
                        if url.pathExtension.lowercased() == "zip" {
                            let temporary = store.files.root.appendingPathComponent("resource-import-" + UUID().uuidString); defer { try? fileManager.removeItem(at: temporary) }
                            try checked(NECBridge.extractZip(url.path, target: temporary.path))
                            for file in try store.files.files(temporary) where ["rom", "fnt", "bmp", "bin", "wav", "sys", "exe"].contains(file.pathExtension.lowercased()) || (effectivePlatform == 98 && LibraryFiles.isBitmapFont(file)) {
                                try store.files.importResource(file, platform: effectivePlatform, game: game)
                            }
                        } else { try store.files.importResource(url, platform: effectivePlatform, game: game) }
                    case .soundfont: try store.files.importSoundFont(url)
                    case .template: try store.files.importTemplate(url)
                    default: break
                    }
                }
                }
            }) { _ in store.progress = "资源已导入，下次启动生效" }
        }
    }
}

struct UpdatesView: View {
    private var sections: [(String, String)] {
        let text = (try? String(contentsOf: LibraryFiles.assets.appendingPathComponent("updates/changelog.md"), encoding: .utf8)) ?? ""
        return text.components(separatedBy: "\n## ").dropFirst().map { section in let lines = section.components(separatedBy: "\n"); return (lines[0].components(separatedBy: " ·")[0], lines.dropFirst().joined(separator: "\n")) }
    }
    var body: some View {
        ScrollView { VStack(alignment: .leading, spacing: 20) {
            Text("当前版本 \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")").foregroundColor(.secondary)
            ReleaseControls()
            ForEach(sections, id: \.0) { title, text in VStack(alignment: .leading, spacing: 10) { Text(title).foregroundColor(necAccent).font(.headline); Text(.init(text)).frame(maxWidth: .infinity, alignment: .leading).padding(16).background(necSurface).cornerRadius(15) } }
        }.padding(20) }.background(necBackground).navigationTitle("最近更新")
    }
}
