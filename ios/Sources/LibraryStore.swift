import Foundation
import Combine
import UIKit
import UniformTypeIdentifiers

final class LibraryFiles {
    let root: URL
    var inbox: URL { root.deletingLastPathComponent().appendingPathComponent("导入", isDirectory: true) }
    let schema: OptionSchema
    static let supported98 = ["d88", "88d", "d98", "98d", "nfd", "fdi", "hdi", "nhd", "hdd", "thd", "xdf", "hdm"]
    static let supported88 = ["d88", "88d"]
    init() throws {
        root = fileManager.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("NECMobile", isDirectory: true)
        try fileManager.createDirectory(at: root, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
        schema = try JSONDecoder().decode(OptionSchema.self, from: Data(contentsOf: Self.assets.appendingPathComponent("machine-options.json")))
        try? fileManager.createDirectory(at: inbox, withIntermediateDirectories: true)
    }
    static var assets: URL { Bundle.main.bundleURL.appendingPathComponent("AppResources", isDirectory: true) }
    func platformRoot(_ platform: Int) -> URL { root.appendingPathComponent("pc\(platform)", isDirectory: true) }
    func directory(_ game: Game) -> URL { platformRoot(game.platform).appendingPathComponent("games/\(game.id)", isDirectory: true) }
    func mediaURL(_ game: Game, _ disk: DiskImage) -> URL { directory(game).appendingPathComponent("media/\(disk.file)") }
    func path(_ game: Game, _ ref: DiskRef?) throws -> String {
        guard let ref = ref else { return "" }
        guard let disk = game.disk(ref), disk.titles.indices.contains(ref.index), fileManager.fileExists(atPath: mediaURL(game, disk).path) else { throw NECError(message: "存档或盘位使用的镜像已移除") }
        return mediaURL(game, disk).path
    }
    func list(_ platform: Int) throws -> [Game] {
        let path = platformRoot(platform).appendingPathComponent("games.json")
        guard fileManager.fileExists(atPath: path.path) else { return [] }
        let result = try JSONDecoder().decode([Game].self, from: Data(contentsOf: path))
        for game in result {
            try game.checkDiscIndex()
            guard UUID(uuidString: game.id) != nil, game.platform == platform, game.media.allSatisfy({ ($0.file as NSString).lastPathComponent == $0.file && !$0.file.contains("/") && !$0.file.contains("\\") }) else { throw NECError(message: "游戏记录无效") }
        }
        return result
    }
    func find(_ id: String, platform: Int) throws -> Game {
        guard let game = try list(platform).first(where: { $0.id == id }) else { throw NECError(message: "找不到游戏记录") }; return game
    }
    func save(_ value: Game) throws {
        try value.checkDiscIndex()
        var game = value; game.name = game.name.trimmingCharacters(in: .whitespacesAndNewlines)
        game.category = game.category?.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !game.name.isEmpty, game.name.count <= 80 else { throw NECError(message: "游戏名称需为 1–80 个字符") }
        var entries = try list(game.platform); if let index = entries.firstIndex(where: { $0.id == game.id }) { entries[index] = game } else { entries.append(game) }
        try atomicJSON(entries, to: platformRoot(game.platform).appendingPathComponent("games.json"))
    }
    func saveEdits(_ edited: Game) throws -> Game {
        let latest = try find(edited.id, platform: edited.platform)
        var merged = edited
        merged.played = latest.played; merged.playMillis = latest.playMillis
        merged.lastPlaySession = latest.lastPlaySession; merged.lastPlayMillis = latest.lastPlayMillis
        merged.lastMachineInfo = latest.lastMachineInfo; merged.firmwareRevision = latest.firmwareRevision
        merged.input = latest.input
        merged.crtMode = latest.crtMode
        merged.cds = latest.cds
        merged.compatibility = latest.compatibility
        merged.media = latest.media.map { disk in
            var result = disk; if let name = edited.media.first(where: { $0.file == disk.file })?.name { result.name = name }; return result
        }
        merged.name = merged.name.trimmingCharacters(in: .whitespacesAndNewlines)
        try save(merged); return merged
    }
    func update(_ id: String, platform: Int, change: (inout Game) throws -> Void) throws {
        var game = try find(id, platform: platform); try change(&game); try save(game)
    }
    func remove(_ game: Game) throws {
        let entries = try list(game.platform).filter { $0.id != game.id }
        try atomicJSON(entries, to: platformRoot(game.platform).appendingPathComponent("games.json")); try fileManager.removeItem(at: directory(game))
    }
    func removeDisk(_ game: Game, disk: DiskImage) throws {
        let current = try find(game.id,platform:game.platform)
        guard current.media.contains(where:{$0.file==disk.file}) else { throw NECError(message:"该磁盘已移除") }
        guard ![current.floppyA?.file, current.floppyB?.file, current.hardDisk?.file].contains(disk.file) else { throw NECError(message: "请先从默认盘位移除这张盘") }
        guard try !StateStore(directory(game)).references(disk.file) else { throw NECError(message: "即时档正在引用这张盘，请先管理对应槽位") }
        var edited=current; edited.media.removeAll{$0.file==disk.file}; try save(edited)
        let file=mediaURL(current,disk)
        if fileManager.fileExists(atPath:file.path) {
            do { try fileManager.removeItem(at:file) }
            catch { try save(current); throw NECError(message:"文件删除失败，已保留磁盘记录，释放 0 B") }
        }
    }
    func asset(_ relative: String) throws -> URL {
        let target = root.appendingPathComponent("templates/\(relative)")
        if fileManager.fileExists(atPath: target.path) { return target }
        let source = Self.assets.appendingPathComponent("dos/\(relative).gz")
        try fileManager.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
        let temporary = target.deletingLastPathComponent().appendingPathComponent(UUID().uuidString)
        defer { try? fileManager.removeItem(at: temporary) }
        try checked(NECBridge.gunzip(source.path, target: temporary.path))
        if relative == "boot/freedos-v2.hdi" {
            let index = temporary.appendingPathExtension("pending")
            defer { try? fileManager.removeItem(at: index) }
            try DiskStorage.copy(temporary, to: index, level: 9, share: true)
            try fileManager.moveItem(at: index, to: target)
        } else { try fileManager.moveItem(at: temporary, to: target) }
        return target
    }
    func diskInfo(_ file: URL) -> [String: Any] {
        var result = (try? JSONSerialization.jsonObject(with: Data(NECBridge.inspectDisk(file.path).utf8))) as? [String: Any] ?? [:]
        func decode(_ value: String) -> String { value.data(using: .isoLatin1).flatMap { String(data: $0, encoding: oemJapanese) } ?? value }
        for key in ["programs", "paths", "files", "driveBProbes"] {
            if let names = result[key] as? [String] { result[key] = names.map(decode) }
        }
        for key in ["configs","batches"] {
            if let rows = result[key] as? [[String:String]] { result[key] = rows.map { $0.mapValues(decode) } }
        }
        for key in ["autoexec", "config"] { if let text = result[key] as? String { result[key] = decode(text) } }
        if let entries = result["entries"] as? [[String: Any]] { result["entries"] = entries.map { entry in var value = entry; if let name = value["name"] as? String { value["name"] = decode(name) }; return value } }
        return result
    }
    func validate(_ game: Game, restoring: Bool = false) throws {
        try game.checkDiscIndex()
        try game.optical?.validate(in: directory(game))
        for ref in [game.floppyA, game.floppyB, game.hardDisk] { _ = try path(game, ref) }
        guard game.floppyA == nil || game.floppyA != game.floppyB else { throw NECError(message: "同一内嵌盘不能同时装入 A、B") }
        guard game.platform == 98 || game.hardDisk == nil else { throw NECError(message: "PC-88 使用软盘启动") }
        if !restoring {
            if game.bootDevice == "hdd" { guard game.hardDisk != nil else { throw NECError(message: "请选择硬盘启动镜像") } }
            else if game.floppyA == nil && game.hardDisk == nil { throw NECError(message: "请选择启动盘") }
        }
        for ref in [game.floppyA, game.floppyB] { if let disk = game.disk(ref), disk.hard { throw NECError(message: "软驱需要软盘镜像") } }
        if let disk = game.disk(game.hardDisk), !disk.hard { throw NECError(message: "硬盘槽需要硬盘镜像") }
    }
    func files(_ source: URL, depth: Int = 0, includeDirectories:Bool=false, limit: Int = 4096) throws -> [URL] {
        guard depth <= 12 else { throw NECError(message: "目录层级过深") }
        let values = try source.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey, .fileSizeKey])
        guard values.isSymbolicLink != true else { throw NECError(message: "导入目录包含符号链接") }
        if values.isDirectory != true { return [source] }
        var result: [URL] = includeDirectories && depth>0 ? [source] : []
        for child in try fileManager.contentsOfDirectory(at: source, includingPropertiesForKeys: nil, options: .skipsHiddenFiles) {
            result += try files(child, depth: depth + 1,includeDirectories:includeDirectories,limit:limit); guard result.count <= limit else { throw NECError(message: "请选择单款游戏目录") }
        }
        return result
    }
    static func diskExtension(_ source: URL, platform: Int) throws -> String? {
        let ext = source.pathExtension.lowercased()
        if platform == 88 { return supported88.contains(ext) ? ext : nil }
        let magic = NECBridge.mediaHeader(source.path, offset: 0, length: 15) ?? Data()
        if magic.starts(with: "T98FDDIMAGE.".utf8) || ext == "nfd" {
            guard magic == Data("T98FDDIMAGE.R0\0".utf8) || magic == Data("T98FDDIMAGE.R1\0".utf8) else {
                throw NECError(message: "不支持的 NFD 版本或文件头")
            }
            return "nfd"
        }
        return supported98.contains(ext) ? ext : nil
    }
    func importImages(_ sources: [URL], platform: Int, title: String?, appendingTo gameID: String? = nil, folder: URL? = nil) throws -> Game {
        var game = Game(name: title?.trimmingCharacters(in: .whitespacesAndNewlines) ?? sources.first?.deletingPathExtension().lastPathComponent ?? "游戏", platform: platform)
        if let id = gameID { game = try find(id, platform: platform) }
        guard !game.name.isEmpty, game.name.count <= 80 else { throw NECError(message: "游戏名称需为 1–80 个字符") }
        let optical = try OpticalImport(platform == 98 ? sources : [], folder: folder)
        let firstDisc = game.discs.isEmpty && !optical.used.isEmpty
        let destination = directory(game); try fileManager.createDirectory(at: destination.appendingPathComponent("media"), withIntermediateDirectories: true)
        let previousNames = Set(game.media.map { $0.name.lowercased() })
        var added: [URL] = []
        var total: Int64 = 0
        do {
            try optical.install(destination, game: &game, added: &added, total: &total)
            for source in sources where !optical.used.contains(source) {
                let ext = source.pathExtension.lowercased()
                if platform == 98 && ext == "bin" && byteSize(source) > 16 << 20 {
                    if !optical.used.isEmpty { continue }
                    throw NECError(message: "发现较大的 BIN，请同时选择引导盘、CUE 和全部配套 BIN")
                }
                let diskType = try Self.diskExtension(source, platform: platform)
                if gameID != nil && (diskType == nil || previousNames.contains(source.lastPathComponent.lowercased())) { continue }
                let cover = ["png", "jpg", "jpeg", "webp"].contains(ext) && ["cover", "folder", "front", "title"].contains(source.deletingPathExtension().lastPathComponent.lowercased())
                let bitmap = platform == 98 && diskType == nil && Self.isBitmapFont(source)
                guard diskType != nil || ["rom", "fnt", "bmp", "wav", "bin"].contains(ext) || bitmap || cover else { continue }
                let size = diskType == nil ? byteSize(source) : try DiskStorage.size(source)
                total += size
                guard size > 0, size <= 4 * 1024 * 1024 * 1024, total <= 8 * 1024 * 1024 * 1024 else { throw NECError(message: "游戏文件为空或超过导入上限") }
                if let ext = diskType {
                    guard game.media.count < 512 else { throw NECError(message: "每款游戏最多支持 512 个磁盘文件") }
                    let name = UUID().uuidString.lowercased() + "." + ext, target = destination.appendingPathComponent("media/\(name)")
                    try DiskStorage.copy(source, to: target, level: DiskStorage.level, share: ext == "hdi")
                    added.append(target)
                    try fileManager.setAttributes([.posixPermissions: 0o600], ofItemAtPath: target.path)
                    let titles: [String]
                    do { titles = try Binary.titles(target, platform: platform) }
                    catch { throw NECError(message: source.lastPathComponent + "：" + error.localizedDescription) }
                    game.media.append(DiskImage(file: name, name: source.lastPathComponent, titles: titles))
                } else if bitmap || ["rom", "fnt", "bmp", "wav", "bin"].contains(ext) {
                    guard size <= 16 * 1024 * 1024 else { throw NECError(message: "单个固件、字库或 WAV 资源超过 16 MB") }
                    let name = source.lastPathComponent.lowercased() + (bitmap && ext != "bmp" ? ".bmp" : "")
                    guard !name.contains("\n"), name.utf8.count <= 96 else { throw NECError(message: "资源名称无效") }
                    let folder = destination.appendingPathComponent("firmware-sources/game"); try fileManager.createDirectory(at: folder, withIntermediateDirectories: true)
                    let target = folder.appendingPathComponent(name); guard !fileManager.fileExists(atPath: target.path) else { throw NECError(message: "游戏包有重名资源 \(name)") }
                    try fileManager.copyItem(at: source, to: target)
                } else if ["png", "jpg", "jpeg", "webp"].contains(ext), ["cover", "folder", "front", "title"].contains(source.deletingPathExtension().lastPathComponent.lowercased()) {
                    let image = try Data(contentsOf: source); if let decoded = UIImage(data: image), let png = decoded.pngData() { try png.write(to: destination.appendingPathComponent("cover.png"), options: .atomic) }
                }
            }
            if gameID != nil {
                guard !added.isEmpty else { throw NECError(message: "所选磁盘均已同名，未替换原盘。若是不同磁盘，请先改名。") }
                if platform == 98 {
                    let analysis = DiskInventory(game: game, files: self)
                    analysis.apply(to: &game)
                    if (game.startupReady == false || firstDisc) && game.played == nil && (game.startupPolicy ?? "auto") == "auto" {
                        do { try prepareBoot(&game, entry: "", source: "", inventory: analysis) }
                        catch { game.startupReady = false; game.startupHint = error.localizedDescription }
                    }
                }
                try save(game)
                return game
            }
            guard !game.media.isEmpty else { throw NECError(message: game.discs.isEmpty ? "没有找到当前平台支持的镜像" : "请把带 CD-ROM 驱动的引导软盘或硬盘一起导入") }
            game.media.sort { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
            let soft = game.media.filter { !$0.hard }
            game.hardDisk = game.media.first(where: \.hard).map { DiskRef(file: $0.file) }
            let boot = soft.first { $0.name.range(of: #"(?i)(?:^|[ ._-])(s|system|boot)\.[^.]+$"#, options: .regularExpression) != nil } ?? soft.first
            game.floppyA = boot.map { DiskRef(file: $0.file) }
            if let boot = boot, boot.titles.count > 1 { game.floppyB = DiskRef(file: boot.file, index: 1) }
            else { game.floppyB = soft.first { $0.file != boot?.file }.map { DiskRef(file: $0.file) } }
            game.bootDevice = game.hardDisk == nil ? "floppy" : "hdd"
            if platform == 98 {
                do { try prepareBoot(&game, entry: "", source: "") }
                catch { game.startupReady = false; game.startupHint = error.localizedDescription }
            }
            try save(game); return game
        } catch {
            if gameID == nil { try? fileManager.removeItem(at: destination) }
            else { for file in added { try? fileManager.removeItem(at: file) } }
            throw error
        }
    }
    func importContainer(_ source: URL, platform: Int, title:String?=nil) throws -> Game {
        let plan = try GameImportPlan(documents: SelectedDocuments([source], local: true), platform: platform, files: self)
        return try plan.commit(self, name: title ?? plan.title, disks: plan.disks, gameID: nil)
    }
    func fonts(_ game: Game) throws -> [FontChoice] {
        var result: [FontChoice] = []
        let base = directory(game).appendingPathComponent("firmware-sources")
        for (key, folder) in [("game", base.appendingPathComponent("game")), ("manual", base.appendingPathComponent("manual")),
                              ("legacy", base.appendingPathComponent("legacy")), ("global", platformRoot(98).appendingPathComponent("resources"))] {
            let files = (try? fileManager.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
            func priority(_ file: URL) -> Int {
                ["freecg98.bmp", "font.bmp", "font.rom"].firstIndex(of: file.lastPathComponent.lowercased()) ?? 3
            }
            for file in files.sorted(by: { (priority($0), $0.lastPathComponent) < (priority($1), $1.lastPathComponent) })
                where file.lastPathComponent.lowercased() == "font.rom" || (key == "manual" && file.pathExtension.lowercased() == "rom") || (file.pathExtension.lowercased() == "bmp" && Self.isBitmapFont(file)) {
                result.append(FontChoice(id: key + "/" + file.lastPathComponent, name: file.lastPathComponent + " · " + (key == "global" ? "全局" : "游戏"), source: file))
            }
        }
        return result
    }
    static func isBitmapFont(_ source: URL) -> Bool {
        guard let input = try? FileHandle(forReadingFrom: source) else { return false }
        defer { try? input.close() }
        guard let data = try? input.read(upToCount: 54), data.count == 54, data[0] == 66, data[1] == 77 else { return false }
        let dib = Int64(Binary.u32(data, 14)), pixels = Int64(Binary.u32(data, 10))
        return dib >= 40 && pixels >= 14 + dib + 8 && pixels + 2048 * 256 <= byteSize(source)
            && Binary.u32(data, 18) == 2048 && Int32(bitPattern: Binary.u32(data, 22)).magnitude == 2048
            && Binary.u16(data, 26) == 1 && Binary.u16(data, 28) == 1 && Binary.u32(data, 30) == 0
    }
    func validateFont(_ source: URL) throws {
        if source.pathExtension.lowercased() == "bmp" && !Self.isBitmapFont(source) {
            throw NECError(message: "需使用 2048×2048、1 位未压缩 BMP 字库")
        }
    }
    func prepare(_ game: Game, restoring: Bool = false) throws {
        try validate(game,restoring:restoring)
        let folder = directory(game), resources = game.platform == 98 ? folder.appendingPathComponent("np2kai") : folder
        try fileManager.createDirectory(at: resources, withIntermediateDirectories: true)
        var candidates: [String: URL] = [:]
        for location in [Self.assets.appendingPathComponent("firmware/pc\(game.platform)"), platformRoot(game.platform).appendingPathComponent("resources"), folder.appendingPathComponent("firmware-sources/game")] {
            var sources: [String: URL] = [:]
            for file in (try? fileManager.contentsOfDirectory(at: location, includingPropertiesForKeys: nil)) ?? [] { sources[file.lastPathComponent.lowercased()] = file }
            if sources["2608_rim.wav"] == nil, let alias = sources["2608_rym.wav"] { sources["2608_rim.wav"] = alias }
            candidates.merge(sources) { _, newer in newer }
        }
        for (name, source) in candidates where !(game.platform == 98 && (name == "font.rom" || name.hasSuffix(".bmp"))) {
            let target = resources.appendingPathComponent(name); if fileManager.fileExists(atPath: target.path) { try fileManager.removeItem(at: target) }; try fileManager.copyItem(at: source, to: target)
        }
        if game.platform == 98 {
            let choices = try fonts(game)
            let selected = choices.first { $0.id == game.font } ?? choices.first ?? FontChoice(id: "builtin", name: "内置字库", source: Self.assets.appendingPathComponent("firmware/pc98/font.rom"))
            try validateFont(selected.source)
            for name in ["font.bmp", "font.rom"] { try? fileManager.removeItem(at: resources.appendingPathComponent(name)) }
            try fileManager.copyItem(at: selected.source, to: resources.appendingPathComponent(selected.source.pathExtension.lowercased() == "bmp" ? "font.bmp" : "font.rom"))
        }
        var settings: [String: String] = [:]
        for option in schema.platforms[String(game.platform)] ?? [] { settings[option.key] = option.value(game) }
        settings["audio_rate"] = String(UserDefaults.standard.integer(forKey: "audioRate"))
        settings["audio_buffer_ms"] = String(UserDefaults.standard.object(forKey: "audioBuffer") as? Int ?? 40)
        settings["firmware_revision"] = game.firmwareRevision
        if game.platform == 98 {
            settings["startup_floppy_a"] = try path(game, game.floppyA); settings["startup_floppy_b"] = try path(game, game.floppyB)
            settings["startup_hard_disk"] = try path(game, game.hardDisk); settings["startup_boot_device"] = game.bootDevice; settings["startup_font"] = game.font
            settings["startup_cd_rom"] = game.optical?.path ?? ""
        }
        if settings["midi_enabled"] == "ON" {
            let custom = UserDefaults.standard.string(forKey: "soundfont").map { root.appendingPathComponent("midi/\($0)") }
            let backup = folder.appendingPathComponent("backup.sf2")
            if fileManager.fileExists(atPath: backup.path) {
                settings["midi_soundfont"] = backup.path
            } else if let custom = custom, fileManager.fileExists(atPath: custom.path) {
                settings["midi_soundfont"] = custom.path
            } else {
                settings["midi_soundfont"] = Self.assets.appendingPathComponent("midi/TimGM6mb.sf2").path
            }
        }
        let text = settings.keys.sorted().map { "\($0)=\(settings[$0]!)\n" }.joined()
        try Data(text.utf8).write(to: folder.appendingPathComponent("machine.cfg"), options: .atomic)
    }
    func restored(_ game: Game, slot: Int) throws -> Game {
        var result = game; let saved = try StateStore(directory(game)).info(slot); result.mode = saved.mode
        guard (saved.configuration["firmware_revision"] ?? "") == game.firmwareRevision else { throw NECError(message:"此档的固件版本与当前游戏不同") }
        for option in schema.platforms[String(game.platform)] ?? [] {
            let key=option.key
            if ["display_","audio_","startup_","np2kai_volume_"].contains(where:{key.hasPrefix($0)}) || ["host_speed","host_fullspeed","output_volume","midi_volume","midi_soundfont","np2kai_Seek_Vol","m88_fm","m88_ssg","m88_adpcm","m88_rhythm"].contains(key) { continue }
            result.options[key] = saved.configuration[key]
        }
        func ref(_ path: String, _ index: Int) throws -> DiskRef? {
            guard !path.isEmpty else { return nil }; let name = (path as NSString).lastPathComponent
            guard game.media.contains(where: { $0.file == name }) else { throw NECError(message: "即时档引用的磁盘已移除") }; return DiskRef(file: name, index: index)
        }
        result.floppyA = try ref(saved.first, saved.firstIndex); result.floppyB = try ref(saved.second, saved.secondIndex)
        result.hardDisk = try ref(saved.configuration["host_hard_disk"] ?? "", 0); result.bootDevice = saved.configuration["startup_boot_device"] ?? "auto"
        result.cd = try game.savedDisc(saved.configuration["startup_cd_rom"])
        try result.optical?.validate(in: directory(game))
        return result
    }
    func importResource(_ source: URL, platform: Int, game: Game? = nil) throws {
        let bitmap = platform == 98 && Self.isBitmapFont(source)
        let name = source.lastPathComponent.lowercased() + (bitmap && source.pathExtension.lowercased() != "bmp" ? ".bmp" : "")
        let ext = (name as NSString).pathExtension
        guard ["rom", "fnt", "bmp", "wav", "bin", "sys", "exe"].contains(ext), byteSize(source) > 0, byteSize(source) <= 16 * 1024 * 1024 else { throw NECError(message: "请选择有效的 ROM、字库、节奏 WAV 或 DOS 驱动资源，最大 16 MB") }
        if name.hasPrefix("sound") && ext == "rom" && byteSize(source) != 0x4000 { throw NECError(message: "声卡 BIOS ROM 需为 16 KB") }
        if platform == 98 && name.hasSuffix(".bmp") { try validateFont(source) }
        let folder = game.map { directory($0).appendingPathComponent("firmware-sources/game") } ?? platformRoot(platform).appendingPathComponent(["sys", "exe"].contains(ext) ? "drivers" : "resources")
        try fileManager.createDirectory(at: folder, withIntermediateDirectories: true)
        let target = folder.appendingPathComponent(name); let data = try Data(contentsOf: source); try data.write(to: target, options: .atomic)
        if let game = game { try update(game.id, platform: platform) { $0.firmwareRevision = UUID().uuidString } }
        else { for game in try list(platform) { try update(game.id, platform: platform) { $0.firmwareRevision = UUID().uuidString } } }
    }
    func addBlank(_ game: inout Game) throws -> DiskImage {
        let template = try asset("blank/fat12-1200-v2.fdi"), file = UUID().uuidString.lowercased() + ".fdi"
        let target = directory(game).appendingPathComponent("media/\(file)")
        try checked(NECBridge.prepareFloppy(template.path, target: target.path, files: [], autoexec: nil, config: nil, label: Data("NECSAVE".utf8)))
        do { try DiskStorage.convert(target, level: DiskStorage.level) }
        catch { try? fileManager.removeItem(at: target); throw error }
        let disk = DiskImage(file: file, name: "存档盘 \(game.media.filter { $0.role == "save" }.count + 1)", titles: [""], role: "save"); game.media.append(disk); try save(game); return disk
    }
    func addTools(_ game: inout Game) throws -> DiskImage {
        if let existing = game.media.first(where: { $0.role == "tools" }) { return existing }
        let template = try asset("tools/freedos-v2.fdi"), file = UUID().uuidString.lowercased() + ".fdi"
        try DiskStorage.copy(template, to: directory(game).appendingPathComponent("media/\(file)"), level: DiskStorage.level)
        let disk = DiskImage(file: file, name: "FreeDOS(98) 维护工具盘", titles: [""], role: "tools"); game.media.append(disk); try save(game); return disk
    }
}

final class LibraryStore: ObservableObject {
    let files: LibraryFiles
    let queue = DispatchQueue(label: "org.necmobile.files", qos: .userInitiated)
    @Published var games: [Game] = []
    @Published var platform: Int = UserDefaults.standard.object(forKey: "platform") as? Int ?? 98 { didSet { UserDefaults.standard.set(platform, forKey: "platform"); reload() } }
    @Published var busy = false; @Published var progress = ""; @Published var error: String?
    @Published var player: PlayerSession?
    init() {
        do { files = try LibraryFiles() } catch { fatalError("无法准备应用目录：\(error)") }
        reload()
    }
    func reload() {
        let platform = platform
        queue.async { do { let games = try self.files.list(platform).sorted { ($0.played ?? .distantPast) > ($1.played ?? .distantPast) }; DispatchQueue.main.async { if self.platform == platform { self.games = games } } }
            catch { DispatchQueue.main.async { self.error = error.localizedDescription } } }
    }
    func perform<T>(_ message: String, operation: @escaping () throws -> T, complete: @escaping (T) -> Void = { _ in }) {
        guard !busy else { return }; busy = true; progress = message
        queue.async { do { let result = try operation(); DispatchQueue.main.async { self.busy = false; self.progress = ""; self.reload(); complete(result) } }
            catch { DispatchQueue.main.async { self.busy = false; self.progress = ""; self.reload(); self.error = error.localizedDescription } } }
    }
    func save(_ game: Game, complete: @escaping (Game) -> Void = { _ in }) { perform("正在保存配置…", operation: { try self.files.saveEdits(game) }, complete: complete) }
    func start(_ game: Game, slot: Int? = nil) {
        guard player == nil else { return }
        let session = PlayerSession(store: self, game: game, restoreSlot: slot)
        player = session; session.begin()
    }
}
