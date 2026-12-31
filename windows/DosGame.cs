using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

internal sealed class DosFacts
{
    public string Boot = "", Format = "", Reason = "";
    public bool Inferred;
    public int Partitions;
    public string[] Paths = [], Files = [], Programs = [], Configs = [], Directories = [];
    public Dictionary<string,string> Scripts = new(StringComparer.OrdinalIgnoreCase);
    public bool Ready => Boot is "ready" or "custom";
    public bool Supported => Format != "";
    public string System = "";

    [DllImport("nec_media.dll", ExactSpelling = true, CharSet = CharSet.Unicode, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    static extern IntPtr nec_inspect_v1(string path);

    public static DosFacts Read(string path)
    {
        string? json = Marshal.PtrToStringUTF8(nec_inspect_v1(path));
        if (json == null) return new() { Reason = "无法读取磁盘目录" };
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        static string Decode(JsonElement item) => Encoding.GetEncoding(932).GetString(
            Encoding.Latin1.GetBytes(item.GetString() ?? ""));
        string[] Names(string key) => root.GetProperty(key).EnumerateArray().Select(Decode).ToArray();
        if (!root.GetProperty("supported").GetBoolean())
            return new() { Reason = root.GetProperty("reason").GetString() ?? "" };
        var facts = new DosFacts {
            Boot = Decode(root.GetProperty("boot")), Format = Decode(root.GetProperty("fat")),
            System = Decode(root.GetProperty("system")), Inferred = root.GetProperty("inferred").GetBoolean(),
            Partitions = root.GetProperty("partitions").GetInt32(), Paths = Names("paths"),
            Files = Names("files"), Programs = Names("programs"),
            Configs = root.GetProperty("configs").EnumerateArray().Select(e => Decode(e.GetProperty("text"))).ToArray()
        };
        foreach (var script in root.GetProperty("batches").EnumerateArray())
            facts.Scripts[Decode(script.GetProperty("path"))] = Decode(script.GetProperty("text"));
        if (root.TryGetProperty("directories", out var dirs))
            facts.Directories = dirs.EnumerateArray().Select(Decode).ToArray();
        return facts;
    }
}

internal static class DosGame
{
    [DllImport("nec_media.dll", ExactSpelling = true, CharSet = CharSet.Unicode, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    static extern int nec_dos_prepare_v1(string image, string dir);
    [DllImport("nec_media.dll", ExactSpelling = true, CharSet = CharSet.Unicode, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    static extern int nec_dos_extract_v1(string image, string dir);

    static Encoding Oem => Encoding.GetEncoding(932, EncoderFallback.ExceptionFallback, DecoderFallback.ExceptionFallback);
    private static string Guest(string path)
    {
        string[] parts = path.Split('/');
        if (parts.Length > 13) throw new IOException("DOS 目录层级过深。");
        foreach (var part in parts)
        {
            string[] pair = part.Split('.');
            if (pair.Length > 2 || pair[0].Length == 0 || Oem.GetByteCount(pair[0]) > 8 ||
                (pair.Length == 2 && Oem.GetByteCount(pair[1]) is 0 or > 3) ||
                part.IndexOfAny(" \t\r\n\"*+,/:;<=>?[\\]|&%".ToCharArray()) >= 0 ||
                part.Any(char.IsControl) ||
                Regex.IsMatch(pair[0], @"(?i)^(CON|PRN|AUX|NUL|LPT[1-9]|COM[1-9])$"))
                throw new IOException($"DOS 路径需要使用 8.3 短文件名。请检查 {part}");
        }
        return path;
    }
    private static string Start(string drive, string path)
    {
        string full = "\\" + Guest(path).Replace('/','\\');
        string dir = full[..full.LastIndexOf('\\')];
        if (dir.Length == 0) dir = "\\";
        return $"@ECHO OFF\r\n{drive}:\r\nCD {dir}\r\n{drive}:{full}\r\n";
    }
    private static void ListFiles(string dir, IEnumerable<string> names) =>
        File.WriteAllText(Path.Combine(dir,"names.oem"), string.Join('\n',names) + "\n", Oem);

    private static Disk Create(string dir, int level, string label, string role, string plan, string script,
        IEnumerable<InputFile> inputs, CancellationToken cancel, bool floppy = false, string? template = null, bool rootLayout = false,
        string drive = "A", string initialization = "")
    {
        string work = Path.Combine(dir, ".part-" + Files.Key());
        Directory.CreateDirectory(work);
        try
        {
            var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var paths = new List<string>();
            string Allocate(string name)
            {
                if (!names.Add(name)) throw new IOException($"文件重名，未覆盖 {name}。");
                paths.Add(name);
                return Path.Combine(work, paths.Count.ToString());
            }
            string ext = floppy ? ".fdi" : ".hdi";
            string raw = Path.Combine(work, "disk.part");
            if (template == null) File.Copy(Files.Asset("freedos-v2" + ext), raw);
            else MediaProbe.Convert(template, raw);
            long total = 0;
            foreach (var item in inputs)
            {
                cancel.ThrowIfCancellationRequested();
                total += item.Length;
                if (total > new FileInfo(raw).Length) throw new IOException("数据超过 FreeDOS 硬盘容量。");
                item.CopyTo(Allocate((rootLayout ? "" : "NECGAME/") + Guest(item.Relative)), cancel);
            }
            if (!rootLayout)
            {
                string prefix=initialization.TrimEnd('\r','\n','\x1a').ReplaceLineEndings("\r\n");
                if (prefix.Length==0) prefix="@ECHO OFF";
                File.WriteAllText(Allocate("AUTOEXEC.BAT"), floppy ? script : prefix+"\r\n"+drive+":\\NECMOB\\START.BAT\r\n", Oem);
                if (!floppy) File.WriteAllText(Allocate("NECMOB/START.BAT"), script, Oem);
                else File.WriteAllText(Allocate("CONFIG.SYS"), "FILES=30\r\nBUFFERS=10\r\n", Oem);
            }
            ListFiles(work, paths);
            if (nec_dos_prepare_v1(raw, work) == 0)
                throw new IOException("无法写入 FreeDOS 模板，请检查磁盘容量和 DOS 文件名。");
            string file = Path.ChangeExtension(raw, ext);
            File.Move(raw, file);
            var prepared = MediaProbe.Prepare(file, label, dir, level).Single();
            return prepared with { Generated = role, Plan = plan, Role = label.Split('·')[0].Trim() };
        }
        finally { Files.RemoveStage(dir, work); }
    }
    public static Disk Build(List<InputFile> all, InputFile program, string dir, int level, CancellationToken cancel)
    {
        var payload = all.Where(f => !MediaProbe.IsDisk(f.Name) &&
            !Regex.IsMatch(f.Name, @"(?i)^(folder|front|title|cover)\.(png|jpg|jpeg|bmp)$") &&
            f.Extension is not (".zip" or ".lnk" or ".url" or ".pif")).ToList();
        string prefix = program.Relative[..(program.Relative.LastIndexOf('/') + 1)];
        while (prefix.Length > 0 && payload.Any(x => !x.Relative.StartsWith(prefix,StringComparison.OrdinalIgnoreCase)))
        {
            string parent = prefix.TrimEnd('/');
            prefix = parent[..(parent.LastIndexOf('/') + 1)];
        }
        string entry = program.Relative[prefix.Length..];
        var preferences=Preferences.Load();
        bool custom=Guid.TryParseExact(preferences.Template,"N",out _);
        string drive=custom && Regex.IsMatch(preferences.TemplateDrive,"^[A-F]$") ? preferences.TemplateDrive : "A";
        string? image=custom ? Path.Combine(Files.Home,"templates",preferences.Template+".hdi") : null;
        return Create(dir, level, "DOS 游戏硬盘 · " + entry, "installed", entry,
            Start(drive, "NECGAME/" + entry), payload.Select(p => p with { Relative = p.Relative[prefix.Length..] }), cancel,
            template:image,drive:drive,initialization:custom?preferences.Initialization:"");
    }

    public static Disk Startup(string folder, int level, Disk source, string entry, bool installer, CancellationToken cancel)
    {
        bool installed = source.Generated == "installer";
        string role = installed ? "installed" : installer ? "installer" : "boot";
        string label = installed ? "游戏硬盘" : installer ? "安装目标硬盘" : "系统盘";
        string drive = installed ? "A" : source.Hard ? "C" : "B";
        return Create(folder,level,label + " · " + entry,role,source.File + "/" + entry,
            Start(drive, entry),[],cancel,!installer && !installed,installed ? Path.Combine(folder,source.File) : null);
    }

    // Use numbered staging files, including for guest names with CP932
    // trail bytes. No archive or FAT path becomes a host path.
    public static Disk Rebuild(string folder, int level, List<(Disk Disk,DosFacts Info)> data, string entry,
        CancellationToken cancel, string? root = null, bool tbs = false)
    {
        string stage = Path.Combine(folder, ".part-" + Files.Key());
        Directory.CreateDirectory(stage);
        try
        {
            Dictionary<string,InputFile> payload = new(StringComparer.OrdinalIgnoreCase);
            foreach (var (disk,info) in data)
            {
                cancel.ThrowIfCancellationRequested();
                if (!info.Supported || info.Inferred || info.Partitions > 1)
                    throw new IOException("整组盘包含未知或多分区格式，请保留原盘启动。");
                string work = Path.Combine(stage, Files.Key());
                Directory.CreateDirectory(work);
                var names = info.Paths.Except(info.Directories, StringComparer.OrdinalIgnoreCase)
                    .Where(n => !tbs || Regex.IsMatch(n,@"(?i)^TBS\d\d\.INS$"))
                    .Where(n => root == null || n.StartsWith(root, StringComparison.OrdinalIgnoreCase))
                    .Where(n => !Regex.IsMatch(n, @"(?i)^(IO\.SYS|KERNEL\.SYS|MSDOS\.SYS|COMMAND\.COM|FDCONFIG\.SYS)$")).ToArray();
                if (names.Length == 0) continue;
                ListFiles(work, names);
                if (nec_dos_extract_v1(Path.Combine(folder, disk.File), work) == 0)
                    throw new IOException("无法从 " + disk.Name + " 读取游戏目录。");
                for (int i = 0; i < names.Length; i++)
                {
                    string file = Path.Combine(work, (i + 1).ToString());
                    string guest = names[i][(root?.Length ?? 0)..];
                    var input = new InputFile(guest, new FileInfo(file).Length, () => File.OpenRead(file));
                    if (payload.TryGetValue(guest, out var previous))
                    {
                        if (!EqualContents(previous, input)) throw new IOException("不同磁盘上有同名且内容不同的文件，未合并 " + guest);
                    }
                    else payload.Add(guest, input);
                }
            }
            return Create(folder, level, "游戏硬盘 · " + entry, "installed", entry, Start("A","NECGAME/" + entry),
                tbs ? TbsInstaller.Unpack(payload) : payload.Values, cancel, rootLayout:root != null || tbs);
        }
        finally { Files.RemoveStage(folder,stage); }
    }
    static bool EqualContents(InputFile a, InputFile b)
    {
        if (a.Length != b.Length) return false;
        using var left = a.Open();
        using var right = b.Open();
        byte[] x = new byte[32768], y = new byte[32768];
        int n;
        while ((n=left.Read(x)) > 0)
        {
            right.ReadExactly(y.AsSpan(0,n));
            if (!x.AsSpan(0,n).SequenceEqual(y.AsSpan(0,n))) return false;
        }
        return true;
    }
}
