import SwiftUI

extension LibraryFiles {
    func savePicture(_ data: Data, game: Game, cover: Bool) throws {
        let base = directory(game)
        if cover { try data.write(to: base.appendingPathComponent("cover.png"), options: .atomic); return }
        let folder = base.appendingPathComponent("screenshots", isDirectory: true)
        try fileManager.createDirectory(at: folder, withIntermediateDirectories: true)
        let name = "\(Int64(Date().timeIntervalSince1970 * 1000))-\(UUID().uuidString).png"
        try data.write(to: folder.appendingPathComponent(name), options: .atomic)
    }

    func pictures(_ game: Game) throws -> [URL] {
        let folder = directory(game).appendingPathComponent("screenshots", isDirectory: true)
        guard fileManager.fileExists(atPath: folder.path) else { return [] }
        return try fileManager.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil, options: .skipsHiddenFiles)
            .filter { $0.pathExtension.lowercased() == "png" }.sorted { $0.lastPathComponent > $1.lastPathComponent }
    }
}

struct GameAlbum: View {
    @ObservedObject var store: LibraryStore
    let game: Game
    let present: (LibrarySheet) -> Void
    @State private var pictures: [URL] = []
    var body: some View {
        List {
            if pictures.isEmpty { Text("在游戏菜单选择“保存游戏截图”，即可在这里查看。").foregroundColor(.secondary) }
            ForEach(pictures, id: \.self) { url in
                VStack {
                    if let image = UIImage(contentsOfFile: url.path) {
                        Image(uiImage: image).resizable().scaledToFit()
                    }
                    HStack {
                        Button("设为封面") {
                            store.perform("正在保存封面…", operation: {
                                try store.files.savePicture(Data(contentsOf: url), game: game, cover: true)
                            })
                        }
                        Spacer()
                        Button("分享截图") { present(.share(url)) }
                    }.buttonStyle(.borderless)
                }
            }
        }.navigationTitle("截图相册").onAppear {
            store.perform("正在加载截图…", operation: { try store.files.pictures(game) }) { pictures = $0 }
        }
    }
}
