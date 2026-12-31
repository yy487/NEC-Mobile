using System.IO;
using System.Text;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

internal record MachineGuess(int Platform,int Mode,string Reason)
{
    public static readonly string[] BasicModes=["N88-V2","N88-V1","N88-V1H","N","N80","N80-V2"];
    public string Label => Platform==88 ? $"PC-88 · {BasicModes[Mode]}" : "PC-98";
}

internal static class MachineDetection
{
    public static MachineGuess Scan(Game game)
    {
        var facts=game.Disks.Where(d=>d.Generated=="").Select(d=>(d,DosFacts.Read(game.PathFor(d.File))));
        return Decide(game,facts.ToList());
    }

    public static MachineGuess Decide(Game game,List<(Disk Disk,DosFacts Facts)> rows)
    {
        if(game.Cds.Count!=0) return new(98,0,"检测到引导盘与 CUE/BIN 光盘，使用 PC-98 IDE CD-ROM。");
        if(rows.Count==0) return new(game.Platform,game.Platform==88?Math.Clamp(game.Machine.Mode,0,5):0,"没有可供判断的原盘，沿用现有配置。");
        if(rows.Any(r=>r.Disk.Format is not ("D88" or "88D")))
            return new(98,0,"盘组中包含 PC-98 专用格式或硬盘。");

        var text=string.Join(" ",rows.Select(x=>x.Disk.Name+" "+x.Disk.DiskTitle)
            .Prepend(game.Title)).Normalize(NormalizationForm.FormKC).ToUpperInvariant();
        bool Mark(string regex)=>Regex.IsMatch(text,@"(?<![A-Z0-9])(?:"+regex+@")(?![A-Z0-9])");
        int mode=Mark(@"(?:N88[ -]?(?:BASIC[ -]?)?)?V1[ -]?H")?2:
            Mark(@"N88[ -]?(?:BASIC[ -]?)?V1")?1:
            Mark(@"N80[ -]?(?:BASIC[ -]?)?V2")?5:Mark(@"N80(?:[ -]?BASIC)?")?4:Mark(@"N[ -]?BASIC")?3:0;
        MachineGuess M88(string reason)=>new(88,mode,reason+(mode==0?" 默认使用 N88-V2。":" 使用盘名标注的 BASIC 模式。"));
        if(rows.Any(r=>r.Facts.Reason.StartsWith("N88 FAT8") || r.Disk.DiskTitle=="M88 RawDiskImage"))
            return M88("发现 N88 FAT8 目录或 M88 原盘标记。");
        if(rows.Any(r=>r.Facts.Ready || r.Facts.Programs.Length!=0 || r.Facts.Reason.StartsWith("ELF-DOS")))
            return new(98,0,"检测到 DOS 引导环境或可执行程序。");

        bool label88=Mark(@"PC[ _-]?88(?:01(?:MK(?:II|2)(?:SR|FR|MR)?|SR|FA|FE|FH|MH|MA|MC)?)?|N88[ -]?(?:BASIC|V[12]H?)|M88") || mode!=0;
        bool label98=Mark(@"PC[ _-]?98(?:01|21)?|NP2KAI|N88[ -]?BASIC\(86\)");
        if(label98) return new(98,0,"游戏名或盘内标题标注了 PC-98。");
        if(label88) return M88("游戏名或盘内标题标注了 PC-88 系列。");
        if(game.Fonts.Any(f=>!string.IsNullOrEmpty(f.Pc88Target) && f.Pc88Target!="font.rom"))
            return M88("盘组附带 PC-88 专用字库。");
        if(rows.All(r=>r.Disk.Hint==88)) return M88("根据 D88 的 2D 或 2DD 盘头推测。");
        return new(98,0,"根据 D88 的 2HD 盘头推测。若游戏不兼容，可手动改为 PC-88。");
    }
}
