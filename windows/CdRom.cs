using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

// CD tracks are immutable companions, never candidates for FDD/HDD, DOS
// rebuild, media conversion or write-back. Only private ASCII names reach NP2.
internal sealed record CdRom(string Cue,string Name,int Parts,int Tracks,long Bytes)
{
    [DllImport("nec_media.dll",CharSet=CharSet.Unicode,ExactSpelling=true,CallingConvention=CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    static extern int nec_cd_info_v1(string path);

    public IEnumerable<string> Members()
    {
        if (Cue==null || !Regex.IsMatch(Cue,@"\Acd[0-9a-f]{12}\.cue\z") ||
            Parts is <1 or >99 || Tracks is <1 or >99 || Bytes<=0)
            throw new InvalidDataException("光盘记录无效。");
        yield return Cue;
        for(int i=1;i<=Parts;i++) yield return Cue[..14]+"-"+i+".bin";
    }

    public void Validate(string folder)
    {
        long size=0;
        foreach(string name in Members())
        {
            var file=new FileInfo(Path.Combine(folder,name));
            if(!file.Exists || file.LinkTarget!=null) throw new IOException("光盘文件缺失，请补齐 CUE 和所有 BIN。");
            if(name!=Cue) size+=file.Length;
        }
        if(size!=Bytes || Inspect(folder,Cue)!=Tracks) throw new IOException("光盘轨道与记录不符，请检查 CUE 和 BIN。");
    }

    static int Inspect(string folder,string cue) => nec_cd_info_v1(Path.Combine(folder,cue)) switch {
        int n when n is >0 and <=99 => n,
        -1 => throw new IOException("光盘数据无法读取，请补齐 CUE 引用的 BIN。"),
        -2 => throw new IOException("光盘轨道格式不支持，请使用 BINARY 的 MODE1/2048、MODE1/2352、MODE2/2352 或 AUDIO。"),
        _ => throw new IOException("CUE 的轨号、INDEX、PREGAP 或 BIN 长度无效，需要首轨为数据轨。")
    };

    static string Read(InputFile input,int codepage)
    {
        if(input.Length is <=0 or >65536) throw new IOException("CUE 为空或超过 64 KiB。");
        using var stream=input.Open();
        byte[] bytes=new byte[(int)input.Length];
        stream.ReadExactly(bytes);
        try { return new UTF8Encoding(false,true).GetString(bytes).TrimStart('\ufeff'); }
        catch(DecoderFallbackException) { return Encoding.GetEncoding(codepage).GetString(bytes); }
    }

    public static List<CdRom> Prepare(List<InputFile> inputs,string stage,int codepage,
        IProgress<string> progress,CancellationToken cancel)
    {
        List<CdRom> result=[];
        long total=0;
        foreach(var input in inputs.Where(i=>i.Extension==".cue").OrderBy(i=>i.Relative,StringComparer.OrdinalIgnoreCase))
        {
            if(result.Count>=32) throw new IOException("单款游戏最多保留 32 张光盘。");
            string id="cd"+Files.Key()[..12];
            string folder=input.Relative[..(input.Relative.LastIndexOf('/')+1)];
            var sheet=new StringBuilder();
            List<InputFile> parts=[];
            using var reader=new StringReader(Read(input,codepage));
            while(reader.ReadLine() is string raw)
            {
                string line=raw.Trim();
                if(line=="") continue;
                string op=line.Split([' ','\t'],2)[0].ToUpperInvariant();
                if(op is "REM" or "TITLE" or "PERFORMER" or "CATALOG" or "ISRC" or "FLAGS" or "SONGWRITER" or "CDTEXTFILE") continue;
                if(op=="FILE")
                {
                    var match=Regex.Match(line,@"(?i)^FILE\s+(?:""([^""]+)""|([^""]+?))\s+BINARY$");
                    if(!match.Success || parts.Count>=99) throw new IOException("CUE 仅支持 BINARY 格式，最多 99 个 BIN。");
                    string name=(match.Groups[1].Success?match.Groups[1].Value:match.Groups[2].Value).Replace('\\','/');
                    while(name.StartsWith("./",StringComparison.Ordinal)) name=name[2..];
                    if(!name.EndsWith(".bin",StringComparison.OrdinalIgnoreCase) || name.Contains(':') ||
                       name.Any(char.IsControl) || name.Split('/').Any(s=>s is "" or "." or ".."))
                        throw new IOException("CUE 中的 BIN 路径无效。请使用同目录或子目录中的相对文件名。");
                    var matches=inputs.Where(i=>i.Relative.Equals(folder+name,StringComparison.OrdinalIgnoreCase)).Take(2).ToArray();
                    if(matches.Length!=1) throw new IOException($"{input.Name} 引用的 {name} 缺失或有重名，请一起导入。");
                    var bin=matches[0];
                    if(bin.Length<=0 || bin.Length> (1L<<30) || (total+=bin.Length) > (8L<<30) || parts.Contains(bin))
                        throw new IOException("光盘数据为空、重复或超过容量限制。");
                    parts.Add(bin);
                    sheet.AppendLine($"FILE \"{id}-{parts.Count}.bin\" BINARY");
                }
                else if(op is "TRACK" or "INDEX" or "PREGAP") sheet.AppendLine(line.ToUpperInvariant());
                else throw new IOException("不支持的 CUE 指令 · "+op);
            }
            if(parts.Count==0) throw new IOException("CUE 缺少 FILE 引用。");
            for(int i=0;i<parts.Count;i++)
            {
                progress.Report($"正在导入光盘 · {input.Name}    {i+1}/{parts.Count}");
                parts[i].CopyTo(Path.Combine(stage,$"{id}-{i+1}.bin"),cancel);
            }
            string cue=id+".cue";
            File.WriteAllText(Path.Combine(stage,cue),sheet.ToString(),Encoding.ASCII);
            result.Add(new(cue,input.Name,parts.Count,Inspect(stage,cue),parts.Sum(x=>x.Length)));
        }
        return result;
    }
}
