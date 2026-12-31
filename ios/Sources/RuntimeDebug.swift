import SwiftUI
import Combine
import UIKit

struct RuntimeDebug: View {
    @ObservedObject var session: PlayerSession
    @State private var pages = [String](repeating: "", count: 4)
    @State private var page = 0
    @State private var address = "00000000"
    @State private var bank = ""
    @State private var reading = false
    @State private var notice = ""
    @State private var copied = false
    @State private var sample: UIImage?
    private let refresh = Timer.publish(every: 0.6, on: .main, in: .common).autoconnect()

    var body: some View {
        Form {
            Section {
                HStack {
                    Button(session.debugLive ? "暂停" : "实时运行") {
                        session.debugLive.toggle()
                        if !session.debugLive { read() }
                    }
                    Spacer()
                    Button("前进一帧") { read(1) }.disabled(session.debugLive)
                    Spacer()
                    Button("刷新") { read() }
                }.buttonStyle(.borderless).disabled(reading || !session.canInspect)
                if !notice.isEmpty { Text(notice).foregroundColor(.orange).font(.caption) }
                if let image = sample, !session.debugLive {
                    Image(uiImage: image).resizable().interpolation(.none).scaledToFit().frame(maxHeight: 156)
                        .frame(maxWidth: .infinity).accessibilityLabel("当前帧原画")
                }
                Picker("调试信息", selection: $page) {
                    Text("机器").tag(0)
                    Text("内存").tag(1)
                    Text("事件").tag(2)
                    if session.game.platform == 98 { Text("DOS").tag(3) }
                }.pickerStyle(.segmented)
            }
            if page == 1 {
                Section("只读 RAM · 十六进制") {
                    HStack {
                        TextField("地址", text: $address)
                        TextField("区号（自动）", text: $bank)
                        Button("查看") { read() }.buttonStyle(.borderless).disabled(reading)
                    }.keyboardType(.asciiCapable).autocapitalization(.allCharacters).disableAutocorrection(true)
                }
            }
            Section {
                ScrollView(.horizontal, showsIndicators: true) {
                    Text(pages[page].isEmpty ? "暂无记录" : pages[page])
                        .font(.system(.caption, design: .monospaced)).textSelection(.enabled)
                        .fixedSize(horizontal: true, vertical: true)
                }
            }
            Section {
                Button(copied ? "报告已复制" : "复制调试报告") {
                    UIPasteboard.general.setItems([["public.utf8-plain-text": [pages[0],pages[2],pages[3]].joined(separator: "\n")]],
                                                  options: [.localOnly: true])
                    copied = true
                }.disabled(pages[0].isEmpty)
                Button("清空事件与 DOS 记录") { read(2) }.disabled(reading || !session.canInspect)
                Text("报告含盘名和游戏内 DOS 路径，不包含 RAM 内容。分享前请检查。").font(.caption).foregroundColor(.secondary)
            }
        }
        .navigationTitle("Debug · 运行调试").navigationBarTitleDisplayMode(.inline)
        .onAppear { read() }
        .onReceive(refresh) { _ in if session.debugLive { read() } }
        .onChange(of: session.foreground) { active in
            if active { read() } else { session.debugLive = false }
        }
    }

    private func read(_ action: Int = 0) {
        guard !reading && session.canInspect else { return }
        func hex(_ text: String) -> UInt32? {
            let value = text.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            return UInt32(value.hasPrefix("0X") ? String(value.dropFirst(2)) : value, radix: 16)
        }
        let region = bank.isEmpty ? -1 : hex(bank).map { Int($0) } ?? -2
        guard let offset = hex(address), region >= -1, region <= Int(Int32.max) else {
            notice = "请输入有效的十六进制地址和区号"; return
        }
        reading = true
        let player = session
        player.store.queue.async {
            let data = NECBridge.debugSnapshot(action, address: offset, bank: region)
            let parts = Array(data).split(separator: UInt8(12), omittingEmptySubsequences: false).map {
                String(data: Data($0), encoding: oemJapanese) ?? String(decoding: $0, as: UTF8.self)
            }
            DispatchQueue.main.async {
                reading = false
                if action == 1 && parts.count == 4 { player.stepped() }
                guard player.canInspect else { return }
                guard parts.count == 4 else { notice = "未取得快照，请先暂停，再刷新"; return }
                notice = ""
                var next = parts
                let geometry = NECBridge.videoGeometry()
                next[0] += "\n画面 \(geometry >> 16) × \(geometry & 65535)"
                next[0] += "\nA  " + player.game.label(player.mountedDisk(0))
                next[0] += "\nB  " + player.game.label(player.mountedDisk(1))
                if player.game.platform == 98 {
                    next[0] += "\n硬盘  " + player.game.label(player.game.hardDisk)
                    next[0] += "\nCD-ROM  " + (player.game.optical?.label ?? "空")
                }
                pages = next
                if !player.debugLive, let png = player.display?.snapshotPNG() { sample = UIImage(data: png) }
                if action != 0 { copied = false }
            }
        }
    }
}
