using System.IO;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

// Analyze guest scripts as text only. They are never handed to a Windows shell.
internal static class DosLaunch
{
    internal const int ScanVersion = 1;
    internal record Plan(Disk Source, string Entry, bool Merge, string? Root = null);
    static readonly Regex Marker = new(@"(?im)^\s*@?IF\s+NOT\s+EXIST\s+([A-Z0-9_~-]{1,8}\.[0-9]{1,3})\s+GOTO\b");
    static readonly Regex Config = new(@"(?im)^\s*(SHELL|DEVICE(?:HIGH)?)\s*=\s*([^\s]+)");
    // A setup script can describe the required disks without being a game
    // launcher. DOS built-ins must never be resolved as external programs.
    static readonly HashSet<string> SetupCommands = [
        "COPY","XCOPY","MD","MKDIR","RD","RMDIR","DEL","ERASE","REN","RENAME","MOVE",
        "FORMAT","SYS","INSTALL","SETUP","INS","INST","IF","FOR","SET","PATH","GOTO","EXIT"
    ];
    private sealed class Script
    {
        public bool Valid = true;
        public HashSet<string> Calls { get; } = [];
        public HashSet<string> Files { get; } = [];
        public HashSet<string> Missing { get; } = [];
    }
    static string Key(string value) => value.Trim().Replace('\\','/').ToUpperInvariant();
    static string Parent(string name) => name[..(name.LastIndexOf('/') + 1)];
    static string Local(string dir,string path)
    {
        path = Key(path).Trim('"');
        if (path.StartsWith("./")) path=path[2..];
        if (path.StartsWith("A:")) path = path[2..];
        if (path.Contains(':') || path.Contains("..") || path.Contains('%')) return "";
        return path.StartsWith('/') ? path.TrimStart('/') : dir + path;
    }

