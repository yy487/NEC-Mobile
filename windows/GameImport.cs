using System.IO;
using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

internal sealed record InputFile(string Relative, long Length, Func<Stream> Open)
{
    public string Name => Path.GetFileName(Relative);
    public string Extension => Path.GetExtension(Name).ToLowerInvariant();

    public void CopyTo(string file, CancellationToken cancel)
    {
        using var input = Open();
        using var output = new FileStream(file, FileMode.CreateNew, FileAccess.Write, FileShare.None);
        byte[] buffer = new byte[81920];
        long left = Length;
        while (left > 0)
        {
            cancel.ThrowIfCancellationRequested();
            int n = input.Read(buffer, 0, (int)Math.Min(buffer.Length, left));
            if (n == 0) throw new InvalidDataException($"{Name} 的内容不完整。");
            output.Write(buffer, 0, n);
            left -= n;
        }
        if (input.ReadByte() != -1) throw new InvalidDataException($"{Name} 的实际大小与记录不符。");
    }
}

internal sealed class GameImport : IDisposable
{
    private const long MaxTotal = 8L << 30;
    private const int MaxEntries = 2048;
    private readonly ZipArchive? archive;
    public readonly List<InputFile> Contents = [];
    public readonly string Title;
    public readonly string Source;
    public List<InputFile> Disks { get; } = [];
    public List<InputFile> Programs { get; } = [];
    public bool HasCd => Contents.Any(x=>x.Extension==".cue");
    private readonly int codepage;
    public bool IsBackup => Contents.Any(x => x.Relative == "NEC-Mobile/backup.json");
    public MobileArchive? Mobile { get; }

    public static List<string[]> Group(IEnumerable<string> selection)
    {
        var loose = new List<string>();
        var groups = new List<string[]>();
        foreach (string path in selection.Distinct(StringComparer.OrdinalIgnoreCase))
        {
            if (Directory.Exists(path) || Path.GetExtension(path).ToLowerInvariant() is ".zip" or ".necsave")
                groups.Add([path]);
            else loose.Add(path);
        }
        if (loose.Count != 0) groups.Insert(0, loose.ToArray());
        return groups;
    }

