import Foundation

// The normalized filenames and CUE syntax match the shared CdImage reader.
struct OpticalDisc: Codable, Identifiable {
    let cue: String
    let name: String
    let parts: Int
    let tracks: Int
    let bytes: Int64
    var id: String { cue }
    var label: String { "\(name) · \(tracks) 轨" }
    var path: String { "cd/" + cue }
    var valid: Bool {
        cue.utf8.count == 18 && cue.range(of: #"^cd[0-9a-f]{12}\.cue$"#, options: .regularExpression) != nil &&
            (1...99).contains(parts) && (1...99).contains(tracks) && bytes > 0 && bytes <= 8 << 30
    }
    var members: [String] {
        guard valid else { return [] }
        return [cue] + (1...parts).map { String(cue.prefix(14)) + "-\($0).bin" }
    }
    static func inspect(_ url: URL) throws -> Int {
        let result = NECBridge.cdTracks(url.path)
        switch result {
        case 1...99: return result
        case -1: throw NECError(message: "缺少光盘数据，请选齐 CUE 引用的所有 BIN")
        case -2: throw NECError(message: "仅支持 BINARY 的 MODE1/2048、MODE1/2352、MODE2/2352 或 AUDIO 轨道")
        default: throw NECError(message: "首轨需为数据轨，请检查 CUE 中的 INDEX、PREGAP 和 BIN 长度")
        }
    }
    func validate(in root: URL) throws {
        guard valid else { throw NECError(message: "光盘记录无效") }
        let dir = root.appendingPathComponent("cd")
        guard try dir.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink != true else {
            throw NECError(message: "光盘目录不能为符号链接")
        }
        var size: Int64 = 0
        for member in members {
            let url = dir.appendingPathComponent(member)
            let info = try url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
            let length = Int64(info.fileSize ?? 0)
            guard info.isRegularFile == true, info.isSymbolicLink != true, length > 0,
                  length <= (member == cue ? 65536 : 1 << 30) else {
                throw NECError(message: "光盘文件无效，请重新导入 \(name) 和配套 BIN")
            }
            if member != cue { size += length }
        }
        guard size == bytes, try Self.inspect(dir.appendingPathComponent(cue)) == tracks else {
            throw NECError(message: "光盘轨道或长度与记录不符")
        }
    }
}

extension Game {
    func checkDiscIndex() throws {
        guard discs.count <= 32, platform == 98 || discs.isEmpty, discs.allSatisfy(\.valid),
              Set(discs.map(\.cue)).count == discs.count, cd == nil || optical != nil else {
            throw NECError(message: "光盘列表或默认光盘无效")
        }
    }
    func savedDisc(_ path: String?) throws -> String? {
        guard let path = path, !path.isEmpty else { return nil }
        guard let disc = discs.first(where: { $0.path == path }) else {
            throw NECError(message: "存档引用的 CD-ROM 已移除或路径无效")
        }
        return disc.cue
    }
}

struct OpticalImport {
    private struct Sheet {
        let name: String
        let id = "cd" + String(UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: "").prefix(12))
        var text = ""
        var bins = [URL]()
        var cue: String { String(id) + ".cue" }
        func part(_ index: Int) -> String { String(id) + "-\(index).bin" }
    }
    private var sheets = [Sheet]()
    private(set) var used = Set<URL>()

