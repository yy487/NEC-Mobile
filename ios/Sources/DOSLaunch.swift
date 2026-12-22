import Foundation

struct DOSLaunch {
    let disk: DiskFacts
    let entry: String
    var root: String?
    var needsB = false
    var crossDisk = false

    private static func parent(_ path: String) -> String {
        guard let slash = path.lastIndex(of: "/") else { return "" }
        return String(path[...slash])
    }
    static func select(from disks: [DiskFacts], source: String, entry: String) throws -> DOSLaunch {
        let desired = entry.replacingOccurrences(of: "\\", with: "/").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let selected = disks.filter { source.isEmpty || $0.disk.file == source }
        guard !selected.isEmpty else { throw NECError(message: "请选择游戏数据盘，用户盘和生成的系统盘不参与安装") }
        if let unknown = selected.first(where: { !$0.supported || $0.inferred }) {
            throw NECError(message: "\(unknown.disk.name) · \(unknown.diagnostic)。请使用现有盘位。")
        }
        if let disk = disks.first, disks.count == 1 && disk.disk.hard && disk.boot == "missing-dos" {
            guard disk.partitions == 1 else { throw NECError(message: "多分区来源需要手动选择启动盘") }
            if let shell = try shellLaunch(disk), desired.isEmpty || desired == shell.entry.uppercased() { return shell }
        }
        let programs = Set(disks.flatMap(\.programs).map { $0.uppercased() })
        let paths = Set(disks.flatMap(\.paths))
        var scripts = [String:String](), markers = Set<String>()
        for item in disks.flatMap(\.batches) {
            guard let path = item["path"]?.uppercased(), let text = item["text"] else { continue }
            if let other = scripts[path], other != text { throw NECError(message: "同名脚本内容不同 · " + path) }
            scripts[path] = text
            for line in lines(text) {
                let words = line.split(whereSeparator: { $0.isWhitespace })
                if words.count >= 5 && words[0] == "IF" && words[1] == "NOT" && words[2] == "EXIST" && words[4] == "GOTO",
                   String(words[3]).range(of: #"^[A-Z0-9_~-]{1,8}\.[0-9]{1,3}$"#, options: .regularExpression) != nil {
                    markers.insert(String(words[3]))
                }
            }
        }
        let missing = markers.subtracting(paths)
        var absent = Set<String>(), called = Set<String>(), candidates = [String:DOSLaunch]()
        let folders = Set(paths.map(parent))
        for (path, text) in scripts {
            guard let deps = dependencies(path, text, scripts, programs, folders, [], &absent),
                  deps.contains(where: { !$0.hasSuffix(".BAT") }), !deps.contains(where: DiskFacts.installer) else { continue }
            called.formUnion(deps.filter { $0.hasSuffix(".BAT") })
            if let item = selected.first(where: { $0.paths.contains(path) }) {
                let cross = !deps.isSubset(of: Set(item.paths)) || (!markers.isEmpty && disks.count > 1)
                candidates[path] = DOSLaunch(disk: item, entry: path, crossDisk: cross)
            }
        }
        if !missing.isEmpty {
            let files = absent.isEmpty ? "" : "，启动依赖缺失 · " + absent.sorted().joined(separator: "、")
            throw NECError(message: "缺少安装盘或数据文件 · " + missing.sorted().joined(separator: "、") + files)
        }
        if !desired.isEmpty {
            guard !DiskFacts.installer(desired) else { throw NECError(message: "请选择“手动安装到新硬盘”运行安装器") }
            if let plan = candidates[desired] { return plan }
            let matches = selected.filter { $0.programs.map { $0.uppercased() }.contains(desired) }
            guard markers.isEmpty && matches.count == 1 else { throw NECError(message: "找不到唯一且完整的指定入口 · " + desired) }
            return DOSLaunch(disk: matches[0], entry: desired)
        }
        if let auto = candidates["AUTOEXEC.BAT"] { return auto }
        for item in called { candidates[item] = nil }
        if candidates.count == 1, absent.isEmpty, let plan = candidates.values.first { return plan }
        if !absent.isEmpty { throw NECError(message: "请补齐数据盘或指定入口，缺少程序 · " + absent.sorted().joined(separator: "、")) }
        if !selected.flatMap(\.installers).isEmpty { throw NECError(message: "检测到安装盘，请选择“手动安装到新硬盘”") }
        let entries = selected.flatMap(\.programs)
        if selected.count == 1 && entries.count == 1, let name = entries.first,
           name.uppercased().range(of: #"(^|/)(SYS|FORMAT|COMMAND|UNINST|MOUSE|MSCDEX|SMARTDRV)\.(COM|EXE)$"#, options: .regularExpression) == nil,
           !name.uppercased().hasSuffix(".BAT") { return DOSLaunch(disk: selected[0], entry: name) }
        throw NECError(message: "无法确定唯一的启动文件，请手选入口或使用现有盘位")
    }
    private static func lines(_ text: String) -> [String] {
        String(text.prefix { $0 != "\u{1a}" }).uppercased().replacingOccurrences(of: "\\", with: "/")
            .components(separatedBy: .newlines).map { $0.trimmingCharacters(in: CharacterSet.whitespaces.union(CharacterSet(charactersIn: "@"))) }
            .filter { !$0.isEmpty }
    }
    private static func shellLaunch(_ item: DiskFacts) throws -> DOSLaunch? {
        var result: DOSLaunch?
        for config in item.configs {
            guard let path = config["path"]?.uppercased(), let text = config["text"] else { continue }
            let directory = parent(path)
            var shell: String?, required = [String]()
            for line in lines(text) {
                let pair = line.split(separator: "=", maxSplits: 1)
                guard pair.count == 2 else { continue }
                let key = String(pair[0]).trimmingCharacters(in: .whitespaces)
                guard ["SHELL","DEVICE","DEVICEHIGH"].contains(key), let file = pair[1].split(whereSeparator: { $0.isWhitespace }).first else { continue }
                let value = directory + String(file).replacingOccurrences(of: "\"", with: "")
                if key == "SHELL" {
                    guard shell == nil else { throw NECError(message: "CONFIG.SYS 启动外壳不唯一") }
                    shell = value
                }
                required.append(value)
            }
            guard let command = shell, command != directory + "COMMAND.COM" else { continue }
            guard result == nil, !command.hasSuffix(".BAT"), item.programs.map({ $0.uppercased() }).contains(command) else {
                throw NECError(message: "启动外壳缺失或有多个候选 · " + command)
            }
            for file in required where !item.files.contains(file) { throw NECError(message: "CONFIG.SYS 依赖缺失 · " + file) }
            guard directory.isEmpty || (directory.filter { $0 == "/" }.count == 1 && (item.info["entries"] as? [Any])?.count == 1) else {
                throw NECError(message: "存在其他目录，无法安全提升到根目录")
            }
            let probes = (item.info["driveBProbes"] as? [String] ?? []).filter { parent($0.uppercased()) == directory }
            result = DOSLaunch(disk: item, entry: command, root: directory, needsB: probes.count >= 2)
        }
        return result
    }
    // Interpret only simple local commands. No batch command is executed on iOS.
    private static func dependencies(_ path: String, _ text: String, _ scripts: [String:String], _ programs: Set<String>,
                                     _ folders: Set<String>, _ parents: Set<String>, _ missing: inout Set<String>) -> Set<String>? {
        guard parents.count < 12, !parents.contains(path) else { return nil }
        var directory = parent(path), search = [String](), result = Set<String>()
        var labels = Set<String>(), targets = Set<String>()
        for line in lines(text) {
            var words = line.split(whereSeparator: { $0.isWhitespace }).map(String.init)
            guard let first = words.first else { continue }
            if first.hasPrefix(":") { labels.insert(String(first.dropFirst())); continue }
            if ["REM","ECHO","ECHO.","CLS","PAUSE"].contains(first) { continue }
            if line.hasPrefix("PATH ") || line.hasPrefix("PATH=") || line.hasPrefix("SET PATH=") {
                var paths = [String]()
                for part in line.dropFirst(first == "SET" ? 9 : 5).split(separator: ";") {
                    if part == "%PATH%" { paths += search; continue }
                    let dir = part == "." ? directory : directory + String(part).trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/"
                    guard folders.contains(dir), paths.count < 32 else { return nil }
                    paths.append(dir)
                }
                guard paths.count <= 32 else { return nil }
                search = paths; continue
            }
            if first == "SET" && line.range(of: #"^SET [A-Z0-9_]+=[A-Z0-9_. -]*$"#, options: .regularExpression) != nil { continue }
            if first == "GOTO" || (first == "IF" && words.contains("ERRORLEVEL") && words.contains("GOTO")) {
                if let label = words.last { targets.insert(label.replacingOccurrences(of: ":", with: "")) }; continue
            }
            if first == "CD" || first == "CHDIR" {
                guard words.count == 2, folders.contains(directory + words[1] + "/") else { return nil }
                directory += words[1] + "/"; continue
            }
            if first == "CALL" { words.removeFirst() }
            guard let token = words.first, !["COPY","XCOPY","MD","MKDIR","DEL","ERASE","REN","FORMAT","SYS","INSTALL","SETUP","INS","INST","IF","FOR","SET","PATH","EXIT"].contains(token),
                  line.rangeOfCharacter(from: CharacterSet(charactersIn: "<>|&")) == nil, !token.contains("..") else { return nil }
            let name = token.replacingOccurrences(of: "\"", with: "")
            let locations = [directory] + (name.contains("/") ? [] : search)
            let names = locations.flatMap { dir in ["",".COM",".EXE",".BAT"].map { dir + name + $0 } }
            guard let resolved = names.first(where: programs.contains) else { missing.insert(name); return nil }
            if result.insert(resolved).inserted, let batch = scripts[resolved] {
                guard let more = dependencies(resolved, batch, scripts, programs, folders, parents.union([path]), &missing) else { return nil }
                result.formUnion(more)
            }
        }
        return targets.isSubset(of: labels) ? result : nil
    }
}
