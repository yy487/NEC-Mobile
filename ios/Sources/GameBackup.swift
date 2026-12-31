import Foundation

// The iOS manifest keeps the native slot format. A different platform may
// supply disks and settings, but its machine snapshots must stay untouched.
private struct BackupManifest: Codable {
    var format = "NEC-IOS-1"
    var game: Game
    var sizes: [String:Int64]
}

extension LibraryFiles {
    func backup(_ selected: Game) throws -> GameExport {
        try DiskStorage.requireStopped()
        var game = try find(selected.id, platform: selected.platform)
        let original = directory(game), stage = fileManager.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let payload = stage.appendingPathComponent("NEC-Backup", isDirectory: true)
        try fileManager.createDirectory(at: payload, withIntermediateDirectories: true)
        defer { try? fileManager.removeItem(at: stage) }
        var sizes = [String:Int64](), total: Int64 = 0
        func include(_ source: URL, _ path: String, disk: Bool = false) throws {
            if sizes[path] != nil { return }
            let meta = try source.resourceValues(forKeys: [.isSymbolicLinkKey, .isRegularFileKey])
            guard meta.isRegularFile == true, meta.isSymbolicLink != true, source.resolvingSymlinksInPath().path.hasPrefix(root.resolvingSymlinksInPath().path + "/"),
                  sizes.count < 12000 else { throw NECError(message: "备份含无效文件或项目过多") }
            let destination = payload.appendingPathComponent(path)
            let length = disk ? try DiskStorage.size(source) : byteSize(source)
            total += length
            guard total <= 16 << 30 else { throw NECError(message: "单个游戏备份不能超过 16 GiB") }
            try fileManager.createDirectory(at: destination.deletingLastPathComponent(), withIntermediateDirectories: true)
            if disk { try DiskStorage.copy(source, to: destination, level: 0) }
            else { try fileManager.copyItem(at: source, to: destination) }
            sizes[path] = length
        }
        for disk in game.media {
            try include(mediaURL(game,disk), "media/" + disk.file, disk: true)
        }
        for disc in game.discs {
            try disc.validate(in: original)
            for file in disc.members {
                try include(original.appendingPathComponent("cd/" + file), "cd/" + file)
            }
        }
        for name in ["cover.png","memory-items.json","backup.sf2"] where fileManager.fileExists(atPath: original.appendingPathComponent(name).path) {
            try include(original.appendingPathComponent(name), name)
        }
        for folder in ["screenshots","firmware-sources/game","firmware-sources/manual","firmware-sources/legacy"] {
            let path = original.appendingPathComponent(folder)
            if fileManager.fileExists(atPath: path.path) {
                for file in try files(path,limit:12000) { try include(file, folder + "/" + file.lastPathComponent) }
            }
        }
        if game.platform == 98 {
            let choices = try fonts(game)
            if let font = choices.first(where: { $0.id == game.font }) ?? choices.first, font.id.hasPrefix("global/") {
                let filename = UUID().uuidString + "." + font.source.pathExtension
                try include(font.source, "firmware-sources/manual/" + filename)
                game.font = "manual/" + filename
            }
        }
        if game.options["midi_enabled"] == "ON", let custom = UserDefaults.standard.string(forKey: "soundfont") {
            let file = root.appendingPathComponent("midi/" + custom)
            if fileManager.fileExists(atPath: file.path) { try include(file, "backup.sf2") }
        }
        let slots = StateStore(original)
        for slot in StateStore.slots where try slots.record(slot) != nil {
            let pointer = slots.pointer(slot), dir = try slots.folder(slot)
            try include(pointer, "states/" + pointer.lastPathComponent)
            let parts = ["host.bin","midi.bin","machine.bin","machine.bin.gz","preview.png"].filter { fileManager.fileExists(atPath: dir.appendingPathComponent($0).path) }
            guard parts.contains("host.bin"), parts.contains("midi.bin"), parts.contains("machine.bin") != parts.contains("machine.bin.gz") else {
                throw NECError(message: StateStore.title(slot) + "不完整，未生成备份")
            }
            for part in parts { try include(dir.appendingPathComponent(part), "states/\(dir.lastPathComponent)/\(part)") }
        }
        try atomicJSON(BackupManifest(format: game.discs.isEmpty ? "NEC-IOS-1" : "NEC-IOS-2", game: game, sizes: sizes), to: payload.appendingPathComponent("manifest.json"))
        let export = try GameExport(name: String(game.name.prefix(48)) + ".necsave")
        var error: NSError?, failure: Error?
        NSFileCoordinator().coordinate(readingItemAt: payload, options: .forUploading, error: &error) { archive in
            do { try fileManager.copyItem(at: archive, to: export.file) } catch { failure = error }
        }
        if let error = error { throw error }
        if let failure = failure { throw failure }
        guard (try export.file.resourceValues(forKeys: [.isRegularFileKey])).isRegularFile == true else {
            throw NECError(message: "无法创建游戏备份")
        }
        return export
    }

