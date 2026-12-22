import SwiftUI

struct BootDiagnostics: View {
    @ObservedObject var store: LibraryStore
    @Binding var game: Game
    @State private var inventory: DiskInventory?
    @State private var fonts: [FontChoice] = []
    var body: some View {
        Form {
            Section("启动结果") {
                Text(game.startupHint.isEmpty ? "未准备启动环境" : game.startupHint)
                if let id = game.hardDisk?.file, let report = game.compatibility?[id] { Text("上次反馈 · " + report) }
            }
            Section("原盘与启动脚本") {
                if let inventory = inventory {
                    Text(inventory.notes).font(.callout).textSelection(.enabled)
                    Button("使用建议的 \(inventory.memory) MB 扩展内存") {
                        game.options["np2kai_ExMemory"] = String(inventory.memory)
                        store.save(game) { game = $0 }
                    }
                    ForEach(inventory.images, id: \.disk.file) { item in
                        DisclosureGroup(item.disk.name) {
                            Text(item.diagnostic).font(.caption)
                            ForEach(item.batches + item.configs, id: \.self) { script in
                                Text(script["path"] ?? "").foregroundColor(necAccent)
                                Text(script["text"] ?? "").font(.system(.caption, design: .monospaced)).textSelection(.enabled)
                            }
                        }
                    }
                } else { ProgressView("正在读取磁盘目录…") }
            }
            Section("字库检查") {
                if fonts.isEmpty { Text("当前只有内置字库。特殊汉化文本可能需要配套字库。") }
                else {
                    if fonts.count > 1 { Text("发现多份字库，可在字库设置指定来源。") }
                    ForEach(fonts) { font in Text(font.name + (font.id == game.font ? " · 已选择" : "")) }
                }
                if !game.lastMachineInfo.isEmpty { Text(game.lastMachineInfo).font(.caption) }
            }
        }.navigationTitle("启动诊断").onAppear {
            let current = game
            store.queue.async {
                let result = DiskInventory(game: current, files: store.files)
                let choices = (try? store.files.fonts(current)) ?? []
                DispatchQueue.main.async { inventory = result; fonts = choices }
            }
        }
    }
}

struct RuntimeDiagnostics: View {
    @ObservedObject var session: PlayerSession
    @State private var trace = ""
    var body: some View {
        Form {
            Section("DOS 文件访问 · 最近 96 条") {
                Text(trace.isEmpty ? "暂无记录。直接读取扇区的游戏不会产生 DOS 路径记录。" : trace)
                    .font(.system(.caption, design: .monospaced)).textSelection(.enabled)
            }
            Section("机器和字库") { Text(session.machineInfo).font(.caption).textSelection(.enabled) }
            if let notes = session.game.diagnostics { Section("启动诊断") { Text(notes).font(.caption).textSelection(.enabled) } }
            if let file = session.game.hardDisk?.file {
                Section("启动兼容性反馈 · 仅保存在本机") {
                    if let current = session.game.compatibility?[file] { Text(current).foregroundColor(necAccent) }
                    ForEach(["已进入游戏正文","停在启动或片头","需要其他盘或驱动"], id: \.self) { value in
                        Button(value) {
                            let game = session.game
                            session.store.perform("正在记录…", operation: {
                                try session.store.files.update(game.id, platform: game.platform) {
                                    var notes = $0.compatibility ?? [:]; notes[file] = value; $0.compatibility = notes
                                }
                            }) { _ in
                                var notes = session.game.compatibility ?? [:]; notes[file] = value; session.game.compatibility = notes
                            }
                        }
                    }
                }
            }
        }.navigationTitle("运行诊断").onAppear {
            let bytes = NECBridge.dosTrace()
            trace = String(data: bytes, encoding: oemJapanese) ?? String(decoding: bytes, as: UTF8.self)
        }
    }
}
