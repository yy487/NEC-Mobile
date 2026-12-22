import Foundation
import SwiftUI

// Hold the grant (or the picker-owned copy) through preview and commit.
final class SelectedDocuments {
    let urls: [URL]
    let copied: Bool
    private let local: Bool
    private let scoped: [URL]
    private var owner: SelectedDocuments?

    convenience init(subset: [URL], owner: SelectedDocuments) {
        self.init(subset, local: true)
        self.owner = owner
    }

    init(_ urls: [URL], copied: Bool = false, local: Bool = false) {
        self.urls = urls
        self.copied = copied
        self.local = local || copied
        scoped = local || copied ? [] : urls.filter { $0.startAccessingSecurityScopedResource() }
    }

    deinit {
        scoped.forEach { $0.stopAccessingSecurityScopedResource() }
        // Never delete an original, even if a provider returned a non-temporary URL.
        if copied && owner == nil {
            let temporary = fileManager.temporaryDirectory.resolvingSymlinksInPath().path + "/"
            for file in urls where file.resolvingSymlinksInPath().path.hasPrefix(temporary) && !file.hasDirectoryPath {
                try? fileManager.removeItem(at: file)
            }
        }
    }

    func read<T>(_ operation: ([URL]) throws -> T) throws -> T {
        defer { withExtendedLifetime(self) {} }
        guard !urls.isEmpty, urls.count <= 512 else { throw NECError(message: "请选择 1–512 个文件") }
        if local { return try operation(urls) }
        guard urls.count == 1 else { throw NECError(message: "请单独选择一个目录或压缩包") }
        var failure: NSError?, result: Result<T, Error>?
        NSFileCoordinator().coordinate(readingItemAt: urls[0], options: .withoutChanges, error: &failure) { url in
            result = Result { try operation([url]) }
        }
        if let failure = failure { throw failure }
        guard let result = result else { throw NECError(message: "无法读取所选文件，请检查文件是否已下载") }
        return try result.get()
    }
}

// A folder or ZIP can contain both a disk set and a DOS installation tree.
// Extract only once and keep the source alive until the chosen importer finishes.
final class GameImportPlan: Identifiable {
    let id = UUID()
    let platform: Int
    let documents: SelectedDocuments
    private var unpacked: URL?
    private var folder: URL?
    private var resources: [URL] = []
    private(set) var disks: [URL] = []
    private(set) var hasDOS = false
    private(set) var title = ""