    func restoreBackup(_ archive: URL) throws -> Game {
        try DiskStorage.requireStopped()
        let stage = fileManager.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        defer { try? fileManager.removeItem(at: stage) }
        try checked(NECBridge.extractBackup(archive.path, target: stage.path))
        let payload = fileManager.fileExists(atPath: stage.appendingPathComponent("manifest.json").path) ? stage : stage.appendingPathComponent("NEC-Backup")
        let manifest = payload.appendingPathComponent("manifest.json")
        guard byteSize(manifest) > 0, byteSize(manifest) <= 4 << 20 else { throw NECError(message: "缺少可读取的备份清单") }
        let data = try Data(contentsOf: manifest)
        let android = (try JSONSerialization.jsonObject(with: data) as? [String:Any])?["format"] as? String == "NEC-GAME-1"
        var game: Game
        if android {
            game = try androidGame(data)
        } else {
            let backup = try JSONDecoder().decode(BackupManifest.self, from: data)
            guard ["NEC-IOS-1","NEC-IOS-2"].contains(backup.format) else { throw NECError(message: "不支持的备份版本") }
            game = backup.game
            let contents = try files(payload, limit: 12001).filter { $0 != manifest }
            guard contents.count == backup.sizes.count else { throw NECError(message: "备份文件数量与清单不一致") }
            for file in contents {
                let name = String(file.path.dropFirst(payload.path.count + 1))
                guard backup.sizes[name] == byteSize(file) else { throw NECError(message: "备份文件长度与清单不一致") }
            }
        }
        guard [88,98].contains(game.platform), !game.media.isEmpty, game.media.count <= 512,
              (0..<(game.platform == 88 ? 6 : 3)).contains(game.mode), game.playMillis >= 0 && game.playMillis < 1_000_000_000_000,
              !game.font.contains("\n"), !game.firmwareRevision.contains("\n"), ["auto","hdd","floppy"].contains(game.bootDevice) else {
            throw NECError(message: "游戏配置无效")
        }
        try game.checkDiscIndex()
        let allowed = schema.platforms[String(game.platform)] ?? []
        game.options = game.options.filter { key, value in
            guard let option = allowed.first(where: { $0.key == key }) else { return false }
            return option.range ? Int(value).map { $0 >= option.min && $0 <= option.max } == true : option.values.contains(value)
        }
        game.id = UUID().uuidString.lowercased()
        game.name = String(game.name.prefix(69)) + (android ? " · Android" : " · 还原")
        game.lastPlaySession = ""; game.lastPlayMillis = 0
        let destination = directory(game)
        let media = destination.appendingPathComponent("media", isDirectory: true)
        try fileManager.createDirectory(at: media, withIntermediateDirectories: true)
        do {
            var names = Set<String>()
            for i in game.media.indices {
                let file = game.media[i].file
                guard file.range(of: #"^[A-Za-z0-9_.-]{1,200}$"#, options: .regularExpression) != nil,
                      names.insert(file.lowercased()).inserted else { throw NECError(message: "备份磁盘名称无效或重复") }
                let source = payload.appendingPathComponent("media/" + file)
                guard let ext = try Self.diskExtension(source, platform: game.platform), ext == source.pathExtension.lowercased() else { throw NECError(message: "备份磁盘格式无效") }
                let target = media.appendingPathComponent(file)
                try DiskStorage.copy(source, to: target, level: DiskStorage.level, share: ext == "hdi")
                game.media[i].titles = try Binary.titles(target, platform: game.platform)
            }
            if !game.discs.isEmpty {
                let cd = destination.appendingPathComponent("cd", isDirectory: true)
                try fileManager.createDirectory(at: cd, withIntermediateDirectories: false)
                for disc in game.discs {
                    try disc.validate(in: payload)
                    for name in disc.members {
                        try fileManager.copyItem(at: payload.appendingPathComponent("cd/" + name), to: cd.appendingPathComponent(name))
                    }
                }
            }
            try validate(game, restoring: true)
            for name in ["cover.png","screenshots","firmware-sources/game","firmware-sources/manual","firmware-sources/legacy","memory-items.json","backup.sf2"] {
                let source = payload.appendingPathComponent(name)
                if !fileManager.fileExists(atPath: source.path) { continue }
                if name == "backup.sf2" && (byteSize(source) > 64 << 20 || !NECBridge.validSoundFont(source.path)) { throw NECError(message: "备份音色无效") }
                let target = destination.appendingPathComponent(name)
                try fileManager.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
                try fileManager.copyItem(at: source, to: target)
            }
            if !android { try restoreSlots(from: payload, game: game) }
            try save(game)
            return game
        } catch { try? fileManager.removeItem(at: destination); throw error }
    }

    private func restoreSlots(from payload: URL, game: Game) throws {
        let source = StateStore(payload), target = StateStore(directory(game))
        for slot in StateStore.slots {
            guard let pointer = try source.record(slot) else { continue }
            let folder = try source.folder(slot), info = try source.info(slot)
            let prior = (info.owner as NSString).lastPathComponent
            _ = try game.savedDisc(info.configuration["startup_cd_rom"])
            guard info.platform == game.platform, UUID(uuidString: prior) != nil, info.owner.hasSuffix("/NECMobile/pc\(game.platform)/games/" + prior),
                  fileManager.fileExists(atPath: folder.appendingPathComponent("midi.bin").path),
                  fileManager.fileExists(atPath: folder.appendingPathComponent("machine.bin").path) != fileManager.fileExists(atPath: folder.appendingPathComponent("machine.bin.gz").path)
            else { throw NECError(message: "备份存档平台或目录无效") }
            for path in [info.first,info.second,info.configuration["host_hard_disk"] ?? ""] where !path.isEmpty {
                guard game.media.contains(where: { path == info.owner + "/media/" + $0.file }) else { throw NECError(message: "备份存档缺少挂载磁盘") }
            }
            let restored = target.root.appendingPathComponent(pointer.folder)
            try fileManager.createDirectory(at: target.root, withIntermediateDirectories: true)
            if !fileManager.fileExists(atPath: restored.path) {
                try fileManager.copyItem(at: folder, to: restored)
                try Data(prior.utf8).write(to: restored.appendingPathComponent("original.id"), options: .atomic)
            }
            try atomicJSON(pointer, to: target.pointer(slot))
        }
    }

    private func androidGame(_ data: Data) throws -> Game {
        guard let manifest = try JSONSerialization.jsonObject(with: data) as? [String:Any], let platform = manifest["platform"] as? Int,
              let row = manifest["game"] as? [String:Any], let title = row["name"] as? String,
              let entries = row["media"] as? [[String:Any]] else { throw NECError(message: "Android 备份记录无效") }
        var game = Game(name: title, platform: platform)
        if let discs = row["cds"] {
            game.cds = try JSONDecoder().decode([OpticalDisc].self, from: JSONSerialization.data(withJSONObject: discs))
        }
        if let cd = row["cd"] as? String, !cd.isEmpty { game.cd = cd }
        if let input = manifest["input"] as? [String: Any] {
            game.crtMode = input[".crt"] as? Int
            if let mode = input[""] as? Int, (0...2).contains(mode) { game.input.mode = ["auto","mouse","keys"][mode] }
            if let last = input[".last"] as? Int { game.input.last = last == 1 ? "mouse" : "keys" }
        }
        game.mode = row["mode"] as? Int ?? 0
        game.playMillis = row["playTimeMillis"] as? Int64 ?? 0
        game.options = row["machineOptions"] as? [String:String] ?? [:]
        game.favorite = row["favorite"] as? Bool; game.category = row["category"] as? String
        game.font = row["fontSelection"] as? String ?? ""
        game.bootDevice = row["bootDevice"] as? String ?? "auto"
        game.startupHint = "已迁移磁盘、游戏内进度和兼容配置。Android 即时档保留在原备份中。"
        for entry in entries {
            guard let path = entry["path"] as? String, let name = entry["name"] as? String else { throw NECError(message: "缺少磁盘记录") }
            let role = (entry["generated"] as? [String:Any])?["role"] as? String ?? ""
            game.media.append(DiskImage(file: (path as NSString).lastPathComponent, name: name, titles: [""], role: role))
        }
        func reference(_ key: String) -> DiskRef? {
            guard let path = row[key] as? String, !path.isEmpty else { return nil }
            return DiskRef(file: (path as NSString).lastPathComponent, index: row[key+"Index"] as? Int ?? 0)
        }
        game.floppyA = reference("first"); game.floppyB = reference("second"); game.hardDisk = reference("hardDisk")
        game.userDisk = reference("userDisk")?.file
        return game
    }
}
