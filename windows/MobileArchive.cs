using System.IO;
using System.Text.Json;

namespace NEC.Desktop;

// Android saves include platform-specific binary structures. Import only
// logical disks and portable metadata. Reconnect references by media name.
internal sealed class MobileArchive
{
    private readonly JsonElement row;
    public int Platform { get; }
    private readonly Dictionary<string,(string Label,string Role,string Generated)> media =
        new(StringComparer.OrdinalIgnoreCase);
    public readonly Dictionary<string,List<Disk>> Mapped = new(StringComparer.OrdinalIgnoreCase);
    static string Str(JsonElement o,string key,string fallback="") =>
        o.ValueKind==JsonValueKind.Object && o.TryGetProperty(key,out var value) && value.ValueKind==JsonValueKind.String
        ? value.GetString()??fallback : fallback;
    static int Num(JsonElement o,string key) =>
        o.TryGetProperty(key,out var value) && value.TryGetInt32(out int number)?number:0;
    private MobileArchive(JsonElement meta)
    {
        Platform = Num(meta,"platform");
        if(Platform is not (88 or 98)) throw new InvalidDataException("备份机型无法识别。");
        row=meta.GetProperty("game").Clone();
        foreach(var image in row.GetProperty("media").EnumerateArray())
        {
            string file=Path.GetFileName(Str(image,"path"));
            if(!MediaProbe.IsDisk(file) || media.ContainsKey(file))
                throw new InvalidDataException("Android 备份中存在重复或无效磁盘。");
            string kind=image.TryGetProperty("generated",out var generated)?Str(generated,"role"):"";
            media[file]=(Str(image,"name",file),Str(image,"role"),kind);
        }
    }

    public static MobileArchive? Open(List<InputFile> files)
    {
        var info=files.Find(f=>f.Relative=="manifest.json" && f.Length is >0 and <=4*1024*1024);
        if(info==null || !files.Any(f=>f.Relative.StartsWith("media/"))) return null;
        try
        {
            using var input=info.Open();
            using var doc=JsonDocument.Parse(input);
            return Str(doc.RootElement,"format")=="NEC-GAME-1"?new MobileArchive(doc.RootElement):null;
        }
        catch(JsonException) {return null;}
    }
    public bool Includes(InputFile input) => input.Relative=="media/"+input.Name && media.ContainsKey(input.Name);
    public string Name(InputFile input) => media[input.Name].Label;
    public List<Disk> Register(InputFile input,List<Disk> result)
    {
        var entry=media[input.Name];
        var disks=result.Select(d=>d with { Role=entry.Role,Generated=entry.Generated }).ToList();
        Mapped.Add(input.Name,disks);
        return disks;
    }
    public Game Apply(Game game)
    {
        if(Mapped.Count!=media.Count) throw new InvalidDataException("备份中缺少磁盘，已停止导入。");
        Disk? Lookup(string key,string? index=null)
        {
            string file=Path.GetFileName(Str(row,key));
            if(file=="") return null;
            int slot=index==null ? 0 : Num(row,index);
            if(!Mapped.TryGetValue(file,out var disks) || slot<0 || slot>=disks.Count) return null;
            return disks[slot];
        }
        var a=Lookup("first","firstIndex");
        var b=Lookup("second","secondIndex");
        var h=Lookup("hardDisk") ?? (a?.Hard==true?a:null);
        if(a?.Hard==true) a=null;
        bool hard=h!=null && (a==null || Str(row,"bootDevice")=="hdd");
        var cds=new List<CdRom>();
        string selected=Str(row,"cd"), cue="";
        if(row.TryGetProperty("cds",out var optical))
        {
            foreach(var member in optical.EnumerateArray())
            {
                string key=Str(member,"cue");
                var disc=game.Cds.Find(c=>c.Name==key);
                if(disc==null || cds.Any(c=>c.Cue==disc.Cue) || Num(member,"tracks")!=disc.Tracks ||
                    Num(member,"parts")!=disc.Parts || member.GetProperty("bytes").GetInt64()!=disc.Bytes)
                    throw new InvalidDataException("Android 备份中的光盘记录不完整。");
                cds.Add(disc with { Name=Str(member,"name",disc.Name) });
                if(selected==key) cue=disc.Cue;
            }
        }
        if(cds.Count!=game.Cds.Count || (selected!="" && cue==""))
            throw new InvalidDataException("Android 备份中缺少指定光盘。");
        var drives=new Drives(a?.File??"",b?.File??"",h?.File??"",hard){Cd=cue};
        bool mapped=(hard || a!=null) && (a==null || a!=b);
        row.TryGetProperty("machineOptions",out var options);
        string board=Str(options, Platform==88?"m88_board":"np2kai_SNDboard");
        if(board.Length>48 || board.Any(char.IsControl)) board="";
        if(!int.TryParse(Str(options,"np2kai_ExMemory"),out int memory) || memory is not (1 or 3 or 7 or 11 or 13 or 16 or 32 or 64 or 120)) memory=7;
        long time=row.TryGetProperty("playTimeMillis",out var millis) && millis.TryGetInt64(out long played) ? Math.Max(0,played/1000):0;
        return game with {
            Title=Str(row,"name",game.Title), Category=Str(row,"category"), Seconds=time,
            Favorite=row.TryGetProperty("favorite",out var favorite) && favorite.ValueKind==JsonValueKind.True,
            Boot=mapped?drives:game.Boot, Cds=cds, Manual=mapped, Pending=!mapped, Platform=Platform,
            Startup=mapped?"沿用 Android 备份的盘位":"未找到完整的原盘位，请在磁盘页确认。",
            Machine=new Machine { Mode=Math.Clamp(Num(row,"mode"),0,Platform==88?5:2), Board=board, Memory=memory,
                Advanced=MachineOptions.FromMobile(Platform,options), Aspect=Str(options,"display_aspect","4:3"),
                Midi=Str(options,"midi_enabled")=="ON", HighClock=Str(options,"m88_clock")=="80",
                Wait=Str(options,"m88_fdd_wait")!="OFF", Beep=Str(options,"m88_beep")!="OFF" }
        };
    }
}
