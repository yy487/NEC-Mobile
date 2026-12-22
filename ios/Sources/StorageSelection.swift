import SwiftUI

enum StorageOperation { case pack, unpack, compact, remove }

extension LibraryFiles {
    func maintain(_ selection: Set<String>, operation: StorageOperation) throws -> String {
        try DiskStorage.requireStopped()
        let items = try storageInventory().filter { selection.contains($0.id) }
        guard !items.isEmpty, items.count == selection.count else { throw NECError(message: "文件列表已更新，请重新选择") }
        if operation == .remove && items.contains(where: { $0.protection != nil }) {
            throw NECError(message: "默认盘位及存档引用的磁盘受保护，请先调整选择")
        }
        var changed: Int64 = 0, done = 0
        do {
            for item in items {
                try DiskStorage.requireStopped()
                switch (operation, item.target) {
                case (.pack, .disk?), (.unpack, .disk?):
                    changed += try DiskStorage.convert(item.url, level: operation == .pack ? 19 : 0, keepSmaller: true)
                case (.compact, .slot(let game, let slot)?):
                    changed += try StateStore(directory(game)).compact(slot: slot)
                case (.remove, .disk(let game, let disk)?):
                    try removeDisk(game, disk: disk)
                    changed += item.bytes
                case (.remove, .slot(let game, let slot)?):
                    let states = StateStore(directory(game))
                    guard try states.folder(slot).standardizedFileURL == item.url.standardizedFileURL else { throw NECError(message: "存档已变化") }
                    try states.remove(slot)
                    changed += item.bytes
                case (.remove, .garbage?):
                    try fileManager.removeItem(at: item.url)
                    changed += item.bytes
                default: throw NECError(message: "无法处理这类文件")
                }
                done += 1
            }
        } catch {
            throw NECError(message: "已处理 \(done) 项。\(error.localizedDescription)")
        }
        return "已处理 \(done) 项，" + (changed < 0 ? "增加占用 " : "释放 ") + formattedBytes(abs(changed))
    }
}

struct StorageSelection: View {
    @ObservedObject var store: LibraryStore
    let category: String
    @Binding var rows: [StorageEntry]
    @State private var selected = Set<String>()
    @State private var confirming = false
    @State private var message = ""
    private var items: [StorageEntry] { rows.filter { $0.category == category } }
    private var chosen: [StorageEntry] { items.filter { selected.contains($0.id) } }
    var body: some View {
        List {
            if store.busy { ProgressView(store.progress) }
            if !message.isEmpty { Text(message).foregroundColor(necAccent) }
            if items.isEmpty { Text("此分类暂无文件").foregroundColor(.secondary) }
            if !chosen.isEmpty {
                Section("已选 \(chosen.count) 项 · \(formattedBytes(chosen.reduce(0) { $0 + $1.bytes }))") {
                    if category == "游戏磁盘" {
                        Button("压缩整理（保留较小文件）") { run(.pack) }
                        Button("还原为普通镜像") { run(.unpack) }.disabled(!chosen.contains(where: \.packed))
                    } else if category == "即时存档" { Button("深度压缩所选存档") { run(.compact) } }
                    Button("清理所选项目", role: .destructive) { confirming = true }
                        .disabled(chosen.contains { $0.protection != nil })
                    if chosen.contains(where: { $0.protection != nil }) { Text("引用中的磁盘只允许压缩或还原。").font(.caption) }
                }
            }
            ForEach(Dictionary(grouping: items, by: \.owner).keys.sorted(), id: \.self) { owner in
                let files = items.filter { $0.owner == owner }
                Section(owner + " · " + formattedBytes(files.reduce(0) { $0 + $1.bytes })) {
                    let ids = Set(files.filter { $0.target != nil }.map(\.id))
                    if !ids.isEmpty {
                        Button(ids.isSubset(of: selected) ? "取消本组" : "全选本组") {
                            if ids.isSubset(of: selected) { selected.subtract(ids) } else { selected.formUnion(ids) }
                        }
                    }
                    ForEach(files) { item in
                        Button {
                            if !selected.insert(item.id).inserted { selected.remove(item.id) }
                        } label: {
                            HStack {
                                if item.target != nil { Image(systemName: selected.contains(item.id) ? "checkmark.circle.fill" : "circle") }
                                VStack(alignment: .leading) {
                                    Text(item.name)
                                    if let logical = item.logical {
                                        Text((item.packed ? "NECZ" : "普通镜像") + " · 原盘 " + formattedBytes(logical)).font(.caption)
                                    }
                                    if let reason = item.protection { Text(reason).font(.caption).foregroundColor(.orange) }
                                }
                                Spacer()
                                Text(formattedBytes(item.bytes)).foregroundColor(.secondary)
                            }
                        }.disabled(item.target == nil)
                    }
                }
            }
        }.navigationTitle(category).disabled(store.busy)
            .alert("清理所选的 \(chosen.count) 项？", isPresented: $confirming) {
                Button("删除", role: .destructive) { run(.remove) }
                Button("取消", role: .cancel) {}
            } message: {
                Text(chosen.prefix(5).map { $0.owner + " · " + $0.name }.joined(separator: "\n") +
                     "\n磁盘内进度和所选存档删除后只能从备份恢复。请先在游戏资料中导出备份。")
            }
    }
    private func run(_ operation: StorageOperation) {
        let selection = selected
        store.perform("正在处理存储…", operation: {
            let result = Result { try store.files.maintain(selection, operation: operation) }
            return (result, try store.files.storageInventory())
        }) { result in
            rows = result.1
            selected.removeAll()
            do { message = try result.0.get() } catch { message = error.localizedDescription }
        }
    }
}