    public static Plan? Resolve(List<(Disk Disk,DosFacts Info)> media)
    {
        var owners = new Dictionary<string,List<Disk>>();
        var files = new HashSet<string>();
        var scripts = new Dictionary<string,string>();
        var programs = new HashSet<string>();
        var markers = new HashSet<string>();
        foreach (var (disk,info) in media)
        {
            foreach (string path in info.Paths)
            {
                if (!owners.TryGetValue(Key(path), out var list)) owners[Key(path)] = list = [];
                list.Add(disk);
            }
            foreach (string file in info.Files) files.Add(Key(file));
            foreach (string exec in info.Programs) programs.Add(Key(exec));
            foreach (var (name,script) in info.Scripts)
            {
                foreach (Match m in Marker.Matches(script)) markers.Add(Key(m.Groups[1].Value));
                if (scripts.TryGetValue(Key(name),out string? previous) && previous != script)
                    throw new IOException("多张盘含不同版本的 " + name + "，请指定启动入口。");
                scripts[Key(name)] = script;
            }
        }
        var missing = markers.Except(owners.Keys).ToArray();
        if (missing.Length != 0) throw new IOException("缺少安装盘或数据文件 · " + string.Join("、",missing));
        if (media.Count == 1 && media[0].Disk.Hard)
        {
            var (disk,info) = media[0];
            if (info.Partitions > 1) throw new IOException("检测到多分区硬盘，已保留原盘，请确认启动环境。");
            foreach (var cfg in info.Configs)
            {
                var lines = Config.Matches(cfg).Cast<Match>().ToArray();
                var shell = lines.FirstOrDefault(m => Key(m.Groups[1].Value) == "SHELL");
                if (shell == null || Key(shell.Groups[2].Value).EndsWith("COMMAND.COM")) continue;
                string entry = Local("",shell.Groups[2].Value);
                var configs = files.Where(p => p == "CONFIG.SYS" || p.EndsWith("/CONFIG.SYS")).ToArray();
                if (configs.Length != 1) throw new IOException("发现多个 CONFIG.SYS，请选择数据盘。");
                string root = Parent(configs[0]);
                if (root != "" && files.Any(f => !f.StartsWith(root))) throw new IOException("多个目录共用启动配置，请确认启动环境。");
                foreach (var line in lines)
                {
                    string item = root + Local("",line.Groups[2].Value);
                    if (!files.Contains(item)) throw new IOException("CONFIG.SYS 缺少依赖 · " + item);
                }
                if (programs.Contains(root + entry)) return new(disk,entry,true,root);
            }
        }

        // Parse each BAT independently. An installer can contain unresolved
        // parameters and helper calls before its first COPY or MKDIR.
        Script Parse(string name)
        {
            var result = new Script();
            if (DiskInventory.Installer(name)) { result.Valid=false; return result; }
            string dir = Parent(name);
            var path = new List<string>();
            foreach (string source in scripts[name].Split('\x1a')[0].Split(['\r','\n'],StringSplitOptions.RemoveEmptyEntries))
            {
                string line = source.Trim().TrimStart('@').Trim().ToUpperInvariant();
                if (line == "" || line.StartsWith(':') || Regex.IsMatch(line,@"^(REM|ECHO[.]?|CLS|PAUSE|GOTO|A:)(\s|$)")) continue;
                if (Marker.IsMatch(line) || Regex.IsMatch(line,@"^IF\s+(NOT\s+)?ERRORLEVEL\s+\d+\s+GOTO\s+")) continue;
                if (line.StartsWith("CD ") || line.StartsWith("CHDIR "))
                {
                    dir = Local(dir,line[(line.IndexOf(' ')+1)..]).TrimEnd('/');
                    if (dir != "") dir += "/";
                    continue;
                }
                if (Regex.IsMatch(line,@"^(SET\s+)?PATH[ =]"))
                {
                    string raw = Regex.Replace(line,@"^(SET\s+)?PATH[ =]+","");
                    var next = new List<string>();
                    foreach (string p in raw.Split(';').Take(32))
                    {
                        if (p == "%PATH%") { next.AddRange(path); continue; }
                        var prefix = p=="." ? dir : Local(dir,p);
                        if (prefix!="" && !prefix.EndsWith('/')) prefix+="/";
                        next.Add(prefix);
                    }
                    path=next.Distinct().Take(32).ToList();
                    continue;
                }
                if (Regex.IsMatch(line,@"^SET\s+[A-Z0-9_]+=[A-Z0-9_. -]*$")) continue;
                if (Regex.IsMatch(line,@"^CALL\s+")) line = line[4..].TrimStart();
                string token = Regex.Split(line,@"\s+")[0];
                if (SetupCommands.Contains(token) || DiskInventory.Installer(token) ||
                    line.IndexOfAny(['<','>','&','|'])>=0 || token.Contains('%'))
                {
                    result.Valid=false;
                    break;
                }
                string? found = (from prefix in new[] { dir }.Concat(path)
                                 from suffix in new[] { "",".COM",".EXE",".BAT" }
                                 let key = Local(prefix,token) + suffix
                                 where programs.Contains(key) select key).FirstOrDefault();
                if (found == null) result.Missing.Add(token);
                else if (found.EndsWith(".BAT")) result.Calls.Add(found);
                else result.Files.Add(found);
            }
            return result;
        }
        var traces = scripts.Keys.ToDictionary(key=>key,Parse);
        var unresolved = traces.Values.Where(t=>t.Valid).SelectMany(t=>t.Missing).ToHashSet();
        var referenced = new HashSet<string>();
        bool Collect(string name,HashSet<string> stack,HashSet<string> deps)
        {
            if (stack.Count>=12 || stack.Contains(name)) return false;
            if (deps.Contains(name)) return true;
            if (!traces.TryGetValue(name,out var trace) || !trace.Valid || trace.Missing.Count!=0) return false;
            stack.Add(name);
            deps.Add(name);
            deps.UnionWith(trace.Files);
            foreach (var callee in trace.Calls)
                if (!Collect(callee,stack,deps)) return false;
            stack.Remove(name);
            return true;
        }
        var choices = new List<Plan>();
        foreach (string name in scripts.Keys)
        {
            HashSet<string> deps = [];
            if (!Collect(name,[],deps) || deps.Any(DiskInventory.Installer) ||
                !deps.Any(p => !p.EndsWith(".BAT") && !DiskInventory.Driver(p))) continue;
            referenced.UnionWith(deps.Where(p=>p!=name && p.EndsWith(".BAT")));
            Disk source = owners[name][0];
            bool merge = (markers.Count != 0 && media.Count > 1) || deps.Any(p => !owners[p].Contains(source));
            choices.Add(new(source,name,merge));
        }
        var auto = choices.Find(p => p.Entry == "AUTOEXEC.BAT");
        if (auto != null) return auto;
        if (unresolved.Count != 0)
            throw new IOException("启动依赖未找到 · " + string.Join("、",unresolved.Take(8)));
        if (programs.Any(DiskInventory.Installer) && choices.Count == 0)
            throw new IOException("发现安装程序，请在磁盘页选择安装到新硬盘。");
        choices.RemoveAll(p => referenced.Contains(p.Entry));
        if (choices.Count == 1 && !scripts.ContainsKey("AUTOEXEC.BAT")) return choices[0];
        if (scripts.Count != 0) throw new IOException("启动脚本存在多个入口或依赖不明确，请手动选择。");
        if (media.Count>1 && owners.Keys.Any(p=>Regex.IsMatch(p,@"^DISK\.[0-9]{1,3}$")) && !owners.ContainsKey("DISK.1"))
            throw new IOException("未找到启动脚本，请检查首盘或手选启动文件。");
        var games = programs.Where(p => !DiskInventory.Driver(p)).ToList();
        return games.Count == 1 && media.Count == 1 ? new(media[0].Disk,games[0],false) : null;
    }
}