    // Resolve references against the selected URLs. Never follow paths from
    // a user's CUE directly, even while holding a security-scoped grant.
    init(_ sources: [URL], folder: URL?) throws {
        let cues = sources.filter { $0.pathExtension.lowercased() == "cue" }
        guard cues.count <= 32 else { throw NECError(message: "每款游戏最多支持 32 张光盘") }
        if cues.isEmpty { return }
        let bins = sources.filter { $0.pathExtension.lowercased() == "bin" }
        func key(_ value: String) -> String { value.precomposedStringWithCanonicalMapping.lowercased() }
        func relative(_ url: URL) -> String {
            guard let root = folder, url.path.hasPrefix(root.path + "/") else { return url.lastPathComponent }
            return String(url.path.dropFirst(root.path.count + 1))
        }
        let indexed = Dictionary(grouping: bins, by: { key(relative($0)) })
        let pattern = try NSRegularExpression(pattern: #"(?i)^FILE\s+(?:"([^"]+)"|([^"]+?))\s+BINARY$"#)
        for cue in cues.sorted(by: { relative($0).localizedStandardCompare(relative($1)) == .orderedAscending }) {
            let meta = try cue.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
            guard meta.isRegularFile == true, meta.isSymbolicLink != true, (1...65536).contains(meta.fileSize ?? 0) else {
                throw NECError(message: "CUE 需为不超过 64 KiB 的普通文件")
            }
            let data = try Data(contentsOf: cue)
            guard let decoded = String(data: data, encoding: .utf8) ?? String(data: data, encoding: oemJapanese) else {
                throw NECError(message: "无法读取 CUE 编码，请保存为 UTF-8 或日文 CP932")
            }
            var sheet = Sheet(name: cue.lastPathComponent)
            let parent = (relative(cue) as NSString).deletingLastPathComponent
            for raw in decoded.drop(while: { $0 == "\u{FEFF}" }).split(whereSeparator: { $0.isNewline }) {
                let line = String(raw).trimmingCharacters(in: .whitespaces)
                guard let word = line.split(whereSeparator: { $0.isWhitespace }).first else { continue }
                switch word.uppercased() {
                case "TITLE","PERFORMER","CATALOG","ISRC","REM","FLAGS","SONGWRITER","CDTEXTFILE": continue
                case "TRACK","INDEX","PREGAP": sheet.text += line.uppercased() + "\n"
                case "FILE":
                    let row = line as NSString
                    guard let match = pattern.firstMatch(in: line, range: NSRange(location: 0, length: row.length)),
                          sheet.bins.count < 99 else { throw NECError(message: "CUE 仅支持 BINARY 格式，最多 99 个 BIN") }
                    let group = match.range(at: 1).location == NSNotFound ? 2 : 1
                    var ref = row.substring(with: match.range(at: group)).replacingOccurrences(of: "\\", with: "/")
                    while ref.hasPrefix("./") { ref.removeFirst(2) }
                    guard ref.lowercased().hasSuffix(".bin"), !ref.contains(":"),
                          ref.rangeOfCharacter(from: .controlCharacters) == nil,
                          !ref.components(separatedBy: "/").contains(where: { $0.isEmpty || $0 == "." || $0 == ".." }) else {
                        throw NECError(message: "CUE 的 FILE 必须是同目录或子目录中的 BIN 相对路径")
                    }
                    let path = folder == nil ? (ref as NSString).lastPathComponent : (parent.isEmpty ? ref : parent + "/" + ref)
                    guard let matches = indexed[key(path)], matches.count == 1, let bin = matches.first else {
                        throw NECError(message: "请补齐 CUE 引用的 BIN 并排除重名文件 · " + ref)
                    }
                    guard used.insert(bin).inserted else { throw NECError(message: "CUE 重复引用同一 BIN · " + ref) }
                    sheet.bins.append(bin)
                    sheet.text += "FILE \"\(sheet.part(sheet.bins.count))\" BINARY\n"
                default: throw NECError(message: "不支持的 CUE 指令 · " + String(word.prefix(40)))
                }
            }
            guard !sheet.bins.isEmpty else { throw NECError(message: "CUE 缺少 FILE 引用") }
            sheets.append(sheet)
            used.insert(cue)
        }
    }

    func install(_ root: URL, game: inout Game, added: inout [URL], total: inout Int64) throws {
        guard !sheets.isEmpty else { return }
        guard game.discs.count + sheets.count <= 32 else { throw NECError(message: "每款游戏最多支持 32 张光盘") }
        let stage = root.appendingPathComponent(".cd-" + UUID().uuidString, isDirectory: true)
        try fileManager.createDirectory(at: stage, withIntermediateDirectories: false)
        defer { try? fileManager.removeItem(at: stage) }
        let dir = root.appendingPathComponent("cd", isDirectory: true)
        try fileManager.createDirectory(at: dir, withIntermediateDirectories: true)
        guard try dir.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink != true else {
            throw NECError(message: "光盘目录不能为符号链接")
        }
        var imported = [OpticalDisc]()
        for sheet in sheets {
            var size: Int64 = 0
            for (i, source) in sheet.bins.enumerated() {
                let meta = try source.resourceValues(forKeys: [.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey])
                let length = Int64(meta.fileSize ?? 0)
                guard meta.isRegularFile == true, meta.isSymbolicLink != true, length > 0,
                      length <= 1 << 30, total + length <= 8 << 30 else {
                    throw NECError(message: "BIN 需为不超过 1 GiB 的普通文件，单次导入上限为 8 GiB")
                }
                total += length
                size += length
                let target = stage.appendingPathComponent(sheet.part(i + 1))
                try fileManager.copyItem(at: source, to: target)
                guard byteSize(target) == length else { throw NECError(message: "光盘复制不完整") }
            }
            let cue = stage.appendingPathComponent(sheet.cue)
            try Data(sheet.text.utf8).write(to: cue, options: .withoutOverwriting)
            let tracks = try OpticalDisc.inspect(cue)
            imported.append(OpticalDisc(cue: sheet.cue, name: sheet.name, parts: sheet.bins.count, tracks: tracks, bytes: size))
        }
        for disc in imported {
            for member in disc.members {
                let target = dir.appendingPathComponent(member)
                try fileManager.moveItem(at: stage.appendingPathComponent(member), to: target)
                added.append(target)
            }
        }
        if game.discs.isEmpty { game.cd = imported.first?.cue }
        game.cds = game.discs + imported
    }
}
