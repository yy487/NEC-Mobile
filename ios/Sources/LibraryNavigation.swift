import SwiftUI
import UniformTypeIdentifiers

typealias ImportAction = (ImportPurpose, [UTType], Bool) -> Void

struct GameSlotList: View {
    @ObservedObject var store: LibraryStore
    let game: Game
    private var states: StateStore { StateStore(store.files.directory(game)) }
    private var slots: [Int] { [0,7,1,2,3,4,5,6,8].filter { fileManager.fileExists(atPath: states.pointer($0).path) } }
    var body: some View {
        DisclosureGroup("查看存档 · \(slots.count)") {
            ForEach(slots, id: \.self) { slot in
                Button { store.start(game, slot: slot) } label: {
                    HStack {
                        SnapshotPreview(states: states, slot: slot).frame(width: 84, height: 62)
                        Text(states.label(slot)).font(.caption)
                        Spacer()
                        Image(systemName: "play.fill")
                    }
                }.buttonStyle(.borderless)
            }
        }.disabled(slots.isEmpty)
    }
}

struct SnapshotPreview: View {
    let states: StateStore
    let slot: Int
    var body: some View {
        if let folder = try? states.folder(slot), let image = UIImage(contentsOfFile: folder.appendingPathComponent("preview.png").path) {
            Image(uiImage: image).resizable().scaledToFit().cornerRadius(6)
        } else { Image(systemName: "clock.arrow.circlepath").foregroundColor(.secondary) }
    }
}

struct GameProgressView: View {
    @ObservedObject var store: LibraryStore
    private var recent: [Game] { store.games.filter { $0.played != nil || StateStore(store.files.directory($0)).hasAuto() } }
    var body: some View {
        List {
            if recent.isEmpty { Text("PC-\(store.platform) 还没有游玩记录。").foregroundColor(.secondary) }
            ForEach(recent) { game in
                let slots = StateStore(store.files.directory(game))
                Section {
                    Button { store.start(game, slot: slots.hasAuto() ? 0 : nil) } label: {
                        HStack {
                            SnapshotPreview(states: slots, slot: 0).frame(width: 104, height: 78)
                            VStack(alignment: .leading, spacing: 6) {
                                Text(game.name).font(.headline)
                                Text(duration(game.playMillis)).font(.caption)
                                Text(slots.hasAuto() ? "继续游戏" : "启动游戏").foregroundColor(necAccent)
                            }
                        }
                    }.buttonStyle(.plain)
                    GameSlotList(store: store, game: game)
                }
            }
        }.navigationTitle("进度")
    }
}

struct ManagementView: View {
    @ObservedObject var store: LibraryStore
    let choose: ImportAction
    let present: (LibrarySheet) -> Void
    var body: some View {
        Form {
            if store.busy { ProgressView(store.progress) }
            Section("导入与备份") {
                Button("选文件 / 多张磁盘 / ZIP") { choose(.games, [.data], true) }
                Button("选择游戏文件夹") { choose(.games, [.folder], false) }
                Button("从本机目录导入") { choose(.games, [], false) }
                Button("还原游戏备份") { choose(.backup, [.data], false) }
                Text("从 .necsave 建立新副本，原条目保持不变。Android 备份迁移磁盘与兼容配置，不读取其即时档。").font(.caption)
                NavigationLink("存储清理") { StorageView(store: store) }
            }
            let pending = store.games.filter { $0.startupReady == false || ($0.floppyA == nil && $0.hardDisk == nil) }
            Section("待配置 · \(pending.count)") {
                if pending.isEmpty { Text("当前平台没有待配置游戏").foregroundColor(.secondary) }
                ForEach(pending) { game in
                    NavigationLink { GameDetailView(store: store, initial: game, choose: choose, present: present) } label: {
                        VStack(alignment: .leading) { Text(game.name); Text(game.startupHint).font(.caption).foregroundColor(.secondary) }
                    }
                }
            }
            Section("按游戏备份") {
                ForEach(store.games) { game in
                    Button {
                        store.perform("正在生成游戏备份…", operation: { try store.files.backup(game) }) { present(.export($0)) }
                    } label: { Label(game.name, systemImage: "square.and.arrow.up") }
                }
            }
        }.navigationTitle("管理").disabled(store.busy)
    }
}
