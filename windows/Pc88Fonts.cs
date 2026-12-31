using System.IO;

namespace NEC.Desktop;

// M88 reads the two 128 KiB Kanji banks separately. Without FONT.ROM,
// CRTC obtains its text glyphs at offset 0x1000 in KANJI1.ROM.
internal static class Pc88Fonts
{
    public static readonly Dictionary<string,int> Slots = new(StringComparer.OrdinalIgnoreCase) {
        ["kanji1.rom"]=0x20000, ["kanji2.rom"]=0x20000,
        ["font.rom"]=0x800, ["font80sr.rom"]=0x2000
    };
    public static bool Matches(InputFile file) => Slots.TryGetValue(file.Name,out int size) && file.Length==size;
    public static Dictionary<string,string> Defaults(IEnumerable<GameFont> fonts) =>
        fonts.Where(f=>!string.IsNullOrEmpty(f.Pc88Target))
            .GroupBy(f=>f.Pc88Target).Where(g=>g.Count()==1).ToDictionary(g=>g.Key,g=>g.First().File);
    public static GameFont Import(InputFile input,string folder,string target)
    {
        if(!Slots.TryGetValue(target,out int size)) throw new IOException("不支持的 PC-88 字库类型。");
        if(input.Length!=size)
            throw new IOException($"{target} 需要 {size/1024} KiB 的 PC-88 字库。请检查文件大小和机型。");
        var font=new GameFont("font-"+Files.Key()+".rom",input.Name,target);
        string path=Path.Combine(folder,font.File);
        try { input.CopyTo(path+".part",CancellationToken.None); File.Move(path+".part",path); }
        finally { File.Delete(path+".part"); }
        return font;
    }

    public static void Prepare(Game game)
    {
        // Only update runtime copies for slots managed by this game. A loaded
        // ROM is never the import source and is never shared with PC-98.
        foreach (var (slot,size) in Slots)
        {
            string selected=game.Pc88Fonts.GetValueOrDefault(slot,"");
            bool bundled=slot.StartsWith("kanji",StringComparison.Ordinal);
            string? source=bundled?Files.Asset("firmware/pc88/"+slot):null;
            if(selected!="")
            {
                var candidate=game.Fonts.Find(f=>f.Pc88Target==slot && f.File==selected);
                if(candidate==null) throw new IOException($"找不到 {slot} 的配置，请在「配置」中重新选择字库。");
                source=game.PathFor(candidate.File);
            }
            string dest=game.PathFor(slot);
            string marker=dest+".managed";
            if(source==null)
            {
                if(File.Exists(marker))
                {
                    File.Delete(dest);
                    File.Delete(marker);
                }
                continue;
            }
            if(!File.Exists(source) || new FileInfo(source).Length!=size)
                throw new IOException($"{slot} 缺失或大小不符，请重新选择 PC-88 字库。");
            if(selected=="" && !File.Exists(marker) && File.Exists(dest) && new FileInfo(dest).Length==size)
                continue;
            if(!File.Exists(marker) && File.Exists(dest) && !File.Exists(dest+".original"))
                File.Copy(dest,dest+".original");
            string temp=dest+"."+Files.Key()+".part";
            try
            {
                File.Copy(source,temp);
                File.Move(temp,dest,true);
                File.WriteAllText(marker,selected);
            }
            finally { File.Delete(temp); }
        }
    }
}
