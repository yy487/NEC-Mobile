import Foundation

// Same DOS INS layout as the Android importer (tokyo_twilight_busters_pc98/src/lib.rs).
// Archives are decoded into unrelated temporary filenames, never host paths from a disk.
struct TBSArchive {
    let stage: URL
    private var tree = [String:URL]()
    private var remaining = 28 << 20
    init(stage: URL) { self.stage = stage; tree["TBS"] = stage }
    private func require(_ ok: Bool, _ reason: String) throws {
        if !ok { throw NECError(message: "TBS 安装包无效 · " + reason) }
    }
    private func unpack(_ bytes: [UInt8], _ offset: Int, _ packed: Int, _ size: Int) throws -> Data {
        if packed == 0 { return Data(repeating: 255, count: size) }
        if packed == size { return Data(bytes[offset..<(offset + size)]) }
        var output = Data(capacity: size), window = [UInt8](repeating: 0, count: 4096)
        for i in 0..<256 {
            for j in 0..<13 { window[i * 13 + j] = UInt8(i) }
            window[0xd00 + i] = UInt8(i); window[0xe00 + i] = UInt8(255 - i)
        }
        for i in 0xf80..<0xfee { window[i] = 32 }
        var at = offset, cursor = 0xfee
        let end = offset + packed
        while output.count < size {
            try require(at < end, "LZSS 标志截断")
            let flags = bytes[at]; at += 1
            for bit in 0..<8 {
                if output.count == size { break }
                let literal = flags & (1 << bit) != 0
                try require(end - at >= (literal ? 1 : 2), "压缩数据截断")
                let low = Int(bytes[at]), high = literal ? 0 : Int(bytes[at + 1])
                at += literal ? 1 : 2
                let n = literal ? 1 : (high & 15) + 3, start = low | ((high & 240) << 4)
                try require(n <= size - output.count, "解压大小超限")
                for k in 0..<n {
                    let pos = (start + k) & 4095
                    try require(literal || pos < 0xfee + output.count, "字典引用超限")
                    let byte = literal ? UInt8(low) : window[pos]
                    output.append(byte); window[cursor] = byte; cursor = (cursor + 1) & 4095
                }
            }
        }
        try require(at == end, "压缩尾部无效")
        return output
    }
    private mutating func add(_ path: String, _ data: Data) throws {
        let file = stage.appendingPathComponent(UUID().uuidString)
        try data.write(to: file, options: .withoutOverwriting)
        tree[path] = file
    }
    private mutating func read(_ file: URL, files: LibraryFiles) throws {
        try require(byteSize(file) <= 2 << 20, "安装卷过大")
        let data = try Data(contentsOf: file), bytes = [UInt8](data)
        var directory = ["TBS"], members = Set<String>(), at = 0, rows = 0
        while at < bytes.count {
            rows += 1
            try require(rows <= 512 && bytes.count - at >= 25, "条目头不完整")
            let name = String(decoding: bytes[at..<(at + 12)].prefix { $0 != 0 }, as: UTF8.self)
            let attr = bytes[at + 12], size = Int(Binary.u32(data, at + 17)), packed = Int(Binary.u32(data, at + 21))
            at += 25
            try require(size <= remaining && packed <= bytes.count - at, "成员大小越界")
            if attr == 8 {
                try require(name == "************" && directory.count == 1 && packed == 0 && size == 0 && at == bytes.count && !members.isEmpty, "结束标记无效")
                return
            }
            if attr == 16 && name == ".." {
                try require(directory.count > 1 && packed == 0 && size == 0, "目录越界")
                directory.removeLast(); continue
            }
            try require(name.range(of: #"^[A-Z0-9_$-]{1,8}(\.[A-Z0-9_$-]{1,3})?$"#, options: .regularExpression) != nil, "短名无效")
            try files.dosComponent(name)
            let path = (directory + [name]).joined(separator: "/")
            if attr == 16 {
                try require(directory.count < 9 && size == 0 && packed == 0 && (tree[path] == nil || tree[path] == stage), "目录冲突")
                directory.append(name); tree[path] = stage
            } else {
                try require((attr == 0 || attr == 32) && members.insert(path).inserted && tree[path] != stage, "无效文件项")
                remaining -= size
                let payload = try unpack(bytes, at, packed, size)
                if path == "TBS/TBS.EXE" { try require(payload.count > 64 && payload.starts(with: [77,90]), "主程序无效") }
                try add(path, payload)
                at += packed
            }
        }
        throw NECError(message: "安装卷缺少结束标记")
    }
    mutating func expand(_ packages: [String:URL], files: LibraryFiles) throws -> [String:URL] {
        for i in 1...10 {
            let name = String(format: "TBS%02d.INS", i)
            guard let file = packages[name] else { throw NECError(message: "缺少安装盘 · " + name) }
            try read(file, files: files)
        }
        try require(tree["TBS/TBS.EXE"] != nil, "缺少主程序")
        try add("CONFIG.SYS", Data("BUFFERS=5\r\nFILES=10\r\nSHELL=A:\\TBSBOOT.COM\r\n".utf8))
        // Tiny real-mode shell from the shared installer saves conventional memory.
        var shell = Data(repeating: 0, count: 94)
        let program: [UInt8] = [0xbc,0,4,0xbb,64,0,0xb4,0x4a,0xcd,0x21,0xba,64,1,0xb4,0x3b,0xcd,0x21,
            0x8c,0xd8,0xa3,0x54,1,0xa3,0x58,1,0xa3,0x5c,1,0xbb,0x50,1,0xba,0x45,1,0xb8,0,0x4b,0xcd,0x21,0xb4,0,0xcd,0x18,0xeb,0xfa]
        shell.replaceSubrange(0..<program.count, with: program)
        let names = Data("\\TBS\0TBS.EXE\0".utf8)
        shell.replaceSubrange(64..<(64 + names.count), with: names)
        shell[82] = 0x80; shell[86] = 0x5c; shell[90] = 0x6c
        try add("TBSBOOT.COM", shell)
        return tree
    }
}
