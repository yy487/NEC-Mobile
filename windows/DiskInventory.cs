using System.IO;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

// The same volume facts as Android's DiskInventory. Generated media and
// user disks never participate in automatic installation or source ranking.
internal static class DiskInventory
{
    private sealed class Item(Disk disk, DosFacts facts)
    {
        public Disk Disk = disk;
        public readonly DosFacts Facts = facts;
        public readonly HashSet<int> Ids = [];
        public int Number = int.MaxValue;
        public bool SaveMarker;
        public string Note = "";
        public string Key => Disk.File;
        public bool Bootable => Facts.Ready || Disk.Role.StartsWith("ELF-DOS");
        public bool Candidate => Disk.Generated.Length == 0 && !Disk.User;
    }

    public static bool Installer(string path) => Regex.IsMatch(path,
        @"(?i)(?:^|/)(?:INSTALL[0-9]*|INST|SETUP|INS|HDINST|HDINSTAL|HDSETUP|HDCOPY)\.(EXE|COM|BAT)$");
    public static bool Driver(string path) => Regex.IsMatch(path,
        @"(?i)(?:^|/)(COMMAND|KERNEL|SYS|FORMAT|UNINST|MOUSE|MOUSE2|MSCDEX|EMM386|HIMEM|FDCONFIG|PMD[A-Z0-9]*|FMP|PPLAY|PLAY|MDRV|MIDI|AVSDRV|NAX|KEYB|SMARTDRV|LOADHIGH|CHDSK|CHKDSK|NECEMM|TIMER|MUSIC|DRV|KEY|FONT|VEM486|GDC|DISKCOPY|ATTRIB|XMS|MMD|DOSKEY)\.(EXE|COM|BAT)$");
    static bool Match(string path, string re) => Regex.IsMatch(path,re,RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    static string Explain(string reason) => reason switch
    {
        "N88 FAT8 directory and three matching tables" => "N88 目录和 FAT8 簇链完整",
        "ELF-DOS IPL and resource directory at 0xA0000" => "ELF-DOS 专用引导和资源目录",
        "D88 has irregular tracks" => "磁道扇区数量不一致",
        "D88 has duplicate sector IDs" => "磁道含重复扇区编号",
        "D88 small or mixed physical sectors" => "小扇区或混合扇区",
        "Matching FAT copies but no nonempty files in inferred directory" => "双 FAT 相符，目录为空，可能按扇区读取",
        "Duplicate DOS directory entry" => "DOS 目录有重复文件名",
        "D88 uses 160 track slots" => "旧版 160 轨表",
        "FDI uses 256-byte physical sectors" => "FDI 256 字节扇区",
        "Raw 2HD without a recognized DOS BPB" => "疑似裸 2HD 镜像",
        _ => "未识别标准 FAT，可能是专用引导或数据盘"
    };

    public static Game Analyze(Game game, string folder, int level, bool reset, CancellationToken cancel, bool autoPlatform=false)
    {
        var rows = new List<Item>();
        var notes = new List<string>();
        var tbs = new List<int>();
        bool mouse = false, himem = false, ems = false, windows = false;
        int emsKb = 0;
        foreach (var disk in game.Disks)
        {
            cancel.ThrowIfCancellationRequested();
            if (disk.Generated is "save" or "boot" or "tools")
            {
                rows.Add(new(disk,new()));
                continue;
            }
            var f = DosFacts.Read(Path.Combine(folder, disk.File));
            var item = new Item(disk,f);
            rows.Add(item);
            string role = disk.Hard ? "硬盘" : "数据盘";
            bool userName = Match(disk.Name, @"(^|[ _.\-(])(USER|SAVE)([ _.-]?DIS[CK])?[ _.-]*\d*[\.)]|用户盘|存档盘|ユーザー");
            if (!f.Supported)
            {
                role = f.Reason switch {
                    "N88 FAT8 directory and three matching tables" => "N88 FAT8 原盘",
                    "ELF-DOS IPL and resource directory at 0xA0000" => "ELF-DOS 引导盘",
                    _ => disk.Hard ? "硬盘" : userName ? "用户盘候选" : "原盘候选"
                };
                item.Note = Explain(f.Reason);
            }
            else
            {
                if (f.Ready) role = "系统盘";
                else if (f.Programs.Any(Installer)) role = "安装盘";
                foreach (string path in f.Paths)
                {
                    var id = Regex.Match(path, @"(?i)(?:^|/)DISKID(\d{1,2})\.DAT$");
                    if (id.Success) item.Ids.Add(int.Parse(id.Groups[1].Value));
                    var no = Regex.Match(path, @"(?i)^DISK\.(\d{1,3})$");
                    if (no.Success && !disk.Hard && !f.Ready)
                    {
                        item.Number = int.Parse(no.Groups[1].Value);
                        role = "数据盘 " + item.Number;
                    }
                    var pack = Regex.Match(path, @"(?i)^TBS(\d{2})\.INS$");
                    if (pack.Success && !disk.Hard)
                    {
                        item.Number = int.Parse(pack.Groups[1].Value);
                        tbs.Add(item.Number);
                        role = "安装盘 " + item.Number;
                    }
                    if (Match(path, @"(^|/)MOUSE\.(COM|SYS|EXE)$")) mouse = true;
                    if (path.Equals("WINDOWS/WIN.COM",StringComparison.OrdinalIgnoreCase)) windows = true;
                }
                if (!f.Ready && !disk.Hard && !role.StartsWith("安装"))
                {
                    if (item.Ids.Count == 1)
                    {
                        item.Number = item.Ids.Single();
                        role = "数据盘 · ID " + item.Number;
                        item.SaveMarker = item.Number == 1 &&
                            f.Paths.All(p => Match(p,@"^DATA(/DISKID1\.DAT|/SAVEDAT[1-6]\.(DAT|GRP))?$")) &&
                            !f.Files.Contains("DATA/DISKID1.DAT",StringComparer.OrdinalIgnoreCase);
                    }
                    if (userName && f.Programs.Length == 0) role = "用户盘候选";
                }
                string cfg = string.Join("\n",f.Configs);
                himem |= Match(cfg,@"HIMEM\.SYS");
                ems |= Match(cfg,"EMM386");
                mouse |= Match(cfg,@"MOUSE\.");
                foreach (Match mem in Regex.Matches(cfg, @"(?i)/EM[:=](\d{1,6})\b"))
                    emsKb = Math.Max(emsKb, int.Parse(mem.Groups[1].Value));
                string kind = f.Boot switch { "ready" => "DOS 系统完整", "missing-dos" => "缺少 DOS 系统", "custom" => "自带引导", _ => "数据卷" };
                item.Note = f.Format + " · " + kind + (f.Inferred ? " · 缺少 BPB，仅作只读诊断" : "") +
                    (f.Programs.Any(Installer) ? " · " + string.Join("、", f.Programs.Where(Installer).Take(3)) : "");
            }
            if (disk.Generated != "") role = disk.Role;
            item.Disk = disk with { Role = role, Programs = f.Programs.Where(p => !Driver(p)).ToArray() };
        }
        if (rows.Any(x => x.Facts.Ready && x.Ids.Contains(0)) && rows.Any(x => x.Number == 2))
            foreach (var item in rows.Where(r => r.SaveMarker))
                item.Disk = item.Disk with { Role = "用户盘" };
        foreach (var row in rows)
            notes.Add($"{row.Disk.Name}  ·  {row.Disk.Role}" + (row.Note == "" ? "" : "  ·  " + row.Note));
        foreach (var cd in game.Cds)
            notes.Add($"{cd.Name}  ·  IDE CD-ROM  ·  {cd.Tracks} 轨  ·  {cd.Parts} 个 BIN  ·  只读");

        var candidates = rows.Where(r => r.Candidate).ToList();
        if(autoPlatform)
        {
            var guess=MachineDetection.Decide(game,rows.Where(r=>r.Disk.Generated=="").Select(r=>(r.Disk,r.Facts)).ToList());
            game=game with {Platform=guess.Platform,Machine=game.Machine with { Mode=guess.Mode },MachineHint=guess.Reason};
        }
        if(game.MachineHint!="") notes.Add(game.MachineHint);
        var matching=game.Fonts.Where(f=>string.IsNullOrEmpty(f.Pc88Target)==(game.Platform==98)).ToArray();
        if(matching.Length>0) notes.Add("已检测到配套字库 · "+string.Join("、",matching.Select(f=>f.Name)));
        var memory = windows || emsKb > 6144 ? 13 : himem || ems || game.Cds.Count>0 || rows.Any(r => r.Disk.Hard || r.Disk.Role.StartsWith("安装")) ? 7 : 3;
        var copy = game with { Disks = rows.Select(r => r.Disk).ToList(), SuggestMouse = mouse };
        if (game.Platform == 98)
        {
            string evidence = windows ? "Windows 程序" : ems ? "EMM386" : himem ? "HIMEM" :
                game.Cds.Count>0 ? "CD-ROM" : memory == 7 ? "硬盘或安装程序" : "软盘兼容配置";
            notes.Add($"建议扩展内存 {memory} MB · {evidence}" + (mouse ? " · 发现鼠标驱动" : ""));
            if (reset && game.LastPlay == null) copy = copy with { Machine = game.Machine with { Memory = memory } };
        }
        if (rows.Count(r => r.Disk.User) > 1) notes.Add(game.Cds.Count>0 ?
            "有多种用户盘，优先选择与系统盘同格式的副本。可在软驱 B 手动切换。" : "有多张用户盘候选，请手动选择。");
        copy = copy with { Diagnosis = string.Join("\n",notes) };
        if (!reset && (game.Manual || (game.LastPlay != null && !game.Pending) || (!game.Pending && game.Disks.Any(d => d.Generated is "installed" or "installer"))))
            return copy;
        if (game.Platform==98) copy=copy with { DosScanVersion=DosLaunch.ScanVersion };

        var ordered = candidates.OrderBy(r => r.Key != game.Boot.A && r.Key != game.Boot.Hdd).ToList();
        var boot = ordered.FirstOrDefault(r => r.Bootable);
        var hd = ordered.FirstOrDefault(r => r.Disk.Hard);
        var floppies = candidates.Where(r => !r.Disk.Hard).OrderBy(r => r.Number).ToList();
        var first = floppies.FirstOrDefault(r => r.Key == game.Boot.A) ?? floppies.FirstOrDefault();
        if (boot is { Disk.Hard:false }) first = boot;
        string second = floppies.FirstOrDefault(r => r != first)?.Key ?? "";
        if (boot is { Disk.Hard:true }) hd = boot;
        var selected = new Drives(first?.Key ?? "", second, hd?.Key ?? "", boot?.Disk.Hard ?? (hd != null && game.Boot.BootHdd));
        Game Result(string hint, bool pending = false) =>
            copy with { Boot = selected, Pending = pending, Startup = hint, Manual = false };
        if (game.Platform == 88)
        {
            selected = selected with { Hdd = "", BootHdd = false };
            bool invalid = first == null || floppies.Any(r => r.Disk.Format is not ("D88" or "88D"));
            return Result(invalid ? "请选择 PC-88 的 D88 软盘，或改用 PC-98。" : "PC-88 原盘启动", invalid);
        }
        if (game.Cds.Count>0)
        {
            // A CD driver lives on the supplied boot volume. Never substitute
            // an unrelated generated DOS disk or boot a save-only volume.
            bool User(Item r) => !r.Disk.Hard && !r.Bootable && (r.Disk.User ||
                Match(r.Disk.Name,@"(^|[ _.\-(])(USER|SAVE)([ _.-]?DIS[CK])?[ _.-]*\d*[\.)]|用户盘|存档盘|ユーザー"));
            var original=rows.Where(r=>r.Disk.Generated=="" && !User(r)).ToList();
            // A user-created disk may be the *only* complete boot volume.
            // Prefer the DOS + CD stack over names such as SYSTEM or BOOT.
            static bool HasDriver(Item r) => r.Facts.Files.Any(f=>Match(f,@"(^|/)(MSCDEX\.EXE|SHSUCDX\.COM|NECCD\.SYS)$")) ||
                r.Facts.Scripts.Values.Any(s=>Match(s,@"\b(MSCDEX|SHSUCDX)\b"));
            var complete=original.Where(r=>r.Bootable).OrderByDescending(HasDriver)
                .ThenByDescending(r=>r.Facts.Boot=="ready").ThenByDescending(r=>r.Disk.Format=="FDI").ToList();
            var unknown=original.Where(r=>r.Facts.Boot!="missing-dos" && !r.Facts.Supported).ToList();
            var system=complete.FirstOrDefault() ?? unknown.FirstOrDefault(r=>!r.Disk.Hard &&
                Match(Path.GetFileNameWithoutExtension(r.Disk.Name),@"(^|[ ._()\[\]-])(s|system|boot)([ ._()\[\]-]|$)|系统|系統|启动|起動|システム"))
                ?? (unknown.Count==1 ? unknown[0] : null);
            var cd=game.Cds.FirstOrDefault(d=>d.Cue==game.Boot.Cd)??game.Cds[0];
            selected=selected with { Cd=cd.Cue };
            if (system==null) return Result("已识别光盘，请手动选择带 CD-ROM 驱动的引导盘。",true);
            var user=rows.Where(r=>r.Disk.Generated=="" && User(r) &&
                    !Path.GetFileNameWithoutExtension(r.Disk.Name).Equals(Path.GetFileNameWithoutExtension(system.Disk.Name),StringComparison.OrdinalIgnoreCase))
                .OrderByDescending(r=>r.Disk.Format==system.Disk.Format)
                .ThenByDescending(r=>r.Disk.Format=="FDI").FirstOrDefault();
            selected=system.Disk.Hard ? new(user?.Key??"","",system.Key,true){ Cd=cd.Cue } :
                new(system.Key,user?.Key??""){ Cd=cd.Cue };
            return Result($"引导盘 {system.Disk.Name}  +  CD-ROM {cd.Name} · {cd.Tracks} 轨"+
                (user==null?"":"  +  "+user.Disk.Name));
        }
        if (candidates.Count == 0)
        {
            var generated = rows.Find(r => r.Disk.Generated is "installed" or "installer");
            if (generated != null)
            {
                selected = new("", "", generated.Key, true);
                return Result("FreeDOS(98) · " + generated.Disk.Name);
            }
            return Result("请指定启动盘，用户盘已留出。",true);
        }
        if (boot != null) return Result("自带启动环境 · " + boot.Disk.Name);
        if (tbs.Count != 0)
        {
            var missing = Enumerable.Range(1,10).Except(tbs).Select(i => $"TBS{i:00}.INS").ToArray();
            if (missing.Length != 0) return Result("缺少安装盘 · " + string.Join("、",missing),true);
            if (tbs.Distinct().Count() != tbs.Count) return Result("安装盘号重复，请检查 TBS 盘组。",true);
            var set=candidates.OrderBy(r=>r.Number).ToList();
            if (set.Count!=10 || tbs.Count!=10 || !set.Select(r=>r.Number).SequenceEqual(Enumerable.Range(1,10)) ||
                !set[0].Facts.Programs.Contains("INSTALL.EXE",StringComparer.OrdinalIgnoreCase) ||
                !set[9].Facts.Programs.Contains("INSTALL2.EXE",StringComparer.OrdinalIgnoreCase))
                return Result("TBS 盘组含有其他镜像或缺少安装程序，请检查安装盘。",true);
            try
            {
                var disk=copy.Disks.Find(d=>d.Generated=="installed" && d.Plan=="TBS/TBS.EXE");
                if(disk==null)
                {
                    disk=DosGame.Rebuild(folder,level,set.Select(r=>(r.Disk,r.Facts)).ToList(),"TBS/TBS.EXE",cancel,tbs:true);
                    copy.Disks.Add(disk);
                }
                selected=new("","",disk.File,true);
                return Result("已按盘号准备独立游戏硬盘 · TBS/TBS.EXE");
            }
            catch(Exception e) when (e is IOException or InvalidDataException or ArgumentException)
            { return Result(e.Message+"，可手动安装到新硬盘。",true); }
        }
        if (ordered.Any(r => r.Facts.Inferred)) return Result("数据盘缺少 BPB，请确认现有盘位。",true);
        if (ordered.All(r => !r.Facts.Supported)) return Result("原盘启动 · 可在磁盘页调整盘位");

        var all = candidates.Where(r => r.Facts.Supported).Select(r => (r.Disk,r.Facts)).ToList();
        try
        {
            var plan = DosLaunch.Resolve(all);
            if (plan == null) return Result("未找到唯一的 DOS 启动程序，请确认盘位或手选入口。", true);
            if (candidates.Any(r => !r.Facts.Supported))
                return Result("有无法识别的磁盘，已保留盘组，请确认启动盘。",true);
            var source = plan.Source;
            bool rebuild = plan.Merge || source.Hard;
            var generated = copy.Disks.Find(d => rebuild
                ? d.Generated == "installed" && d.Plan == plan.Entry
                : d.Generated == "boot" && d.Plan == source.File + "/" + plan.Entry);
            if (generated == null)
            {
                generated = rebuild ? DosGame.Rebuild(folder,level,all,plan.Entry,cancel,plan.Root) :
                    DosGame.Startup(folder,level,source,plan.Entry,false,cancel);
                copy.Disks.Add(generated);
            }
            selected = rebuild ? new("", "", generated.File, true) : new(generated.File,source.File);
            return Result((rebuild ? "已准备独立游戏硬盘 · " : "FreeDOS(98) 启动盘 · ") + plan.Entry);
        }
        catch (Exception e) when (e is IOException or InvalidDataException or ArgumentException)
        { return Result(e.Message,true); }
    }
}
