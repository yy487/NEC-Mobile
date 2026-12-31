using System.Buffers.Binary;
using System.IO;

namespace NEC.Desktop;

internal record GameFont(string File,string Name,string Pc88Target="");

internal static class GameFonts
{
    public static bool LooksLike(InputFile file) => file.Length is >0 and <=16*1024*1024 &&
        (file.Extension==".bmp" || file.Name.Equals("font.rom",StringComparison.OrdinalIgnoreCase));
    public static GameFont Add(InputFile file,string folder)
    {
        if(!LooksLike(file)) throw new IOException("请选择 FONT.ROM 或 2048 × 2048 的单色 BMP 字库。");
        using var input=file.Open();
        byte[] data=new byte[checked((int)file.Length)];
        input.ReadExactly(data);
        string ext=Normalize(data,file.Extension==".rom");
        var font=new GameFont("font-"+Files.Key()+ext,file.Name);
        File.WriteAllBytes(Path.Combine(folder,font.File),data);
        return font;
    }
    private static string Normalize(byte[] data,bool rom)
    {
        if(!data.AsSpan().StartsWith("BM"u8))
        {
            if(!rom || data.Length<0x46800) throw new IOException("字库格式不正确或数据不足。");
            return ".rom";
        }
        if(data.Length<54) throw new IOException("BMP 字库头不完整。");
        int I(int n)=>BinaryPrimitives.ReadInt32LittleEndian(data.AsSpan(n));
        int offset=I(10),dib=I(14);
        if(dib<40 || dib>data.Length-22 || offset<22+dib || offset>data.Length-524288 || I(18)!=2048 ||
            I(22)!=2048 || I(26)!=0x10001 || I(30)!=0)
            throw new IOException("请选择 2048 × 2048、1 位未压缩 BMP 字库。");
        int palette=14+dib;
        int Bright(int i)=>data[i]+data[i+1]+data[i+2];
        int first=Bright(palette),second=Bright(palette+4);
        if(first==second) throw new IOException("BMP 前景和背景无法区分。");
        if(first>second) for(int i=offset;i<offset+524288;++i) data[i]=(byte)~data[i];
        void Set(int pos,int value)=>BinaryPrimitives.WriteInt32LittleEndian(data.AsSpan(pos),value);
        Set(palette,0);Set(palette+4,0xffffff);Set(34,524288);Set(2,data.Length);
        return ".bmp";
    }
    public static List<GameFont> Collect(IEnumerable<InputFile> items,string folder)
    {
        List<GameFont> result=[];
        foreach(var f in items.Where(i=>LooksLike(i) && !Pc88Fonts.Matches(i)).OrderBy(i=>i.Name.ToLowerInvariant() switch {
            "freecg98.bmp"=>0,"font.bmp"=>1,"font.rom"=>2,_=>3 }))
        {
            if(result.Count==8) break;
            try {result.Add(Add(f,folder));}
            catch(IOException) { /* A normal cover bitmap is not a font. */ }
        }
        foreach(var file in items.Where(Pc88Fonts.Matches).Take(16))
            result.Add(Pc88Fonts.Import(file,folder,file.Name.ToLowerInvariant()));
        return result;
    }
    public static void Prepare(Game game,string dir)
    {
        var font=game.Fonts.FirstOrDefault(f=>string.IsNullOrEmpty(f.Pc88Target) && f.File==game.Machine.Font);
        string source=font==null ? Files.Asset("firmware/pc98/font.rom") : game.PathFor(font.File);
        string ext=Path.GetExtension(source).ToLowerInvariant();
        if(ext is not (".rom" or ".bmp") || new FileInfo(source).Length>16<<20) throw new IOException("游戏字库不可用。");
        var data=File.ReadAllBytes(source);
        string type=Normalize(data,ext==".rom");
        string dest=Path.Combine(dir,"font"+type);
        File.WriteAllBytes(dest+".part",data);
        File.Move(dest+".part",dest,true);
        string other=Path.Combine(dir,type==".rom"?"font.bmp":"font.rom");
        if(File.Exists(other)) File.Move(other,other+".inactive",true);
    }
}
