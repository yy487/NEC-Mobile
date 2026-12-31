import Foundation

struct StorageEntry: Identifiable {
    let url: URL, category: String, owner: String, name: String, bytes: Int64
    var id: String { url.path }
    enum Target {
        case disk(Game, DiskImage), slot(Game, Int), garbage
    }
    var target: Target?
    var protection: String?
    var logical: Int64?
    var packed = false
}

extension LibraryFiles {
    func storageInventory() throws -> [StorageEntry] {
        var owners = [URL:String](), names = [URL:String](), snapshots = [URL:String]()
        var garbage = Set<URL>(), targets = [URL:StorageEntry.Target](), protected = [URL:String]()
        let fm = FileManager.default
        let expanded = root.appendingPathComponent("templates/boot/freedos-v2.hdi")
        if fm.fileExists(atPath: expanded.path), !DiskStorage.packed(expanded), byteSize(expanded) == 32_034_816 {
            garbage.insert(expanded.standardizedFileURL)
        }
        func children(_ url: URL) throws -> [URL] {
            guard fm.fileExists(atPath:url.path) else { return [] }
            return try fm.contentsOfDirectory(at:url,includingPropertiesForKeys:[.isDirectoryKey,.isSymbolicLinkKey,.fileSizeKey])
        }
        for platform in [88,98] {
            let base = platformRoot(platform)
            owners[base.standardizedFileURL] = "PC-\(platform) · 共享资源"
            let games = try list(platform)
            for game in games {
                let dir=directory(game); owners[dir.standardizedFileURL]="PC-\(platform) · \(game.name)"
                for disc in game.discs {
                    for file in disc.members {
                        let key = dir.appendingPathComponent("cd/" + file).standardizedFileURL
                        names[key] = disc.name + (file == disc.cue ? " · CUE" : " · BIN")
                        protected[key] = "只读光盘的一部分"
                    }
                }
                for disk in game.media {
                    let use = (game.floppyA?.file==disk.file ? " · 默认 A" : "") + (game.floppyB?.file==disk.file ? " · 默认 B" : "") + (game.hardDisk?.file==disk.file ? " · 默认硬盘" : "")
                    let key = mediaURL(game,disk).standardizedFileURL
                    names[key] = disk.name + use
                    targets[key] = .disk(game,disk)
                    if !use.isEmpty { protected[key] = "默认盘位" }
                }
                let slots=StateStore(dir); var referenced=Set<String>(); var healthy=true
                for slot in StateStore.allSlots {
                    do { if let ptr=try slots.record(slot) {
                        referenced.insert(ptr.folder)
                        let key = slots.root.appendingPathComponent(ptr.folder,isDirectory:true).standardizedFileURL
                        snapshots[key] = slots.label(slot)
                        targets[key] = .slot(game, slot)
                        if let saved=try? slots.info(slot) {
                            let paths=[saved.first,saved.second,saved.configuration["host_hard_disk"] ?? ""]
                            for name in Set(paths.filter{!$0.isEmpty}.map{($0 as NSString).lastPathComponent}) {
                                if let disk=game.media.first(where:{$0.file==name}) {
                                    let key=mediaURL(game,disk).standardizedFileURL
                                    names[key,default:disk.name]+=" · "+StateStore.title(slot)
                                    protected[key] = "存档正在使用"
                                }
                            }
                        } else { healthy = false }
                    } } catch { healthy=false }
                }
                if !healthy {
                    for disk in game.media { protected[mediaURL(game,disk).standardizedFileURL] = "有存档无法读取" }
                }
                for item in try children(slots.root) {
                    let name=item.lastPathComponent
                    if (healthy && UUID(uuidString:name) != nil && !referenced.contains(name)) || (name.hasPrefix("load-") && UUID(uuidString:String(name.dropFirst(5))) != nil) { garbage.insert(item.standardizedFileURL) }
                }
                for item in try children(dir.appendingPathComponent("media")) where (item.pathExtension == "pending" || item.lastPathComponent.hasSuffix(".pending.hdi")) && UUID(uuidString: String(item.lastPathComponent.prefix(36))) != nil {
                    garbage.insert(item.standardizedFileURL)
                }
            }
        }
        for item in try children(root) {
            for prefix in ["import-","resource-import-","dos-import-"] where item.lastPathComponent.hasPrefix(prefix) && UUID(uuidString:String(item.lastPathComponent.dropFirst(prefix.count))) != nil { garbage.insert(item.standardizedFileURL) }
        }
        var rows=[StorageEntry]()
        func visit(_ url: URL, _ inherited: String) throws {
            let key=url.standardizedFileURL, path=url.path, owner=owners[key] ?? inherited
            let meta=try url.resourceValues(forKeys:[.isDirectoryKey,.isSymbolicLinkKey,.fileSizeKey])
            guard meta.isSymbolicLink != true else { return }
            let category:String, label:String, count:Int64
            if garbage.contains(key) { category="可清理残留"; label=url.lastPathComponent; count=byteSize(url) }
            else if let slot=snapshots[key] { category="即时存档"; label=slot; count=byteSize(url) }
            else if meta.isDirectory==true { for child in try children(url) {try visit(child,owner)}; return }
            else {
                count=Int64(meta.fileSize ?? 0)
                if path.contains("/media/") { category="游戏磁盘"; label=names[key] ?? (url.lastPathComponent+" · 未登记") }
                else if path.contains("/cd/") { category="CD-ROM"; label=names[key] ?? url.lastPathComponent }
                else if path.contains("/states/") { category="即时存档"; label=url.lastPathComponent }
                else if ["resources","firmware-sources","np2kai","templates","midi","drivers","dos-templates"].contains(where:{path.contains("/"+$0+"/")}) || ["rom","fnt","bmp","wav","hdi","sf2","fdi"].contains(url.pathExtension.lowercased()) {
                    category="字库、音源与系统模板"
                    label=url.pathExtension=="sf2" ? ((try? String(contentsOf:url.appendingPathExtension("name"),encoding:.utf8)) ?? url.lastPathComponent) : url.deletingLastPathComponent().lastPathComponent+"/"+url.lastPathComponent
                } else { category="其他数据"; label=url.lastPathComponent }
            }
            if count>0 {
                let disk = category == "游戏磁盘"
                var row = StorageEntry(url: url, category: category, owner: owner, name: label, bytes: disk ? DiskStorage.allocated(url) : count)
                row.target = garbage.contains(key) ? .garbage : targets[key]
                row.protection = protected[key]
                if disk { row.logical = try? DiskStorage.size(url); row.packed = DiskStorage.packed(url) }
                rows.append(row)
            }
        }
        try visit(root,"应用共用")
        return rows.sorted{$0.bytes>$1.bytes}
    }
}
