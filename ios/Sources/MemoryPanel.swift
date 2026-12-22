import SwiftUI

private let formats = ["无符号 8 位","无符号 16 位","无符号 32 位","有符号 8 位","有符号 16 位","有符号 32 位","BCD 8 位","BCD 16 位","BCD 32 位","BCD 16 位（大端）","BCD 32 位（大端）"]
private let relations = ["等于","未知初始值","增加","减少","变化","未变","大于","小于","范围","增加指定值","减少指定值"]

private struct MemoryRegion: Decodable, Identifiable {
    let id, size, base: Int
    let name: String
}
private struct MemoryAddress: Codable, Identifiable {
    var region, size, offset, type: Int
    var value: Int64?
    var locked: Bool
    var name: String?
    var id: String { "\(region).\(offset).\(type)" }
    var arguments: [Int64] { [Int64(region),Int64(size),Int64(offset),Int64(type)] }
}
private struct MemoryPage: Decodable {
    let epoch: Int64
    let count, page, mask, region, locks: Int
    let undo, searched: Bool
    let regions: [MemoryRegion]
    let hits: [MemoryAddress]
}
private struct MemoryValues: Decodable {
    struct Item: Decodable { let value: Int64?; let locked: Bool }
    let saved: [Item]
}

// All reads and writes are commands on the emulator thread. Only named
// references survive the session. Their values and locks are always re-read.
struct MemoryPanel: View {
    @ObservedObject var session: PlayerSession
    @State private var page: MemoryPage?
    @State private var region = -1
    @State private var mask = 2047
    @State private var relation = 0
    @State private var value = ""
    @State private var upper = ""
    @State private var replacement = ""
    @State private var address = ""
    @State private var name = ""
    @State private var manualRegion = 0
    @State private var manualType = 0
    @State private var selection: MemoryAddress?
    @State private var saved: [MemoryAddress] = []
    @State private var pending = false
    @State private var issue = ""
    private var table: URL { session.store.files.directory(session.game).appendingPathComponent("memory-items.json") }
    var body: some View {
        Form {
            if !issue.isEmpty { Text(issue).foregroundColor(.orange) }
            if pending {
                ProgressView("正在读取模拟器内存…")
                Button("取消搜索") { NECBridge.cancelSearch(true) }
            } else if let page = page {
                if let selection = selection { editor(selection, page) }
                else {
                    search(page)
                    Section("修改表 · \(page.locks) 项已锁定") {
                        ForEach(saved) { item in row(item, page) }
                        manual(page)
                        if page.locks > 0 { Button("解除全部锁定") { run(7) } }
                        if page.undo { Button("撤销上次修改") { run(5, [page.epoch]) } }
                    }
                    if page.searched {
                        Section("候选地址 · \(page.count)") {
                            HStack {
                                Button("上一页") { run(0, [Int64(page.page - 1)]) }.disabled(page.page == 0)
                                Spacer()
                                Text("\(page.page + 1)")
                                Spacer()
                                Button("下一页") { run(0, [Int64(page.page + 1)]) }.disabled((page.page + 1) * 50 >= page.count)
                            }.buttonStyle(.borderless)
                            ForEach(page.hits) { item in row(item, page) }
                        }
                    }
                }
            }
        }.navigationTitle("数值修改器").navigationBarTitleDisplayMode(.inline)
            .onAppear { if page == nil { run(0) } }
    }
    private func search(_ page: MemoryPage) -> some View {
        Section("搜索") {
            Picker("内存区域", selection: $region) {
                Text("全部区域").tag(-1)
                ForEach(page.regions) { Text($0.name + " · " + formattedBytes(Int64($0.size))).tag($0.id) }
            }.disabled(page.searched)
            Picker("格式", selection: $mask) {
                Text("所有整数与 BCD").tag(2047)
                ForEach(formats.indices, id: \.self) { Text(formats[$0]).tag(1 << $0) }
            }.disabled(page.searched)
            Picker("条件", selection: $relation) {
                ForEach(relations.indices.filter { page.searched ? $0 != 1 : [0,1,6,7,8].contains($0) }, id: \.self) {
                    Text(relations[$0]).tag($0)
                }
            }
            if !(1...5).contains(relation) { TextField(relation == 8 ? "下限" : "数值", text: $value).keyboardType(.numbersAndPunctuation) }
            if relation == 8 { TextField("上限", text: $upper).keyboardType(.numbersAndPunctuation) }
            Button(page.searched ? "筛选候选" : "开始搜索") {
                guard (1...5).contains(relation) || Int64(value) != nil, relation != 8 || Int64(upper) != nil else { issue = "请输入有效的整数"; return }
                run(1, [page.epoch,Int64(relation),Int64(mask),Int64(region),Int64(value) ?? 0,Int64(upper) ?? 0])
            }
            if page.searched { Button("清除候选，重新搜索") { relation = 0; run(2, [page.epoch]) } }
        }
    }
    private func manual(_ page: MemoryPage) -> some View {
        DisclosureGroup("手动添加地址") {
            Picker("区域", selection: $manualRegion) {
                ForEach(page.regions) { Text($0.name).tag($0.id) }
            }
            Picker("数值类型", selection: $manualType) {
                ForEach(formats.indices, id: \.self) { Text(formats[$0]).tag($0) }
            }
            TextField("区域内偏移，十六进制", text: $address).autocapitalization(.allCharacters)
            Button("读取地址") {
                guard let region = page.regions.first(where: { $0.id == manualRegion }),
                      let offset = Int(address.lowercased().replacingOccurrences(of: "0x", with: ""), radix: 16),
                      offset >= 0, offset < region.size else { issue = "请输入区域内的有效偏移"; return }
                let item = MemoryAddress(region: region.id, size: region.size, offset: offset, type: manualType, locked: false)
                let data = Data(NECBridge.memory(6, numbers: item.arguments.map { NSNumber(value: $0) }).utf8)
                guard let reading = try? JSONDecoder().decode(MemoryValues.self, from: data).saved.first, let current = reading.value else { issue = "地址或数值格式无效"; return }
                var result = item; result.value = current; result.locked = reading.locked
                select(result)
            }
        }
    }
    private func describe(_ item: MemoryAddress, _ page: MemoryPage) -> String {
        let region = page.regions.first { $0.id == item.region }
        let base = region?.base ?? 0
        return (region?.name ?? "区域不可用") + " · " + String(format: "%08llX", Int64(base) &+ Int64(item.offset)) + " · " + formats[item.type]
    }
    private func select(_ item: MemoryAddress) {
        issue = ""; selection = item; name = item.name ?? ""; replacement = item.value.map { String($0) } ?? ""
    }
    private func row(_ item: MemoryAddress, _ page: MemoryPage) -> some View {
        Button { select(item) } label: {
            VStack(alignment: .leading) {
                Text((item.name.map { $0 + " · " } ?? "") + (item.value.map { String($0) } ?? "无效") + (item.locked ? " · 锁定" : ""))
                Text(describe(item, page)).font(.caption).foregroundColor(.secondary)
            }
        }
    }
    private func editor(_ item: MemoryAddress, _ page: MemoryPage) -> some View {
        Section(describe(item, page)) {
            TextField("目标数值", text: $replacement).keyboardType(.numbersAndPunctuation)
            Button("写入一次") { write(item, page, lock: nil) }
            Button(item.locked ? "解除锁定" : "写入并锁定") { write(item, page, lock: !item.locked) }
            TextField("修改项名称", text: $name)
            Button("保存到本游戏修改表") {
                var named = item; named.name = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(48))
                guard named.name?.isEmpty == false else { issue = "请填写修改项名称"; return }
                persist(saved.filter { $0.id != item.id } + [named])
            }
            if saved.contains(where: { $0.id == item.id }) {
                Button("从修改表移除", role: .destructive) { persist(saved.filter { $0.id != item.id }) }.disabled(item.locked)
            }
            Button("返回候选列表") { selection = nil; issue = "" }
        }
    }
    private func write(_ item: MemoryAddress, _ page: MemoryPage, lock: Bool?) {
        guard let value = Int64(replacement) else { issue = "请输入有效数值"; return }
        var args = [page.epoch] + item.arguments + [value]
        if let lock = lock { args.append(lock ? 1 : 0) }
        run(lock == nil ? 3 : 4, args)
    }
    private func persist(_ items: [MemoryAddress]) {
        guard items.count <= 128 else { issue = "最多保存 128 项"; return }
        let target = table
        let refs = items.map { item -> MemoryAddress in var ref = item; ref.value = nil; ref.locked = false; return ref }
        session.store.perform("正在保存修改表…", operation: { try atomicJSON(refs, to: target) }) { _ in
            saved = items; selection = nil; issue = ""
        }
    }
    private func run(_ action: Int, _ args: [Int64] = []) {
        guard !pending else { return }
        pending = true; session.memoryBusy = true; issue = ""
        if (3...5).contains(action) { session.memoryChanged() }
        NECBridge.cancelSearch(false)
        let url = table
        session.store.queue.async {
            let decoder = JSONDecoder()
            let reply = NECBridge.memory(action, numbers: args.map { NSNumber(value: $0) })
            let problem = (try? decoder.decode([String:String].self, from: Data(reply.utf8)))?["error"]
            let json = problem == nil ? reply : NECBridge.memory(0, numbers: [])
            let result = try? decoder.decode(MemoryPage.self, from: Data(json.utf8))
            var refs: [MemoryAddress] = []
            if byteSize(url) <= 128 * 1024, let data = try? Data(contentsOf: url), let list = try? decoder.decode([MemoryAddress].self, from: data) {
                refs = Array(list.filter { formats.indices.contains($0.type) && $0.offset >= 0 }.prefix(128))
                let values = NECBridge.memory(6, numbers: refs.flatMap(\.arguments).map { NSNumber(value: $0) })
                if let items = try? decoder.decode(MemoryValues.self, from: Data(values.utf8)).saved, items.count == refs.count {
                    for index in refs.indices { refs[index].value = items[index].value; refs[index].locked = items[index].locked }
                }
            }
            DispatchQueue.main.async {
                session.memoryBusy = false; pending = false; page = result; saved = refs
                issue = problem ?? (result == nil ? "无法读取修改器数据" : "")
                if problem == nil { selection = nil }
                if let result = result {
                    if result.searched { region = result.region; mask = result.mask; if relation == 1 { relation = 4 } }
                    manualRegion = result.regions.first?.id ?? 0
                }
            }
        }
    }
}
