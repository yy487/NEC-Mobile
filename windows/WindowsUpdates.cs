using System.Diagnostics;
using System.Net.Http;
using System.Text.Json;

namespace NEC.Desktop;

public partial class MainWindow
{
    internal static Version? LatestWindowsVersion(JsonElement releases)
    {
        Version? best=null;
        const string prefix="windows-v";
        foreach(var release in releases.EnumerateArray())
        {
            if(release.GetProperty("draft").GetBoolean() || release.GetProperty("prerelease").GetBoolean()) continue;
            string? tag=release.GetProperty("tag_name").GetString();
            if(tag==null || !tag.StartsWith(prefix,StringComparison.Ordinal) ||
               !Version.TryParse(tag[prefix.Length..],out var version) || version.ToString()!=tag[prefix.Length..] ||
               version<=best) continue;
            foreach(var asset in release.GetProperty("assets").EnumerateArray())
            {
                string name=asset.GetProperty("name").GetString() ?? "";
                if(asset.GetProperty("state").GetString()=="uploaded" &&
                   (name=="NEC.Desktop.exe" || name.EndsWith("Windows-x64-portable.zip",StringComparison.OrdinalIgnoreCase)))
                {
                    best=version;
                    break;
                }
            }
        }
        return best;
    }

    async void CheckWindowsUpdate()
    {
        await Work("检查 Windows 更新",async (cancel,progress)=>{
            progress.Report("正在连接 GitHub…");
            using var client=new HttpClient { Timeout=TimeSpan.FromSeconds(12), MaxResponseContentBufferSize=4*1024*1024 };
            client.DefaultRequestHeaders.UserAgent.ParseAdd("NEC-Mobile-Windows");
            const string api="https://api.github.com/repos/yy487/NEC-Mobile/releases?per_page=50";
            byte[] data;
            try { data=await client.GetByteArrayAsync(api,cancel); }
            catch(OperationCanceledException) when(!cancel.IsCancellationRequested)
            { throw new TimeoutException("连接 GitHub 超时，请稍后重试。"); }
            using var json=JsonDocument.Parse(data);
            var latest=LatestWindowsVersion(json.RootElement) ?? throw new InvalidOperationException("未找到可下载的 Windows 稳定版。");
            var current=typeof(App).Assembly.GetName().Version!;
            if(latest<=current) { Notify($"当前已是最新版本。GitHub 稳定版为 {latest}。"); return; }
            if(Sheet.Confirm(this,$"发现 Windows {latest}","请按发布页说明更新。关闭播放器和游戏库后再替换程序，保留 UserData。","打开发布页"))
                Process.Start(new ProcessStartInfo($"https://github.com/yy487/NEC-Mobile/releases/tag/windows-v{latest}") { UseShellExecute=true });
        });
    }
}
