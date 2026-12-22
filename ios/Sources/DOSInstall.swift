import Foundation

extension LibraryFiles {
    private func stagedPaths(_ images: [DiskFacts], game: Game, stage: URL, root: String?, tbs: Bool) throws -> [String:URL] {
        struct Member: Decodable { var path, host: String; var directory: Bool }
        var result = [String:URL]()
        for item in images {
            guard item.supported && !item.inferred && (!item.disk.hard || item.partitions == 1) else {
                throw NECError(message: "该卷只能检查或按原盘启动 · " + item.disk.name)
            }
            let json = NECBridge.extractDisk(mediaURL(game,item.disk).path, target: stage.path)
            guard let members = try? JSONDecoder().decode([Member].self, from: Data(json.utf8)) else {
                throw NECError(message: "提取磁盘失败 · " + String(json.prefix(180)))
            }
            for member in members {
                guard let raw = member.path.data(using: .isoLatin1), let path = String(data: raw, encoding: oemJapanese), try oem(path) == raw else {
                    throw NECError(message: "磁盘内文件名无法按 CP932 还原")
                }
                let host = URL(fileURLWithPath: member.host, isDirectory: member.directory)
                var name = path.uppercased()
                if tbs && name.range(of: #"^TBS(0[1-9]|10)\.INS$"#, options: .regularExpression) == nil { continue }
                if let prefix = root, !prefix.isEmpty {
                    if name + "/" == prefix && member.directory { continue }
                    guard name.hasPrefix(prefix) else { throw NECError(message: "根目录提升遇到其他文件，保留原盘") }
                    name = String(name.dropFirst(prefix.count))
                }
                if let old = result[name] {
                    guard old.hasDirectoryPath == member.directory,
                          member.directory || fileManager.contentsEqual(atPath: old.path, andPath: host.path) else {
                        throw NECError(message: "盘组有同名不同内容的文件，未合并 · " + name)
                    }
                } else {
                    guard result.count < 8192 else { throw NECError(message: "安装文件过多") }
                    result[name] = host
                }
            }
        }
        if tbs {
            var archive = TBSArchive(stage: stage)
            return try archive.expand(result, files: self)
        }
        return result
    }

    private func newHardDisk(_ game: inout Game, name: String, role: String, configuration: String?, build: (URL) throws -> Void) throws {
        var result: DiskImage
        if let config = configuration, let existing = game.media.first(where: { $0.configuration == config && $0.role == role }) {
            guard diskInfo(mediaURL(game,existing))["boot"] as? String == "ready" else {
                throw NECError(message: "已有游戏硬盘无法识别，已保留现有文件，请检查盘位")
            }
            result = existing
        } else {
            let id = UUID().uuidString.lowercased()
            let media = directory(game).appendingPathComponent("media")
            let pending = media.appendingPathComponent(id + ".pending.hdi")
            let target = media.appendingPathComponent(id + ".hdi")
            defer { try? fileManager.removeItem(at: pending) }
            try build(pending)
            try DiskStorage.convert(pending, level: DiskStorage.level)
            try fileManager.moveItem(at: pending, to: target)
            result = DiskImage(file: target.lastPathComponent, name: name, titles: [""], role: role, configuration: configuration)
            game.media.append(result)
        }
        game.hardDisk = DiskRef(file: result.file)
        game.floppyA = nil; game.floppyB = nil; game.bootDevice = "hdd"; game.startupReady = true
        game.startupHint = result.name
    }

    func installDisks(_ game: inout Game, images: [DiskFacts], entry: String, root: String? = nil,
                      auxiliary: Bool = false, extendOnly: Bool = false, tbs: Bool = false) throws {
        let original = game
        let config = (["FreeDOS-v2", entry, root ?? "*", String(auxiliary), String(extendOnly), String(tbs)] + images.map { $0.disk.file }).joined(separator: "\n")
        let template = extendOnly ? mediaURL(game,images[0].disk) : try asset("boot/freedos-v2.hdi")
        let name = "游戏硬盘 · " + entry + (auxiliary ? " · 辅助 B" : "")
        try newHardDisk(&game, name: name, role: "installed", configuration: config) { target in
            let stage = self.directory(original).appendingPathComponent("dos-install-" + UUID().uuidString, isDirectory: true)
            try fileManager.createDirectory(at: stage, withIntermediateDirectories: false)
            defer { try? fileManager.removeItem(at: stage) }
            let tree = extendOnly ? [:] : try self.stagedPaths(images, game: original, stage: stage, root: root, tbs: tbs)
            let ordered = tree.keys.sorted { a,b in
                let left = a.split(separator: "/").count, right = b.split(separator: "/").count
                return left == right ? a < b : left < right
            }
            let entries: [[String:Any]] = try ordered.map { ["host": tree[$0]!.path, "name": try oem($0)] }
            let custom = root != nil || extendOnly
            let path = "\\NECGAME\\" + entry.replacingOccurrences(of: "/", with: "\\")
            let working = path.lastIndex(of: "\\").map { String(path[..<$0]) } ?? "\\NECGAME"
            let start = "@ECHO OFF\r\nA:\r\nCD " + working + "\r\nA:" + path + "\r\n"
            let initScript = String(data: NECBridge.dosAutoexec(template.path), encoding: oemJapanese) ?? ""
            let auto = initScript.replacingOccurrences(of: "\u{1a}", with: "") + "\r\nA:\\NECMOB\\START.BAT\r\n"
            try checked(NECBridge.rebuildDisk(template.path, target: target.path, files: entries, startup: custom ? Data() : try oem(start),
                                               autoexec: custom ? Data() : try oem(auto), rootLayout: custom, auxiliary: auxiliary))
        }
        game.startupEntry = entry
    }
    func installTBS(_ game: inout Game, disks: [DiskFacts]) throws {
        var volumes = [DiskFacts]()
        for i in 1...10 {
            let name = String(format: "TBS%02d.INS", i)
            let matches = disks.filter { !$0.disk.hard && $0.files.contains(name) }
            guard matches.count == 1 else { throw NECError(message: "安装盘缺失或重复 · " + name) }
            volumes.append(matches[0])
        }
        guard disks.count == 10, Set(volumes.map { $0.disk.file }).count == 10,
              volumes[0].files.contains("INSTALL.EXE"), volumes[9].files.contains("INSTALL2.EXE") else {
            throw NECError(message: "安装盘组不一致，请核对十张原盘和安装入口")
        }
        try installDisks(&game, images: volumes, entry: "TBS/TBS.EXE", root: "", tbs: true)
    }
    func prepareInstaller(_ game: inout Game, inventory: DiskInventory, run: Bool, source: String, entry: String) throws {
        let auto = "@ECHO OFF\r\nA:\\NECMOB\\START.BAT\r\n"
        let disk: DiskFacts, template: URL
        if run {
            guard let target = game.media.last(where: { $0.role == "installer" && (source.isEmpty || $0.file == source) }) else {
                throw NECError(message: "请先完成安装并选择安装目标硬盘")
            }
            template = mediaURL(game,target)
            disk = DiskFacts(disk: target, info: diskInfo(template))
            guard disk.boot == "ready", disk.partitions == 1, disk.info["autoexec"] as? String == auto,
                  disk.batches.contains(where: { $0["path"] == "NECMOB/START.BAT" }) else {
                throw NECError(message: "安装器已更换启动方式，请选择现有盘位启动，原硬盘已保留")
            }
        } else {
            let candidates = inventory.sources.filter {
                !$0.disk.hard && $0.supported && !$0.inferred && (source.isEmpty ? !$0.installers.isEmpty : source == $0.disk.file)
            }
            guard candidates.count == 1 else { throw NECError(message: "请指定第一张可读安装软盘") }
            disk = candidates[0]
            template = try asset("boot/freedos-v2.hdi")
        }
        let wanted = entry.replacingOccurrences(of: "\\", with: "/").uppercased()
        let choices = disk.programs.filter {
            !["COMMAND.COM","AUTOEXEC.BAT","NECMOB/START.BAT"].contains($0.uppercased()) &&
            (wanted.isEmpty ? DiskFacts.installer($0) != run : $0.uppercased() == wanted)
        }
        guard choices.count == 1 else { throw NECError(message: "请从所选磁盘指定一个启动程序") }
        let command = choices[0], drive = run ? "A:" : "B:"
        for part in command.split(separator: "/") { try dosComponent(String(part)) }
        let folder = (command as NSString).deletingLastPathComponent.replacingOccurrences(of: "/", with: "\\")
        let startup = try oem("@ECHO OFF\r\n\(drive)\r\nCD \\\(folder)\r\n\(drive)\\\(command.replacingOccurrences(of: "/", with: "\\"))\r\n")
        let name = (run ? "已安装游戏" : "安装目标硬盘") + " · " + command
        try newHardDisk(&game, name: name, role: run ? "installed" : "installer", configuration: nil) { target in
            if run { try checked(NECBridge.installedDisk(template.path, target: target.path, startup: startup)) }
            else { try checked(NECBridge.buildDos(template.path, target: target.path, files: [], startup: startup, autoexec: try oem(auto))) }
        }
        if !run {
            game.floppyA = DiskRef(file: disk.disk.file)
            game.startupHint = "重新启动后选择 A: 硬盘作为安装目标，首张软盘为 B:。完成后退出，选择“启动已安装程序”。"
        }
        game.startupEntry = command; game.startupSource = disk.disk.file
    }
}
