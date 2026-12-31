using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

internal static class MachineOptions
{
    internal static readonly string[] Ratios=["4:3","NATIVE","FILL","INTEGER"];
    internal static readonly string[] Boards=["PC9801-86","PC9801-26K","PC9801-26K + 86","PC9801-118","None","PC9801-14","Mate-X PCM",
        "PC9801-86 + Mate-X PCM(B460)","PC9801-86 + 118(B460)","Speak Board","PC9801-86 + Speak Board",
        "Spark Board","Sound Orchestra","Sound Orchestra-V","Little Orchestra L","Multimedia Orchestra",
        "Sound Blaster 16","PC9801-86 + Sound Blaster 16","Mate-X PCM + Sound Blaster 16","PC9801-118 + Sound Blaster 16",
        "PC9801-86 + Mate-X PCM(B460) + Sound Blaster 16","PC9801-86 + 118(B460) + Sound Blaster 16",
        "AMD-98","WaveStar","Otomi-chanx2","Otomi-chanx2 + 86"];
    private record Option(string Group,string Key,string Label,string Default,string[] Values,int Min=0,int Max=0)
    {
        public bool Accepts(string value)=>Values.Length!=0?Values.Contains(value):
            int.TryParse(value,out int n) && n>=Min && n<=Max;
    }
    static IEnumerable<Option> All(int platform)
    {
        static Option Toggle(string group,string key,string name,bool enabled=false) =>
            new(group,key,name,enabled?"ON":"OFF",["OFF","ON"]);
        static Option Gain(string key,string name,int value,int min=0,int max=128)=>
            new("混音器",key,name,value.ToString(),[],min,max);
        if(platform==98)
        {
            yield return new("机器","np2kai_model","主机型号","PC-9801VX",["PC-9801VX","PC-9801VM","PC-286"]);
            yield return new("机器","np2kai_clk_base","基准频率","2.4576 MHz",["2.4576 MHz","1.9968 MHz"]);
            yield return new("机器","np2kai_cpu_feature","CPU / FPU","Intel 80386",["Intel 80386","Intel i486SX","Intel i486DX","Intel Pentium","Intel MMX Pentium","Intel Pentium II","Intel Pentium III"]);
            yield return Toggle("机器","np2kai_FastMC","快速内存检查",true);
            yield return new("图像","np2kai_gdc","GDC","uPD7220",["uPD7220","uPD72020"]);
            yield return new("图像","np2kai_skipline","扫描线","Full 255 lines",["Full 255 lines","OFF","ON"]);
            yield return Toggle("图像","np2kai_realpal","真实调色板");
            yield return Toggle("图像","np2kai_lcd","单色 LCD");
            yield return Toggle("声音","pc98_sound_bios","声卡 BIOS",true);
            yield return new("声音","np2kai_usefmgen","FM 合成引擎","fmgen",["fmgen","Default"]);
            yield return Toggle("声音","np2kai_118ROM","118 声卡 ROM",true);
            yield return Toggle("声音","np2kai_jast_snd","JastSound PCM");
            yield return Toggle("声音","np2kai_Seek_Snd","软驱寻道音效");
            yield return Gain("np2kai_volume_F","FM",64);
            yield return Gain("np2kai_volume_S","SSG / PSG",28);
            yield return Gain("np2kai_volume_A","ADPCM",64);
            yield return Gain("np2kai_volume_P","PCM",92);
            yield return Gain("np2kai_volume_R","节奏",64);
            yield return Gain("np2kai_Seek_Vol","寻道音量",0);
        }
        else
        {
            yield return new("机器","m88_erambanks","扩展内存组数","0",["0","4","16","32"]);
            yield return new("机器","m88_cpu_ratio","主副 CPU 比例","AUTO",["AUTO","1:1","2:1"]);
            yield return Toggle("机器","m88_sub_always","副 CPU 始终运行",true);
            yield return Toggle("机器","m88_cpu_wait","CPU 等待");
            yield return Toggle("机器","m88_pcg","PCG 字符改写");
            yield return new("机器","m88_dipsw","DIP-SW","1829",[],0,4095);
            yield return new("图像","m88_monitor","显示时序","24K",["24K","15K"]);
            yield return Toggle("图像","m88_fullline","偶数行绘制",true);
            yield return Toggle("图像","m88_digital_palette","数字调色板");
            yield return new("图像","m88_refreshtiming","刷新方式","1",["0","1","2","3"]);
            yield return Gain("m88_fm","FM",0,-40,20);
            yield return Gain("m88_ssg","SSG / PSG",0,-40,20);
            yield return Gain("m88_adpcm","ADPCM",0,-40,20);
            yield return Gain("m88_rhythm","节奏",0,-40,20);
        }
        yield return Gain("midi_volume","MIDI",80,0,100);
    }
    public static string FromMobile(int platform,JsonElement fields)
    {
        if(fields.ValueKind!=JsonValueKind.Object) return "";
        return string.Join("\n",All(platform).Where(x=>fields.TryGetProperty(x.Key,out var v) && x.Accepts(v.ToString()))
            .Select(x=>x.Key+"="+fields.GetProperty(x.Key)));
    }
    public static IEnumerable<string> Resolve(int platform,string values)
    {
        var map=new Dictionary<string,string>();
        foreach (var part in values.Split('\n'))
        {
            int i=part.IndexOf('=');
            if(i>0) map[part[..i]]=part[(i+1)..];
        }
        foreach(var option in All(platform))
        {
            var value=map.GetValueOrDefault(option.Key,option.Default);
            yield return option.Key+"="+(option.Accepts(value)?value:option.Default);
        }
    }
    public static string Edit(Window owner,int platform,string existing)
    {
        var sheet=new Sheet(owner,"高级配置","保留默认值即可启动大多数游戏。点击确定后，在配置页保存更改。",550);
        var values=Resolve(platform,existing).Select(x=>x.Split('=',2)).ToDictionary(parts=>parts[0],parts=>parts[1]);
        string last="";
        foreach(var option in All(platform))
        {
            if(last!=option.Group)
            {
                sheet.Add(Section(option.Group)); last=option.Group;
            }
            var key=option.Key;
            if(option.Values.Length>0)
            {
                var display=option.Values.Select(v=>v switch {"ON"=>"开启","OFF"=>"关闭",_=>v});
                var choose=Kit.Select(display,Array.IndexOf(option.Values,values[key]),230);
                choose.SelectionChanged+=(_,_)=>{ if(choose.SelectedIndex>=0) values[key]=option.Values[choose.SelectedIndex]; };
                sheet.Add(Field(option.Label,"",choose));
            }
            else
            {
                var slider=new Slider { Minimum=option.Min,Maximum=option.Max,Value=int.Parse(values[key]),Width=162,
                    TickFrequency=1,IsSnapToTickEnabled=true,SmallChange=1 };
                var label=Text(values[key],12,"Soft").W(45);
                slider.ValueChanged+=(_,_)=>label.Text=values[key]=((int)slider.Value).ToString();
                sheet.Add(Field(option.Label,"",Row(label,slider)));
            }
        }
        bool reset=false;
        sheet.Add(Button("恢复默认配置",()=>{reset=true;sheet.Close();},"reset").Space(0,15));
        sheet.Accept();
        return sheet.ShowDialog()==true?string.Join("\n",values.Select(kv=>kv.Key+"="+kv.Value)):reset?"":existing;
    }
}
