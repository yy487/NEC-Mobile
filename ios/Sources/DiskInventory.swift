import Foundation

struct DiskFacts {
    let disk: DiskImage
    let info: [String: Any]
    var supported: Bool { info["supported"] as? Bool == true }
    var inferred: Bool { info["inferred"] as? Bool == true }
    var boot: String { info["boot"] as? String ?? "" }
    var bootable: Bool { ["ready","custom"].contains(boot) }
    var partitions: Int { info["partitions"] as? Int ?? 0 }
    var paths: [String] { (info["paths"] as? [String] ?? []).map { $0.uppercased() } }
    var files: [String] { (info["files"] as? [String] ?? []).map { $0.uppercased() } }
    var programs: [String] { info["programs"] as? [String] ?? [] }
    var configs: [[String:String]] { info["configs"] as? [[String:String]] ?? [] }
    var batches: [[String:String]] { info["batches"] as? [[String:String]] ?? [] }
    var installers: [String] { programs.filter(Self.installer) }
    static func installer(_ path: String) -> Bool {
        path.range(of: #"(?i)(^|/)(INSTALL[0-9]*|INST|SETUP|INS|HDINST|HDINSTAL|HDSETUP|HDCOPY)\.(EXE|COM|BAT)$"#, options: .regularExpression) != nil
    }
    var diagnostic: String {
        if !supported {
            let reason = info["reason"] as? String ?? "未识别文件系统"
            if reason.contains("N88 FAT8") { return "N88 FAT8 专用原盘，使用现有盘位" }
            if reason.contains("ELF-DOS") { return "ELF-DOS 专用引导，使用现有盘位" }
            return "保留原盘 · " + reason
        }
        let type = info["fat"] as? String ?? "DOS"
        let role = bootable ? "系统盘" : !installers.isEmpty ? "安装盘" : disk.hard ? "数据硬盘" : "数据盘"
        var result = [role, type, inferred ? "缺少 BPB，仅供只读诊断" : boot]
        if disk.hard { result.append("\(partitions) 个分区") }
        result.append(contentsOf: installers)
        for config in configs {
            let lines = (config["text"] ?? "").components(separatedBy: .newlines)
            for line in lines.prefix(40) where line.uppercased().range(of: #"^\s*(SHELL|DEVICE(HIGH)?)\s*="#, options: .regularExpression) != nil {
                result.append(String(line.prefix(100)))
            }
        }
        return result.joined(separator: " · ")
    }
}

struct DiskInventory {
    let images: [DiskFacts]
    let users: Set<String>
    let notes: String
    let memory: Int
    let mouse: Bool
    var sources: [DiskFacts] { images.filter { !users.contains($0.disk.file) } }

    init(game: Game, files: LibraryFiles) {
        let originals = game.media.filter { $0.role.isEmpty }
        let images = originals.map { DiskFacts(disk: $0, info: files.diskInfo(files.mediaURL(game, $0))) }
        self.images = images
        let markers = images.contains { $0.bootable && $0.paths.contains("DATA/DISKID0.DAT") }
            && images.contains { !$0.bootable && $0.paths.contains("DATA/DISKID2.DAT") }
        var users = Set<String>(), rows = [String]()
        var ems = 0, hasMemoryDriver = false, hasMouse = false, windows = false
        var packages = Set<String>()
        for item in images {
            let disk = item.disk, paths = item.paths
            let named = disk.name.range(of: #"(?i)(^|[ _.-])(USER|SAVE)([ _.-]?DIS[CK])?[ _.-]*[0-9]*\.[^.]+$"#, options: .regularExpression) != nil
            let saveMarker = markers && paths.contains("DATA/DISKID1.DAT") && !item.files.contains("DATA/DISKID1.DAT") &&
                paths.allSatisfy { $0.range(of: #"^DATA(/(DISKID1\.DAT|SAVEDAT[1-6]\.(DAT|GRP)))?$"#, options: .regularExpression) != nil }
            if !item.bootable && !disk.hard && ((named && item.programs.isEmpty) || saveMarker || game.userDisk == disk.file) { users.insert(disk.file) }
            let ids = paths.filter { $0.range(of: #"(^|/)(DISKID[0-9]{1,2}\.DAT|DISK\.[0-9]{1,3}|TBS[0-9]{2}\.INS)$"#, options: .regularExpression) != nil }
            packages.formUnion(ids.filter { $0.hasPrefix("TBS") })
            let role = users.contains(disk.file) ? "用户盘" : item.diagnostic
            rows.append(([disk.name, role] + Array(ids.prefix(10))).joined(separator: " · "))
            windows = windows || paths.contains("WINDOWS/WIN.COM")
            hasMouse = hasMouse || paths.contains { $0.hasSuffix("MOUSE.SYS") || $0.hasSuffix("MOUSE.COM") || $0.hasSuffix("MOUSE.EXE") }
            for config in item.configs {
                let text = (config["text"] ?? "").uppercased()
                hasMemoryDriver = hasMemoryDriver || text.contains("HIMEM.SYS") || text.contains("EMM386")
                hasMouse = hasMouse || text.contains("MOUSE.")
                for word in text.split(whereSeparator: { $0.isWhitespace }) where word.hasPrefix("/EM:") || word.hasPrefix("/EM=") {
                    ems = max(ems, Int(word.dropFirst(4)) ?? 0)
                }
            }
        }
        if !packages.isEmpty {
            let missing = (1...10).map { String(format: "TBS%02d.INS", $0) }.filter { !packages.contains($0) }
            if !missing.isEmpty { rows.append("缺少安装盘 · " + missing.joined(separator: "、")) }
        }
        if users.count > 1 { rows.append("有多张用户盘候选，请手动指定") }
        let extended = images.contains { $0.disk.hard || !$0.installers.isEmpty } || hasMemoryDriver
        memory = windows || ems > 6144 ? 13 : extended ? 7 : 3
        rows.append("建议扩展内存 \(memory) MB。扩展内存不能代替常规内存或 DOS 驱动。")
        if hasMouse { rows.append("发现鼠标驱动，可试用触控板。") }
        self.users = users; mouse = hasMouse; notes = rows.joined(separator: "\n")
    }
    func apply(to game: inout Game) {
        if game.disk(game.userDisk.map { DiskRef(file: $0) }) == nil { game.userDisk = users.count == 1 ? users.first : nil }
        game.diagnostics = notes; game.memorySuggestion = memory; game.mouseSuggestion = mouse
        if game.played == nil {
            if game.options["np2kai_ExMemory"] == nil { game.options["np2kai_ExMemory"] = String(memory) }
            if game.options["np2kai_FastMC"] == nil { game.options["np2kai_FastMC"] = "ON" }
        }
    }
    func second(_ first: DiskFacts) -> DiskRef? {
        let candidates = sources.filter { !$0.disk.hard && $0.disk.file != first.disk.file }
        func number(_ disk: DiskFacts) -> Int {
            for path in disk.paths {
                if path.hasPrefix("DISK."), let n = Int(path.dropFirst(5)) { return n }
                if path.hasSuffix(".DAT"), let id = path.range(of: "DISKID"), let n = Int(path[id.upperBound...].dropLast(4)) { return n }
            }
            return Int.max
        }
        return candidates.min { number($0) < number($1) }.map { DiskRef(file: $0.disk.file) }
    }
}
