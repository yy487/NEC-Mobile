using System.IO;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

internal static class Files
{
    public static string Home { get; } = File.Exists(Path.Combine(AppContext.BaseDirectory,"portable.mode"))
        ? Path.Combine(AppContext.BaseDirectory,"UserData")
        : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NEC Mobile", "Windows");
    public static string Games => Path.Combine(Home, "Games");
    public static string GamePath(string id)
    {
        if (!Guid.TryParseExact(id, "N", out _)) throw new InvalidDataException("无法识别游戏编号");
        return Path.Combine(Games, id);
    }
    public static string Asset(string file) => Path.Combine(AppContext.BaseDirectory, file);
    public static string Key() => Guid.NewGuid().ToString("N");
    private static readonly JsonSerializerOptions Json = new() { IgnoreReadOnlyProperties = true, WriteIndented = true };
    public static T Read<T>(string file) where T : class =>
        JsonSerializer.Deserialize<T>(File.ReadAllBytes(file), Json) ?? throw new InvalidDataException("记录为空");
    public static void Write<T>(string path, T data)
    {
        string part = path + "." + Key() + ".part";
        try
        {
            using (var output = new FileStream(part, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                JsonSerializer.Serialize(output, data, Json);
                output.Flush(true);
            }
            File.Move(part, path, true);
        }
        finally { File.Delete(part); }
    }
    public static string Size(long bytes) => bytes switch
    {
        >= 1073741824 => $"{bytes / 1073741824d:0.##} GiB",
        >= 1048576 => $"{bytes / 1048576d:0.##} MiB",
        _ => $"{bytes / 1024d:0.##} KiB"
    };
    public static string Elapsed(long seconds) => seconds switch
    {
        >= 3600 => $"{seconds/3600} 小时 {seconds%3600/60} 分",
        >= 60 => $"{seconds/60} 分钟",
        _ => $"{seconds} 秒"
    };
    public static string SafeName(string name)
    {
        var invalid = Path.GetInvalidFileNameChars();
        var text = new string(name.Select(c => invalid.Contains(c) ? '_' : c).ToArray()).Trim(' ', '.');
        return text.Length == 0 ? "NEC" : text[..Math.Min(text.Length, 100)];
    }
    public static void RemoveStage(string parent, string path)
    {
        if (Directory.Exists(path) && Path.GetDirectoryName(Path.GetFullPath(path)) == Path.GetFullPath(parent) &&
            Path.GetFileName(path).StartsWith(".part-", StringComparison.Ordinal) &&
            !File.GetAttributes(path).HasFlag(FileAttributes.ReparsePoint))
            Directory.Delete(path, true);
    }
}

internal record Preferences
{
    private static string PathName => Path.Combine(Files.Home, "settings.json");
    public string Theme { get; init; } = "system";
    public bool Grid { get; init; } = true;
    public bool Collapsed { get; init; }
    public int Level { get; init; } = 9;
    public int Volume { get; init; } = 70;
    public int RewindSeconds { get; init; }
    public bool PauseInactive { get; init; } = true;
    public bool HidePointer { get; init; } = true;
    public int MouseSpeed { get; init; } = 1;
    public bool Motion { get; init; } = true;
    public bool Sharp { get; init; } = true;
    public int CrtMode { get; init; }
    public static readonly string[] CrtLabels=["原画","柔和","经典"];
    public bool AutoResume { get; init; } = true;
    public int ZipCodepage { get; init; } = 932;
    public string Sort { get; init; } = "recent";
    public string Template { get; init; } = "";
    public string TemplateName { get; init; } = "";
    public string TemplateDrive { get; init; } = "A";
    public string Initialization { get; init; } = "";
    public static Preferences Load() => File.Exists(PathName) ? Files.Read<Preferences>(PathName) : new();
    public void Save() => Files.Write(PathName, this);
}

internal record Disk(string File, string Name, long Bytes, bool Packed, int Hint)
{
    public string DiskTitle { get; init; } = "";
    public string Role { get; init; } = "";
    public string Generated { get; init; } = "";
    public string Plan { get; init; } = "";
    public string[] Programs { get; init; } = [];
    public bool User => Role.Contains("用户盘") || Generated == "save";
    public string Format => Path.GetExtension(File).TrimStart('.').ToUpperInvariant();
    public bool Hard => Format is "HDI" or "NHD" or "HDD" or "THD";
    public string Caption => $"{Format}  ·  {Files.Size(Bytes)}" + (Packed ? "  ·  NECZ" : "");
    public override string ToString() => Name;
}

internal record Drives(string A = "", string B = "", string Hdd = "", bool BootHdd = false)
{
    public string Cd { get; init; } = "";
    public static Drives Arrange(IEnumerable<Disk> disks)
    {
        var items = disks.ToList();
        var soft = items.Where(d => !d.Hard).ToList();
        var system = soft.Find(d => Regex.IsMatch(Path.GetFileNameWithoutExtension(d.Name),
            @"(?i)(^|[ ._()\[\]-])(s|system|boot)(?=$|[ ._()\[\]-])|系统|系統|启动|起動|システム"));
        var a = system ?? soft.FirstOrDefault();
        var b = soft.FirstOrDefault(d => d != a && !Regex.IsMatch(d.Name, "(?i)user|save|用户|存档|ユーザ"))
            ?? soft.FirstOrDefault(d => d != a);
        var hd = items.FirstOrDefault(d => d.Hard);
        return new(a?.File ?? "", b?.File ?? "", hd?.File ?? "", hd != null && system == null);
    }
    public void Validate(Game game)
    {
        if (A != "" && A == B) throw new IOException("同一张盘不能同时放入两台软驱。");
        if (BootHdd ? Hdd == "" : A == "") throw new IOException(BootHdd ? "请选择启动硬盘。" : "请为软驱 A 选择启动盘。");
        if (Cd!="")
        {
            var disc=game.Cds.Find(d=>d.Cue==Cd);
            if(game.Platform!=98 || disc==null) throw new IOException("请为 PC-98 选择有效的 CD-ROM。");
            disc.Validate(game.Folder);
        }
        foreach (var (key, hard) in new[] { (A, false), (B, false), (Hdd, true) })
        {
            if (key.Length == 0) continue;
            var disk = game.Disks.Find(d => d.File == key);
            if (disk == null || disk.Hard != hard || !File.Exists(game.PathFor(disk.File)))
                throw new IOException("盘位引用的文件不存在或类型不符，请重新选择。");
            if (game.Platform == 88 && disk.Format is not ("D88" or "88D"))
                throw new IOException("PC-88 需要 D88 / 88D 软盘，请选择 PC-98 或更换磁盘。");
        }
    }
}

internal record Game
{
    public string Id { get; init; } = Files.Key();
    public required string Title { get; init; }
    public string Source { get; init; } = "";
    public int Platform { get; init; }
    public List<Disk> Disks { get; init; } = [];
    public List<CdRom> Cds { get; init; } = [];
    public Drives Boot { get; init; } = new();
    public bool Favorite { get; init; }
    public bool Archived { get; init; }
    public string Category { get; init; } = "";
    public string Notes { get; init; } = "";
    public bool Manual { get; init; }
    public bool Pending { get; init; }
    public int DosScanVersion { get; init; }
    public bool NeedsDosReview => Platform==98 && Pending && !Manual &&
        DosScanVersion < DosLaunch.ScanVersion && Disks.Count(d=>d.Generated=="" && !d.Hard)>1;
    public string StartupLabel => NeedsDosReview ? "多盘识别已更新，重新识别后可使用新的启动方案。" : Startup;
    public string Diagnosis { get; init; } = "";
    public string Startup { get; init; } = "";
    public bool SuggestMouse { get; init; }
    public string Cover { get; init; } = "";
    public List<GameFont> Fonts { get; init; } = [];
    public Dictionary<string,string> Pc88Fonts { get; init; } = [];
    public string MachineHint { get; init; } = "";
    public DateTimeOffset Added { get; init; } = DateTimeOffset.Now;
    public DateTimeOffset? LastPlay { get; init; }
    public long Seconds { get; init; }
    public Machine Machine { get; init; } = new();
    public Dictionary<string,int> Keys { get; init; } = [];
    public string Folder => Files.GamePath(Id);
    public string SystemName => $"PC-{Platform}";
    public string Info => $"{SystemName}  ·  {Disks.Count} 张盘" + (Cds.Count==0?"":$" + {Cds.Count} CD");
    public string TimeText => LastPlay?.ToLocalTime().ToString("MM/dd HH:mm") ?? "尚未游玩";
    public string PathFor(string file)
    {
        if (string.IsNullOrWhiteSpace(file) || file is "." or ".." || file != Path.GetFileName(file) ||
            file.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0) throw new InvalidDataException("游戏文件名无效");
        return Path.Combine(Folder, file);
    }
    public FileStream Lease() => new(Path.Combine(Folder,".session"),FileMode.OpenOrCreate,FileAccess.ReadWrite,FileShare.None);
    public string Label(string file) => Disks.Find(d => d.File == file)?.Name ?? Cds.Find(d=>d.Cue==file)?.Name ?? "空";
    public void Save() => Files.Write(Path.Combine(Folder, "game.json"), this);
    public static Game Read(string id)
    {
        var game = Files.Read<Game>(Path.Combine(Files.GamePath(id), "game.json"));
        if (game.Id != id || game.Platform is not (88 or 98) || string.IsNullOrWhiteSpace(game.Title) || game.Disks == null ||
            game.Cds==null || game.Cds.Count>32 || game.Cds.Any(d=>d==null))
            throw new InvalidDataException("游戏资料有误");
        foreach (var disk in game.Disks)
            if (!MediaProbe.IsDisk(disk.File) || disk.File != Path.GetFileName(disk.File))
                throw new InvalidDataException("磁盘名称有误");
        return game;
    }
}

internal record Machine
{
    public int Mode { get; init; }
    public string Font { get; init; } = "";
    public string Advanced { get; init; } = "";
    public string Aspect { get; init; } = "4:3";
    public string Board { get; init; } = "";
    public int Memory { get; init; } = 13;
    public bool Mouse { get; init; } = true;
    public bool Midi { get; init; }
    public bool Beep { get; init; } = true;
    public bool HighClock { get; init; }
    public bool Wait { get; init; } = true;
    public string[] Lines(int platform, Drives drives)
    {
        string board = string.IsNullOrEmpty(Board) ? (platform == 88 ? "OPNA" : "PC9801-86") : Board;
        static string On(bool value) => value ? "ON" : "OFF";
        return [
            $"startup_floppy_a={drives.A}", $"startup_floppy_b={drives.B}", $"startup_hard_disk={drives.Hdd}",
            $"startup_cd_rom={drives.Cd}",
            $"startup_boot_device={(drives.BootHdd ? "hdd" : "floppy")}", $"midi_enabled={On(Midi)}",
            $"m88_beep={On(Beep)}", $"m88_fdd_wait={On(Wait)}", $"m88_board={board}", $"m88_clock={(HighClock ? 80 : 40)}",
            $"np2kai_SNDboard={board}", $"np2kai_ExMemory={Memory}", $"np2kai_BEEP_vol={(Beep ? "3" : "0")}",
            ..MachineOptions.Resolve(platform, Advanced)
        ];
    }
}

internal sealed class Library
{
    public List<Game> Games { get; } = [];
    public int Unreadable { get; private set; }
    public void Reload()
    {
        Directory.CreateDirectory(Files.Games);
        Games.Clear();
        Unreadable = 0;
        foreach (var path in Directory.EnumerateDirectories(Files.Games))
        {
            string id = Path.GetFileName(path);
            if (!Guid.TryParseExact(id, "N", out _)) continue;
            try { Games.Add(Game.Read(id)); }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or JsonException or InvalidDataException or ArgumentException)
            { Unreadable++; }
        }
    }

    // The former preview only stored file references. Do not copy anything
    // from those entries until the user explicitly chooses to import them.
    internal record OldDisk(string Location, bool Favorite);
    public static List<OldDisk> Legacy()
    {
        string old = Path.Combine(Files.Home, "library-v1.json");
        return File.Exists(old) ? Files.Read<List<OldDisk>>(old) : [];
    }
}
