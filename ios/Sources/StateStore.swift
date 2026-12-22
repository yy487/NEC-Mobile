import Foundation

struct StateNeedsRestart: Error {}
struct StateInfo { var platform: Int; var owner: String; var mode: Int; var configuration: [String: String]; var first: String; var firstIndex: Int; var second: String; var secondIndex: Int }
final class StateStore {
    static let slots = [1, 2, 3, 4, 5, 6, 7, 0, 8]
    static let undo = Array(9...11), rewind = Array(12...17)
    static let allSlots = slots + undo + rewind
    let gameDirectory: URL
    var root: URL { gameDirectory.appendingPathComponent("states", isDirectory: true) }
    init(_ directory: URL) { gameDirectory = directory }
    func pointer(_ slot: Int) -> URL { root.appendingPathComponent(slot == 0 ? "auto.json" : slot == 7 ? "quick.json" : "slot-\(slot).json") }
    func record(_ slot: Int) throws -> SnapshotPointer? {
        let path = pointer(slot); guard fileManager.fileExists(atPath: path.path) else { return nil }
        let value = try JSONDecoder().decode(SnapshotPointer.self, from: Data(contentsOf: path))
        guard UUID(uuidString: value.folder) != nil else { throw NECError(message: "存档槽记录无效") }; return value
    }
    func folder(_ slot: Int) throws -> URL {
        guard let value = try record(slot) else { throw NECError(message: "此槽没有存档") }
        let path = root.appendingPathComponent(value.folder, isDirectory: true)
        guard fileManager.fileExists(atPath: path.path) else { throw NECError(message: "存档文件缺失") }; return path
    }
    func hasAuto() -> Bool { fileManager.fileExists(atPath: pointer(0).path) }
    static func title(_ slot: Int) -> String {
        if undo.contains(slot) { return "读档前进度" }
        if rewind.contains(slot) { return "倒带" }
        return slot == 0 ? "上次会话" : slot == 7 ? "快速存档" : slot == 8 ? "切换前进度" : "槽 \(slot)"
    }
    func label(_ slot: Int) -> String {
        do { guard let value = try record(slot) else { return Self.title(slot) + " · 空" }; return Self.title(slot) + " · " + value.date.formatted(date: .numeric, time: .shortened) + (value.note.map { "\n" + $0 } ?? "") }
        catch { return Self.title(slot) + " · 无法读取" }
    }
    func history(_ group: [Int]) -> [(Int, SnapshotPointer)] {
        group.compactMap { slot -> (Int, SnapshotPointer)? in
            guard let snapshot = try? record(slot) else { return nil }
            return (slot, snapshot)
        }.sorted { $0.1.date > $1.1.date }
    }
    private func next(_ group: [Int]) throws -> Int {
        for slot in group where try record(slot) == nil { return slot }
        guard let oldest = history(group).last else { throw NECError(message: "历史存档记录无法读取") }
        return oldest.0
    }
    func checkpoint(preview: Data?) throws {
        for slot in Self.allSlots { _ = try record(slot) }
        let free = try gameDirectory.resourceValues(forKeys: [.volumeAvailableCapacityKey]).volumeAvailableCapacity ?? 0
        guard free > 64 << 20 else { throw NECError(message: "倒带需至少预留 64 MB 可用空间") }
        try save(next(Self.rewind), preview: preview)
    }
    func save(_ slot: Int, preview: Data? = nil, deferPrune: Bool = false) throws {
        try fileManager.createDirectory(at: root, withIntermediateDirectories: true)
        let fresh = root.appendingPathComponent(UUID().uuidString.lowercased(), isDirectory: true)
        try fileManager.createDirectory(at: fresh, withIntermediateDirectories: false)
        do {
            let rewind = Self.rewind.contains(slot)
            try checked(rewind ? NECBridge.checkpoint(fresh.path) : NECBridge.state(fresh.path, load: false))
            try compress(fresh)
            try? preview?.write(to: fresh.appendingPathComponent("preview.png"), options: .atomic)
            if rewind && byteSize(fresh) > 16 << 20 { throw NECError(message: "单次倒带超过 16 MB，已暂停自动记录") }
            var date = Date()
            if slot >= 9, let last = history(rewind ? Self.rewind : Self.undo).first {
                date = max(date, last.1.date.addingTimeInterval(0.001))
            }
            try atomicJSON(SnapshotPointer(folder: fresh.lastPathComponent, date: date), to: pointer(slot))
        } catch { try? fileManager.removeItem(at: fresh); throw error }
        if !deferPrune { prune() }
    }
    func loadWithUndo(_ slot: Int, preview: Data?) throws {
        _ = try folder(slot)
        if Self.undo.contains(slot) { try load(slot); return }
        let undoSlot = try next(Self.undo), previous = try record(undoSlot)
        do { try save(undoSlot, preview: preview, deferPrune: true) }
        catch { throw NECError(message: "无法保护当前进度，已取消读档。\(error.localizedDescription)") }
        do { try load(slot) }
        catch is StateNeedsRestart { throw StateNeedsRestart() }
        catch {
            if !error.localizedDescription.contains("recovery failed") {
                if let previous = previous { try atomicJSON(previous, to: pointer(undoSlot)) }
                else { try fileManager.removeItem(at: pointer(undoSlot)) }
                prune()
            }
            throw error
        }
    }
    func setNote(_ text: String, slot: Int, folder: String) throws {
        guard var value = try record(slot), value.folder == folder else { throw NECError(message:"存档已改变，请重新打开此槽") }
        let note = text.trimmingCharacters(in:.whitespacesAndNewlines)
        guard note.count <= 120 else { throw NECError(message:"备注最多 120 个字符") }
        value.note = note.isEmpty ? nil : note
        try atomicJSON(value,to:pointer(slot))
    }
    func load(_ slot: Int) throws {
        let selected = try folder(slot)
        var source = selected, temporary: URL?
        defer { if let temporary = temporary { try? fileManager.removeItem(at: temporary) } }
        if fileManager.fileExists(atPath: selected.appendingPathComponent("machine.bin.gz").path) {
            let directory = root.appendingPathComponent("load-" + UUID().uuidString.lowercased(), isDirectory: true); temporary = directory
            try fileManager.createDirectory(at: directory, withIntermediateDirectories: false)
            for name in ["host.bin", "midi.bin"] { try fileManager.copyItem(at: selected.appendingPathComponent(name), to: directory.appendingPathComponent(name)) }
            let original = selected.appendingPathComponent("original.id")
            if fileManager.fileExists(atPath: original.path) { try fileManager.copyItem(at: original, to: directory.appendingPathComponent("original.id")) }
            try checked(NECBridge.gunzip(selected.appendingPathComponent("machine.bin.gz").path, target: directory.appendingPathComponent("machine.bin").path)); source = directory
        }
        let result = NECBridge.state(source.path, load: true)
        if result == "State machine settings do not match; restore the saved settings first" { throw StateNeedsRestart() }
        try checked(result); try? compress(selected)
        if Self.undo.contains(slot) { try? fileManager.removeItem(at: pointer(slot)) }
        if Self.rewind.contains(slot) {
            for (id, _) in history(Self.rewind) {
                try? fileManager.removeItem(at: pointer(id))
                if id == slot { break }
            }
        }
        prune()
    }
    func remove(_ slot: Int) throws {
        if fileManager.fileExists(atPath: pointer(slot).path) { try fileManager.removeItem(at: pointer(slot)) }
        prune()
    }
    func compress(_ directory: URL, deep: Bool = false) throws {
        let raw = directory.appendingPathComponent("machine.bin"); guard fileManager.fileExists(atPath: raw.path) else { return }
        let packed = directory.appendingPathComponent("machine.bin.gz"), pending = directory.appendingPathComponent("pack-" + UUID().uuidString + ".pending")
        defer { try? fileManager.removeItem(at: pending) }
        try checked(deep ? NECBridge.compactRaw(raw.path,target:pending.path) : NECBridge.gzip(raw.path, target: pending.path))
        if fileManager.fileExists(atPath: packed.path) { _ = try fileManager.replaceItemAt(packed, withItemAt: pending) }
        else { try fileManager.moveItem(at: pending, to: packed) }
        try fileManager.removeItem(at: raw)
    }
    func compact(slot selected: Int? = nil) throws -> Int64 {
        let before = byteSize(root)
        for slot in selected.map({ [$0] }) ?? Self.allSlots where try record(slot) != nil {
            let saved = try folder(slot), packed = saved.appendingPathComponent("machine.bin.gz")
            if fileManager.fileExists(atPath:packed.path) {
                let pending=saved.appendingPathComponent("pack-"+UUID().uuidString+".pending")
                defer { try? fileManager.removeItem(at:pending) }
                try checked(NECBridge.repack(packed.path,target:pending.path))
                if byteSize(pending) < byteSize(packed) { _ = try fileManager.replaceItemAt(packed,withItemAt:pending) }
            } else { try compress(saved,deep:true) }
        }
        return max(0, before - byteSize(root))
    }
    func prune() {
        var retained = Set<String>()
        for slot in Self.allSlots { do { if let value = try record(slot) { retained.insert(value.folder) } } catch { return } }
        for file in (try? fileManager.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)) ?? [] {
            if UUID(uuidString: file.lastPathComponent) != nil && !retained.contains(file.lastPathComponent) { try? fileManager.removeItem(at: file) }
        }
    }
    func info(_ slot: Int) throws -> StateInfo {
        let data = try Data(contentsOf: folder(slot).appendingPathComponent("host.bin")); var offset = 0
        func take(_ count: Int) throws -> Data {
            guard count >= 0, offset <= data.count - count else { throw NECError(message: "存档记录已截断") }
            defer { offset += count }; return data.subdata(in: offset ..< offset + count)
        }
        func number() throws -> Int { Int(Binary.u32(try take(4), 0)) }
        func string() throws -> String { let size = try number(); guard size <= 16384, let result = String(data: try take(size), encoding: .utf8) else { throw NECError(message: "存档字符串无效") }; return result }
        guard String(data: try take(11), encoding: .ascii) == "NECSTATE024" else { throw NECError(message: "存档版本不兼容") }
        let platform = try number(); guard platform == 88 || platform == 98 else { throw NECError(message: "存档平台无效") }
        let mode = try number(), owner = try string(), config = try string()
        let first = try string(), firstIndex = try number(), second = try string(), secondIndex = try number()
        var settings: [String: String] = [:]
        for line in config.split(separator: "\n") { let fields = line.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false); if fields.count == 2 { settings[String(fields[0])] = String(fields[1]) } }
        return StateInfo(platform: platform, owner: owner, mode: mode, configuration: settings, first: first, firstIndex: firstIndex, second: second, secondIndex: secondIndex)
    }
    func references(_ file: String) throws -> Bool {
        for slot in Self.allSlots where try record(slot) != nil {
            let saved = try info(slot)
            if [saved.first, saved.second, saved.configuration["host_hard_disk"] ?? ""].contains(where: { ($0 as NSString).lastPathComponent == file }) { return true }
        }
        return false
    }
}
