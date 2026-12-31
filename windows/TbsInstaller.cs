using System.Buffers.Binary;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;

namespace NEC.Desktop;

// The Android installer's bounded TBS record reader and 4096-byte LZSS
// dictionary. Output is only ever written into a newly staged guest HDI.
internal static class TbsInstaller
{
    private static void Require(bool ok,string text)
    {
        if (!ok) throw new InvalidDataException("TBS 安装盘 · "+text);
    }
    private static byte[] Expand(ReadOnlySpan<byte> input,int size)
    {
        if (input.Length==size) return input.ToArray();
        byte[] output=new byte[size];
        if(input.Length==0) { Array.Fill(output,(byte)255); return output; }
        var ring=new byte[4096];
        for (int i=0;i<256;i++)
        {
            Array.Fill(ring,(byte)i,i*13,13);
            ring[0xd00+i]=(byte)i;
            ring[0xe00+i]=(byte)(255-i);
        }
        Array.Fill(ring,(byte)' ',0xf80,0xfee-0xf80);
        int at=0,written=0,cursor=0xfee;
        while(written<size)
        {
            Require(at<input.Length,"压缩数据截断");
            int flags=input[at++];
            for(int bit=0;bit<8 && written<size;bit++)
            {
                bool literal=(flags & (1<<bit))!=0;
                Require(input.Length-at>=(literal?1:2),"字典条目截断");
                int lo=input[at++],hi=literal?0:input[at++];
                int count=literal?1:(hi&15)+3, source=lo|((hi&0xf0)<<4);
                Require(count<=size-written,"长度超出文件");
                for(int n=0;n<count;n++)
                {
                    int position=(source+n)&4095;
                    Require(literal || position<0xfee+written,"无效的字典引用");
                    output[written++]=ring[cursor]=literal?(byte)lo:ring[position];
                    cursor=(cursor+1)&4095;
                }
            }
        }
        Require(at==input.Length,"压缩条目尾部有未知数据");
        return output;
    }
    public static IEnumerable<InputFile> Unpack(Dictionary<string,InputFile> packages)
    {
        Dictionary<string,byte[]> members=new(StringComparer.OrdinalIgnoreCase);
        int budget=28<<20;
        for(int i=1;i<=10;i++)
        {
            string name=$"TBS{i:00}.INS";
            if(!packages.TryGetValue(name,out var file) || file.Length>2<<20)
                throw new InvalidDataException("安装盘缺失或文件过大 · "+name);
            using var source=file.Open();
            byte[] data=new byte[(int)file.Length];
            source.ReadExactly(data);
            List<string> dirs=[];
            bool ended=false;
            HashSet<string> seen=[];
            for(int at=0,rows=0;at<data.Length;)
            {
                Require(++rows<=512 && data.Length-at>=25,"条目头无效");
                var bytes=data.AsSpan(at,25);
                string part=Encoding.ASCII.GetString(bytes[..12]).Split('\0')[0];
                int attr=bytes[12],size=BinaryPrimitives.ReadInt32LittleEndian(bytes[17..]),
                    stored=BinaryPrimitives.ReadInt32LittleEndian(bytes[21..]);
                at+=25;
                Require(size>=0 && size<=budget && stored>=0 && stored<=data.Length-at,"条目大小越界");
                if(attr==8)
                {
                    Require(part=="************" && dirs.Count==0 && size==0 && stored==0 && at==data.Length,"结束标记无效");
                    ended=true; break;
                }
                if(attr==16 && part=="..")
                {
                    Require(size==0 && stored==0 && dirs.Count>0,"目录越界");
                    dirs.RemoveAt(dirs.Count-1); continue;
                }
                Require(Regex.IsMatch(part,@"^[A-Z0-9_$-]{1,8}(\.[A-Z0-9_$-]{1,3})?$"),"DOS 文件名无效");
                string path="TBS/"+string.Join("/",dirs.Append(part));
                if(attr==16)
                {
                    Require(dirs.Count<8 && size==0 && stored==0 && !members.ContainsKey(path),"目录记录无效");
                    dirs.Add(part);continue;
                }
                Require(attr is 0 or 32 && seen.Add(path),"重复或不支持的文件项");
                budget-=size;
                members[path]=Expand(data.AsSpan(at,stored),size);
                at+=stored;
            }
            Require(ended,name+" 没有结束标记");
        }
        Require(members.TryGetValue("TBS/TBS.EXE",out var exe) && exe.Length>64 && exe[0]=='M' && exe[1]=='Z',"主程序缺失");
        // Use the same small PC-98 DOS shell as TbsInstaller.java to leave
        // at least 560 KiB of conventional memory available to the game.
        members["CONFIG.SYS"]=Encoding.ASCII.GetBytes("BUFFERS=5\r\nFILES=10\r\nSHELL=A:\\TBSBOOT.COM\r\n");
        byte[] shell=new byte[94];
        Convert.FromHexString("BC0004BB4000B44ACD21BA4001B43BCD218CD8A35401A35801A35C01BB5001BA4501B8004BCD21B400CD18EBFA").CopyTo(shell,0);
        Encoding.ASCII.GetBytes("\\TBS\0TBS.EXE\0").CopyTo(shell,64);
        Convert.FromHexString("0000800000005C0000006C000000").CopyTo(shell,80);
        members["TBSBOOT.COM"]=shell;
        return members.Select(kv=>new InputFile(kv.Key,kv.Value.Length,()=>new MemoryStream(kv.Value,false)));
    }
}