    public GameImport(string[] paths, int codepage, CancellationToken cancel)
    {
        Source = paths[0];
        this.codepage=codepage;
        string name = Path.GetFileNameWithoutExtension(Source);
        try
        {
            if (Directory.Exists(Source))
            {
                name = new DirectoryInfo(Source).Name;
                var options = new EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = false,
                    AttributesToSkip = FileAttributes.ReparsePoint, MaxRecursionDepth = 12 };
                foreach (string file in Directory.EnumerateFiles(Source, "*", options))
                {
                    cancel.ThrowIfCancellationRequested();
                    Add(new(Path.GetRelativePath(Source, file), new FileInfo(file).Length, () => File.OpenRead(file)));
                }
            }
            else if (paths.Length == 1 && (Source.EndsWith(".zip", StringComparison.OrdinalIgnoreCase) || IsZip(Source)))
            {
                if (new FileInfo(Source).Length > MaxTotal) throw new IOException("ZIP 超过 8 GiB。");
                archive = ZipFile.Open(Source, ZipArchiveMode.Read, Encoding.GetEncoding(codepage));
                if (archive.Entries.Count > MaxEntries) throw new IOException("ZIP 项目过多，请选择单款游戏。");
                foreach (var entry in archive.Entries)
                {
                    cancel.ThrowIfCancellationRequested();
                    if (entry.Name.Length == 0 || entry.FullName.EndsWith('\\')) continue;
                    Add(new(entry.FullName, entry.Length, entry.Open));
                }
            }
            else
            {
                foreach (string file in paths) Add(new(Path.GetFileName(file), new FileInfo(file).Length, () => File.OpenRead(file)));
                if (paths.Length > 1)
                {
                    string stem = Regex.Replace(name, @"(?i)[ _.-]*(disk|disc|盘)?[ _.-]*[a-b0-9]+$", "");
                    if (stem.Length > 1) name = stem;
                }
            }
            Title = string.IsNullOrWhiteSpace(name) ? "未命名游戏" : name[..Math.Min(name.Length, 100)];
            if (IsBackup) return;
            Mobile = MobileArchive.Open(Contents);
            long total = 0;
            foreach (var item in Contents)
            {
                cancel.ThrowIfCancellationRequested();
                if (item.Length < 0 || item.Length > MaxTotal - total) throw new IOException("单款游戏展开后不能超过 8 GiB。");
                total += item.Length;
                if (Mobile != null)
                {
                    if(Mobile.Includes(item)) Disks.Add(item);
                    continue;
                }
                if (MediaProbe.IsDisk(item.Name)) Disks.Add(item);
                else if (item.Extension is ".bat" or ".exe" or ".com") Programs.Add(item);
                else if (item.Extension!=".cue" && !(item.Extension==".bin" && item.Length>16L<<20) &&
                         item.Length >= 16 && IsNfd(item)) Disks.Add(item with { Relative = item.Relative + ".nfd" });
            }
            if (!HasCd && Mobile==null && archive==null && !Directory.Exists(Source) &&
                Contents.Any(x=>x.Extension==".bin" && x.Length>16L<<20))
                throw new IOException("发现较大的 BIN 文件，请一起选择引导盘、CUE 和全部 BIN。");
            if (!HasCd && Disks.Count + Programs.Count == 0)
                throw new IOException("未找到 PC-88 / PC-98 磁盘或 DOS 启动程序。可以选择游戏的 ZIP 或解压后的文件夹。");
            Disks.Sort((a,b) => StringComparer.OrdinalIgnoreCase.Compare(SortKey(a.Relative), SortKey(b.Relative)));
            Programs = Programs.OrderBy(x => ProgramRank(x.Name)).ThenBy(x => x.Relative.Length).ToList();
        }
        catch { archive?.Dispose(); throw; }
    }
    private static bool IsZip(string file)
    {
        using var input = File.OpenRead(file);
        Span<byte> prefix = stackalloc byte[4];
        return input.Read(prefix) == 4 && prefix[0] == 'P' && prefix[1] == 'K' &&
            ((prefix[2] == 3 && prefix[3] == 4) || (prefix[2] == 5 && prefix[3] == 6));
    }
    private static bool IsNfd(InputFile file)
    {
        using var stream = file.Open();
        Span<byte> start = stackalloc byte[12];
        stream.ReadExactly(start);
        return start.SequenceEqual("T98FDDIMAGE."u8);
    }
    private static int ProgramRank(string name) => name.ToLowerInvariant() switch {
        "start.bat" or "game.bat" or "run.bat" => 0,
        "autoexec.bat" => 1,
        "command.com" or "sys.com" or "mscdex.exe" => 10,
        _ when name.EndsWith(".bat", StringComparison.OrdinalIgnoreCase) => 2,
        _ => 3
    };
    private void Add(InputFile input)
    {
        if (Contents.Count >= MaxEntries) throw new IOException("目录项目过多，请选择单款游戏。");
        string path = input.Relative.Replace('\\', '/');
        while (path.StartsWith("./", StringComparison.Ordinal)) path = path[2..];
        string[] parts = path.Split('/');
        if (parts.Length > 16 || parts.Any(p => p is "" or "." or ".." || p.Contains(':') || p.Contains('\0')))
            throw new InvalidDataException("压缩包或文件夹中含有无效路径。");
        if (parts[0] == "__MACOSX" || parts[^1].StartsWith("._", StringComparison.Ordinal)) return;
        Contents.Add(input with { Relative = path });
    }
    private static string SortKey(string name) => Regex.Replace(name, "[0-9]+", m => m.Value.PadLeft(10, '0'));
    public void Dispose() => archive?.Dispose();

    public Game Import(int level, int preferred, InputFile? program, Game? append, IProgress<string> progress, CancellationToken cancel)
    {
        string stage = Path.Combine(Files.Games, ".part-" + Files.Key());
        Directory.CreateDirectory(stage);
        try
        {
            if (IsBackup)
            {
                if (append != null) throw new IOException("请从管理页还原备份。");
                return Backup.Restore(Contents, stage, level, cancel);
            }
            var disks = new List<Disk>();
            if (HasCd && (append?.Platform ?? Mobile?.Platform ?? preferred)==88)
                throw new IOException("带 CUE/BIN 的光盘游戏请从全部游戏或 PC-98 导入。");
            if (HasCd && Disks.Count==0 && append==null)
                throw new IOException("CD-ROM 需要引导盘。请一起选择系统软盘或启动硬盘，也可以在已有游戏中追加光盘。");
            var cds=CdRom.Prepare(Contents,stage,codepage,progress,cancel);
            if (program != null || (Disks.Count == 0 && cds.Count==0))
            {
                progress.Report("正在准备 FreeDOS 硬盘…");
                disks.Add(DosGame.Build(Contents, program ?? Programs[0], stage, level, cancel));
            }
            else
            {
                int current = 0;
                foreach (var item in Disks)
                {
                    cancel.ThrowIfCancellationRequested();
                    progress.Report($"正在导入 {++current} / {Disks.Count}    {item.Name}");
                    if (item.Length > (4L << 30)) throw new IOException($"{item.Name} 超过 4 GiB。");
                    string raw = Path.Combine(stage, "source" + item.Extension);
                    try
                    {
                        item.CopyTo(raw, cancel);
                        var parts = MediaProbe.Prepare(raw, Mobile?.Name(item) ?? item.Name, stage, level);
                        disks.AddRange(Mobile?.Register(item,parts) ?? parts);
                    }
                    catch (IOException ex) { throw new IOException($"{item.Name}   {ex.Message}", ex); }
                    finally { File.Delete(raw); }
                    if (disks.Count > 512) throw new IOException("单款游戏不能超过 512 张磁盘。");
                }
            }
            cancel.ThrowIfCancellationRequested();
            if (append != null)
            {
                if (append.Disks.Count + disks.Count > 512) throw new IOException("磁盘数量超过限制。");
                if (append.Cds.Count+cds.Count>32) throw new IOException("光盘数量超过限制。");
                var boot=append.Boot;
                if (cds.Count>0 && append.Cds.Count==0 && !append.Manual)
                    boot=boot with { Cd=cds[0].Cue };
                var updated = append with { Disks = [..append.Disks, ..disks], Cds=[..append.Cds,..cds], Boot=boot };
                var moved = new List<string>();
                try
                {
                    foreach (string file in disks.Select(d=>d.File).Concat(cds.SelectMany(d=>d.Members())))
                    {
                        string dest = append.PathFor(file);
                        File.Move(Path.Combine(stage, file), dest);
                        moved.Add(dest);
                    }
                    updated = DiskInventory.Analyze(updated, append.Folder, level, false, cancel);
                    updated.Save();
                    return updated;
                }
                catch { foreach (var file in moved) File.Delete(file); throw; }
            }
            var cover = Contents.Find(x => x.Length <= 16L << 20 &&
                Regex.IsMatch(x.Name, @"(?i)^(cover|folder|front|title)\.(png|jpe?g|bmp)$"));
            string art = cover == null ? "" : "cover" + cover.Extension;
            cover?.CopyTo(Path.Combine(stage, art), cancel);
            int machine = Mobile?.Platform ?? (preferred is 88 or 98 ? preferred : disks.Any(d => d.Hint == 98) ? 98 : 88);
            var game = new Game { Title = Title, Platform = machine, Source = Source, Disks = disks, Cds=cds,
                Boot = Drives.Arrange(disks) with { Cd=cds.FirstOrDefault()?.Cue??"" }, Cover = art };
            if (Mobile!=null) game=Mobile.Apply(game);
            var fonts=GameFonts.Collect(Contents,stage);
            game=game with { Fonts=fonts, Pc88Fonts=Pc88Fonts.Defaults(fonts),
                Machine=game.Machine with { Font=fonts.FirstOrDefault(f=>string.IsNullOrEmpty(f.Pc88Target))?.File??"" } };
            progress.Report("正在识别启动环境和盘位…");
            game = DiskInventory.Analyze(game, stage, level, Mobile==null, cancel, Mobile==null && preferred==0);
            Files.Write(Path.Combine(stage, "game.json"), game);
            Directory.Move(stage, game.Folder);
            return game;
        }
        finally { Files.RemoveStage(Files.Games, stage); }
    }
}