    init(documents: SelectedDocuments, platform: Int, files: LibraryFiles) throws {
        self.documents = documents
        self.platform = platform
        try documents.read { sources in
            let first = sources[0]
            let isFolder = try first.resourceValues(forKeys: [.isDirectoryKey]).isDirectory == true
            let archives = sources.filter { $0.pathExtension.lowercased() == "zip" }
            var candidates = sources
            var name = first.deletingPathExtension().lastPathComponent
            if isFolder {
                folder = first
                name = first.lastPathComponent
            } else if !archives.isEmpty {
                guard sources.count == 1 else { throw NECError(message: "请单独选择一款游戏的 ZIP，勿与其他镜像混选") }
                let temporary = files.root.appendingPathComponent("import-" + UUID().uuidString, isDirectory: true)
                unpacked = temporary
                try checked(NECBridge.extractZip(first.path, target: temporary.path))
                folder = temporary
            } else if sources.count > 1 {
                let parent = first.deletingLastPathComponent()
                if !documents.copied && !parent.path.contains("/tmp/") && sources.allSatisfy({ $0.deletingLastPathComponent() == parent }) {
                    name = parent.lastPathComponent
                } else {
                    let stem = name.replacingOccurrences(of: #"(?i)[ _.-]*(?:disk|disc|vol)?[ _.-]*[0-9]+$"#, with: "", options: .regularExpression)
                    if !stem.isEmpty && sources.allSatisfy({ $0.lastPathComponent.hasPrefix(stem) }) { name = stem }
                }
            }
            title = String((name.isEmpty ? "游戏" : name).prefix(80))
            if let folder = folder { candidates = try files.files(folder) }
            for file in candidates {
                let ext = file.pathExtension.lowercased()
                if try LibraryFiles.diskExtension(file, platform: platform) != nil {
                    disks.append(file)
                } else if folder == nil {
                    throw NECError(message: "PC-\(platform) 不支持所选文件 \(file.lastPathComponent)，请选择磁盘镜像、文件夹或 ZIP")
                } else {
                    if platform == 98 && ["bat", "exe", "com"].contains(ext) { hasDOS = true }
                    if ["rom", "fnt", "bmp", "wav", "bin", "png", "jpg", "jpeg", "webp"].contains(ext)
                        || (platform == 98 && LibraryFiles.isBitmapFont(file)) { resources.append(file) }
                }
            }
            guard !disks.isEmpty || hasDOS else { throw NECError(message: "没有找到 PC-\(platform) 支持的磁盘镜像或启动文件") }
            disks.sort { $0.lastPathComponent.localizedStandardCompare($1.lastPathComponent) == .orderedAscending }
        }
    }

    deinit {
        if let temporary = unpacked {
            DispatchQueue.global(qos: .utility).async { try? fileManager.removeItem(at: temporary) }
        }
    }

    func label(_ file: URL) -> String {
        guard let folder = folder, file.path.hasPrefix(folder.path + "/") else { return file.lastPathComponent }
        return String(file.path.dropFirst(folder.path.count + 1))
    }

    func stageDOS(_ files: LibraryFiles) throws -> DosDraft {
        if let unpacked = unpacked { return try files.stageDOS(unpacked, unpackedTitle: title) }
        return try documents.read { try files.stageDOS($0[0]) }
    }

    func commit(_ files: LibraryFiles, name: String, disks selected: [URL], gameID: String?) throws -> Game {
        let sources = selected + (gameID == nil ? resources : [])
        if unpacked != nil {
            return try files.importImages(sources, platform: platform, title: name, appendingTo: gameID)
        }
        return try documents.read { resolved in
            var inputs = sources
            if folder != nil {
                // A provider may remap a folder between preview and the coordinated read.
                let wanted = Set(sources.map(label))
                let base = resolved[0]
                inputs = try files.files(base).filter { wanted.contains(String($0.path.dropFirst(base.path.count + 1))) }
                guard inputs.count == sources.count else { throw NECError(message: "目录内容已变化，请重新选择") }
            }
            return try files.importImages(inputs, platform: platform, title: name, appendingTo: gameID)
        }
    }
}

// The shared Documents directory is visible over USB and in the Files app.
// This route does not instantiate a document picker or request provider grants.
struct LocalGameFiles: View {
    @ObservedObject var store: LibraryStore
    let select: (URL) -> Void
    let cancel: () -> Void
    @State private var entries: [URL] = []
    private var inbox: URL { store.files.inbox }
    var body: some View {
        NavigationView {
            List {
                Section {
                    Text("在“文件”中把一款游戏的文件夹、ZIP 或多张磁盘复制到“我的 iPad / NEC Mobile / 导入”。iPhone 上请使用“我的 iPhone”。复制后点刷新。")
                    Button("刷新", action: refresh)
                    Button("从整个导入目录选盘") { select(inbox) }.disabled(entries.isEmpty)
                }
                Section("游戏文件夹与 ZIP") {
                    ForEach(entries.filter { $0.hasDirectoryPath || $0.pathExtension.lowercased() == "zip" }, id: \.self) { file in
                        Button(file.lastPathComponent) { select(file) }
                    }
                }
            }.navigationTitle("从本机目录导入").toolbar { Button("取消", action: cancel) }
        }.navigationViewStyle(.stack).onAppear(perform: refresh)
    }
    private func refresh() {
        let folder = inbox
        store.perform("正在读取本机目录…", operation: {
            try fileManager.createDirectory(at: folder, withIntermediateDirectories: true)
            guard try folder.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink != true else { throw NECError(message: "导入目录不能是符号链接") }
            return try fileManager.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.isDirectoryKey, .isSymbolicLinkKey], options: .skipsHiddenFiles)
                .filter { try $0.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink != true }
                .sorted { $0.lastPathComponent.localizedStandardCompare($1.lastPathComponent) == .orderedAscending }
        }) { entries = $0 }
    }
}
