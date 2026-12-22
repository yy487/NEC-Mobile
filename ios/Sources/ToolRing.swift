import SwiftUI

enum ToolRing {
    static let defaults = ["k13","k27","k32","save","load","keyboard","input","menu"]
    static let positions = ["上","右上","右","右下","下","左下","左","左上"]
    static let grid = [[7,0,1],[6,-1,2],[5,4,3]]
    static let actions: [(String,String)] = [
        ("save","快存"),("load","快读"),("disks","换盘"),("driveA","软驱 A"),("driveB","软驱 B"),
        ("states","存读档"),("keyboard","键盘"),("input","切换操作"),("pause","暂停/继续"),("menu","菜单"),
        ("speed","变速"),("shot","截图"),("rewind","倒带"),("undo","撤销读档"),("previous","上张盘"),("user","用户盘"),("empty","留空")
    ]
    static let keys: [(String,String)] = {
        var result = [("k13","Enter"),("k27","Esc"),("k32","空格"),("k9","Tab"),("k8","BS"),("k19","Stop"),("k304","Shift"),("k306","Ctrl"),("k308","Alt"),("k302","Kana"),("k273","↑"),("k274","↓"),("k276","←"),("k275","→")]
        for i in 0...9 { result.append(("k\(256+i)", "小键盘\(i)")) }
        for i in 1...10 { result.append(("k\(281+i)", "F\(i)")) }
        for c in "abcdefghijklmnopqrstuvwxyz0123456789@[]\\-^:;,./_".unicodeScalars {
            result.append(("k\(c.value)", String(c).uppercased()))
        }
        return result
    }()
    static let labels = Dictionary(uniqueKeysWithValues: actions + keys)
    static func valid(_ values: [String]?) -> [String]? {
        guard let values = values, values.count == 8, values.allSatisfy({ labels[$0] != nil }) else { return nil }
        return values
    }
    static var global: [String] { valid(UserDefaults.standard.stringArray(forKey: "toolRing")) ?? defaults }
    static func effective(_ game: Game) -> [String] { valid(game.input.toolRing) ?? global }
}

struct ToolRingEditor: View {
    @ObservedObject var store: LibraryStore
    let game: Game?
    var saved: (([String]?) -> Void)? = nil
    @State private var layout = ToolRing.defaults
    @State private var inherit = false
    @State private var selected = 0
    @State private var status = ""
    var body: some View {
        Form {
            if let game = game {
                Section(game.name) { Toggle("跟随全局布局", isOn: $inherit) }
            }
            Section("选择方位，再指定快捷操作或按键") {
                ForEach(ToolRing.grid.indices, id: \.self) { row in
                    HStack {
                        ForEach(ToolRing.grid[row], id: \.self) { index in
                            if index < 0 { Image(systemName: "circle.grid.3x3.fill").frame(maxWidth: .infinity) }
                            else {
                                Button {
                                    selected = index
                                } label: {
                                    Text(ToolRing.labels[(inherit ? ToolRing.global : layout)[index]] ?? "")
                                        .font(.caption).frame(maxWidth: .infinity, minHeight: 46)
                                        .background(selected == index ? necAccent.opacity(0.22) : necSurface).cornerRadius(8)
                                }.buttonStyle(.borderless)
                            }
                        }
                    }
                }
                Menu("指定「\(ToolRing.positions[selected])」") {
                    ForEach(ToolRing.actions, id: \.0) { id, label in Button(label) { assign(id) } }
                    Menu("按键") {
                        ForEach(ToolRing.keys.filter { allowed($0.0) }, id: \.0) { id, label in Button(label) { assign(id) } }
                    }
                }
                Button("恢复默认布局") { layout = ToolRing.defaults; status = "" }
            }.disabled(inherit)
            Button("保存布局", action: commit)
            if !status.isEmpty { Text(status).foregroundColor(necAccent) }
            Text("选择已有快捷项会交换两个位置。长按工具球中央始终可以打开游戏菜单。").font(.caption)
        }.navigationTitle(game == nil ? "全局工具球" : "本游戏工具球").disabled(store.busy)
            .onAppear {
                if let game = game { layout = ToolRing.effective(game); inherit = game.input.toolRing == nil }
                else { layout = ToolRing.global }
            }
    }
    private func allowed(_ id: String) -> Bool {
        guard game?.platform == 88, let code = Int(id.dropFirst()) else { return true }
        return !(287...291).contains(code)
    }
    private func assign(_ id: String) {
        if id != "empty", let other = layout.firstIndex(of: id) { layout.swapAt(other, selected) }
        else { layout[selected] = id }
        status = ""
    }
    private func commit() {
        let newValue = inherit ? nil : layout
        if let game = game {
            store.perform("正在保存布局…", operation: {
                try store.files.update(game.id, platform: game.platform) { $0.input.toolRing = newValue }
            }) { _ in status = "已保存"; saved?(newValue) }
        } else {
            UserDefaults.standard.set(layout, forKey: "toolRing")
            status = "已保存"; saved?(layout)
        }
    }
}
