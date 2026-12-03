import SwiftUI
import BackgroundTasks
import UserNotifications

@MainActor final class ReleaseUpdates: ObservableObject {
    static let shared = ReleaseUpdates()
    static let job = "org.necmobile.ios.release-check"
    private let defaults = UserDefaults.standard
    @Published var busy = false
    @Published var status = UserDefaults.standard.string(forKey:"releaseStatus") ?? ""
    var enabled: Bool { defaults.object(forKey:"releaseEnabled") as? Bool ?? true }
    var download: URL? { Self.link(defaults.string(forKey:"ipaURL")) }
    var alternate: URL? { Self.link(defaults.string(forKey:"ipaMirror")) }
    static func link(_ string:String?) -> URL? {
        guard let s=string, let u=URL(string:s), u.scheme?.lowercased()=="https", u.host != nil, u.user==nil, u.password==nil else { return nil }
        return u
    }
    func schedule() {
        guard enabled else { BGTaskScheduler.shared.cancel(taskRequestWithIdentifier:Self.job);return }
        let r=BGAppRefreshTaskRequest(identifier:Self.job);r.earliestBeginDate=Date(timeIntervalSinceNow:12*3600)
        try? BGTaskScheduler.shared.submit(r)
    }
    func notifyPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options:[.alert,.sound]){_,_ in}
    }
    func check(manual:Bool=false) async -> Bool {
        guard !busy else { return false }
        if !manual && (!enabled || Date().timeIntervalSince1970-defaults.double(forKey:"releaseChecked")<12*3600) {return true}
        busy=true;defer{busy=false}
        let installed=Bundle.main.object(forInfoDictionaryKey:"CFBundleShortVersionString") as? String ?? "0"
        let feeds=[defaults.string(forKey:"releaseFeed") ?? "", "https://api.github.com/repos/yy487/NEC-Mobile/releases?per_page=50","https://yy487.github.io/NEC-Mobile/releases.json"]
        for url in feeds.compactMap(Self.link) {
            if Task.isCancelled {return false}
            do {
                var req=URLRequest(url:url,timeoutInterval:7);req.setValue("NEC-Mobile-iOS",forHTTPHeaderField:"User-Agent")
                let (data,response)=try await URLSession.shared.data(for:req)
                guard (response as? HTTPURLResponse)?.statusCode==200, data.count<=2*1024*1024 else {continue}
                let json=try JSONSerialization.jsonObject(with:data)
                guard let releases=(json as? [[String:Any]]) ?? ((json as? [String:Any])?["releases"] as? [[String:Any]]) else {continue}
                var best=installed, assetURL:URL?, mirror:URL?, hasIPA=false
                for release in releases {
                    guard release["draft"] as? Bool != true, release["prerelease"] as? Bool != true,
                          let tag=(release["tag_name"] ?? release["tag"]) as? String else {continue}
                    let version=tag.replacingOccurrences(of:"(?i)^(ios[-_/])?v?",with:"",options:.regularExpression)
                    guard version.range(of:#"^[0-9]{1,6}(\.[0-9]{1,6}){0,3}$"#,options:.regularExpression) != nil else {continue}
                    for asset in release["assets"] as? [[String:Any]] ?? [] {
                        guard let name=asset["name"] as? String, name.lowercased().hasSuffix(".ipa"),
                              (asset["state"] as? String ?? "uploaded")=="uploaded",
                              let link=Self.link((asset["browser_download_url"] ?? asset["url"]) as? String) else {continue}
                        hasIPA=true
                        func components(_ value:String)->[Int] {let p=value.split(separator:".").compactMap{Int($0)};return p+Array(repeating:0,count:max(0,4-p.count))}
                        if components(best).lexicographicallyPrecedes(components(version)) { best=version;assetURL=link;mirror=Self.link(asset["mirror"] as? String) }
                    }
                }
                if Task.isCancelled {return false}
                let message=assetURL == nil ? (hasIPA ? "当前已是最新稳定版" : "尚无公开发布的 iOS 稳定版 IPA") : "可更新至 "+best
                defaults.set(assetURL?.absoluteString,forKey:"ipaURL");defaults.set(mirror?.absoluteString,forKey:"ipaMirror")
                defaults.set(message,forKey:"releaseStatus");defaults.set(Date().timeIntervalSince1970,forKey:"releaseChecked");status=message
                if !manual,enabled,assetURL != nil,defaults.string(forKey:"releaseNotified") != best {
                    let center=UNUserNotificationCenter.current()
                    if (await center.notificationSettings()).authorizationStatus == .authorized {
                        let note=UNMutableNotificationContent();note.title="NEC Mobile "+best;note.body="在最近更新中查看 iOS 安装包。"
                        try await center.add(UNNotificationRequest(identifier:"release-"+best,content:note,trigger:nil))
                        defaults.set(best,forKey:"releaseNotified")
                    }
                }
                return true
            } catch {continue}
        }
        if !Task.isCancelled {status="暂时无法连接更新源，可稍后重试"}
        return false
    }
}

struct ReleaseControls: View {
    @ObservedObject var updates=ReleaseUpdates.shared
    @AppStorage("releaseEnabled") private var enabled=true
    @AppStorage("releaseFeed") private var feed=""
    @State private var draft=""
    var body: some View {
        VStack(alignment:.leading,spacing:12) {
            Toggle("联网时自动检查",isOn:$enabled).onChange(of:enabled){on in updates.schedule();if on {updates.notifyPermission();Task{_ = await updates.check(manual:true)}}}
            if !updates.status.isEmpty {Text(updates.status).foregroundColor(necAccent)}
            Button(updates.busy ? "正在检查…" : "检查更新"){Task{_ = await updates.check(manual:true)}}.disabled(updates.busy)
            if let url=updates.download {Link("下载 IPA（需个人签名）",destination:url)}
            if let url=updates.alternate {Link("备用下载",destination:url)}
            DisclosureGroup("更新源与通知") {
                TextField("发行方 HTTPS 镜像清单（可留空）",text:$draft).textInputAutocapitalization(.never).disableAutocorrection(true)
                Button("保存并检查"){feed=draft.trimmingCharacters(in:.whitespacesAndNewlines);Task{_ = await updates.check(manual:true)}}.disabled(!draft.isEmpty && ReleaseUpdates.link(draft)==nil)
                if enabled {Button("启用系统更新提醒"){updates.notifyPermission()}}
            }
        }.onAppear{draft=feed}
    }
}
