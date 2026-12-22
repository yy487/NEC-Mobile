import Foundation
import Darwin

final class GameExport {
    let file: URL
    init(name: String) throws {
        let folder = fileManager.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let safe = name.components(separatedBy: CharacterSet(charactersIn: "/\\:").union(.controlCharacters)).joined(separator: "_")
        guard !["", ".", ".."].contains(safe) else { throw NECError(message: "导出名称无效") }
        file = folder.appendingPathComponent(safe)
        try fileManager.createDirectory(at: folder, withIntermediateDirectories: false)
    }
    deinit { try? fileManager.removeItem(at: file.deletingLastPathComponent()) }
}

enum DiskStorage {
    static var level: Int {
        let value = UserDefaults.standard.object(forKey: "diskCompression") as? Int ?? 9
        return [0,9,19].contains(value) ? value : 9
    }
    static func requireStopped() throws {
        if NECBridge.sessionActive() { throw NECError(message: "请先保存并退出游戏") }
    }
    static func size(_ file: URL) throws -> Int64 {
        let n = NECBridge.mediaLength(file.path)
        guard n > 0, n <= 4 << 30 else { throw NECError(message: "无法读取磁盘容量，或镜像超过 4 GiB") }
        return n
    }
    static func allocated(_ file: URL) -> Int64 {
        let value = try? file.resourceValues(forKeys: [.totalFileAllocatedSizeKey, .fileAllocatedSizeKey])
        return (value?.totalFileAllocatedSize ?? value?.fileAllocatedSize).map(Int64.init) ?? byteSize(file)
    }
    static func packed(_ file: URL) -> Bool {
        guard let handle = try? FileHandle(forReadingFrom: file) else { return false }
        defer { try? handle.close() }
        return (try? handle.read(upToCount: 8)) == Data([78,69,67,90,57,56,56,1])
    }
    static func copy(_ source: URL, to target: URL, level: Int, share: Bool = false) throws {
        try checked(NECBridge.copyMedia(source.path, target: target.path, level: level, shared: share))
    }
    // Only called on an unpublished generated disk or with the emulator stopped.
    @discardableResult
    static func convert(_ file: URL, level: Int, keepSmaller: Bool = false) throws -> Int64 {
        if level == 0 && !packed(file) { return 0 }
        let original = allocated(file)
        let pending = file.deletingLastPathComponent().appendingPathComponent(UUID().uuidString + ".pending")
        defer { try? fileManager.removeItem(at: pending) }
        try copy(file, to: pending, level: level, share: file.pathExtension.lowercased() == "hdi")
        let replacement = allocated(pending)
        if keepSmaller && level > 0 && replacement >= original { return 0 }
        guard rename(pending.path, file.path) == 0 else { throw NECError(message: "无法替换磁盘，已保留原文件") }
        return original - replacement
    }
}

extension LibraryFiles {
    func exportDisk(_ disk: DiskImage, game: Game) throws -> GameExport {
        try DiskStorage.requireStopped()
        let ext = (disk.file as NSString).pathExtension
        let name = (disk.name as NSString).pathExtension.lowercased() == ext ? disk.name : disk.name + "." + ext
        let result = try GameExport(name: name)
        try DiskStorage.copy(mediaURL(game, disk), to: result.file, level: 0)
        return result
    }
}
