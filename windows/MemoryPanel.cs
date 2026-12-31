using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

// Only the current core's advertised guest RAM is available here.
internal sealed class MemoryPanel(Window owner,Session session)
{
    sealed record Region(long Id,long Size,long Base,string Name);
    sealed record Hit(long Region,long Size,long Offset,int Type,long? Value,bool Locked);
    sealed record Result(long Epoch,bool Searched,long Count,int Page,int Mask,int Region,bool Undo,
        int Locks,Region[] Regions,Hit[] Hits,string? Error);
    readonly Sheet sheet=new(owner,"游戏内存","当前游戏已暂停。先搜索数值，回到游戏改变数值后，再次筛选。重新启动或读档会清除搜索和锁定。",685);
    static readonly string[] formats=["8 位","16 位","32 位","有符号 8 位","有符号 16 位","有符号 32 位","BCD 8 位","BCD 16 位","BCD 32 位","大端 BCD 16 位","大端 BCD 32 位"];
    readonly StackPanel panel=Stack();
    readonly TextBlock info=Text("正在读取…",13,"Soft",false,true);
    readonly StackPanel results=Stack();
    readonly ComboBox region=Kit.Select([],0,255);
    readonly ComboBox format=Kit.Select(formats.Prepend("常用整数"),0,170);
    readonly ComboBox condition=Kit.Select(["等于","未知初始值","增加","减少","发生变化","保持不变","大于","小于","介于两值之间","增加指定值","减少指定值"],0,170);
    readonly TextBox number=new(){ Text="0",Width=135 };
    readonly TextBox upper=new(){ Text="100",Width=135,Visibility=Visibility.Hidden };
    Result? state;
    bool busy;
    public void Open()
    {
        panel.Children.Add(Row(region,format.Space(8),Button("清空搜索",()=>Request(2,state?.Epoch??0),"reset","Outline").Space(8)));
        condition.SelectionChanged+=(_,_)=>upper.Visibility=condition.SelectedIndex==8?Visibility.Visible:Visibility.Hidden;
        panel.Children.Add(Row(condition,number.Space(8),upper.Space(8),Button("搜索",Search,"search","Strong").Space(10)).Space(0,12));
        panel.Children.Add(Line(info,Row(Button("撤销修改",()=>Request(5,state?.Epoch??0),"undo"),
            Button("解锁全部",()=>Request(7)))).Space(0,12,0,6));
        panel.Children.Add(results);
        sheet.Add(panel);
        sheet.Accept("返回游戏",null);
        sheet.Loaded+=(_,_)=>Request(0,0);
        sheet.ShowDialog();
    }
    void Search()
    {
        if (state==null || region.SelectedIndex<0) return;
        int rule=condition.SelectedIndex;
        long target=0,high=0;
        if ((rule is not (1 or 2 or 3 or 4 or 5) && !long.TryParse(number.Text,out target)) ||
            (rule==8 && !long.TryParse(upper.Text,out high)))
        {info.Text="请填写整数。";return;}
        int mask=format.SelectedIndex==0?7:1<<(format.SelectedIndex-1);
        Request(1,state.Epoch,rule,mask,state.Regions[region.SelectedIndex].Id,target,high);
    }
    async void Request(int action,params long[] args)
    {
        if(busy) return;
        busy=true;panel.IsEnabled=false;
        try
        {
            var json=await session.Memory(action,args);
            var result=JsonSerializer.Deserialize<Result>(json,new JsonSerializerOptions{ PropertyNameCaseInsensitive=true });
            if(result==null || result.Error!=null) {info.Text=result?.Error??"无法显示搜索结果。";return;}
            state=result;
            if(region.Items.Count==0)
                region.ItemsSource=result.Regions.Select(r=>r.Name+"   "+Files.Size(r.Size)).ToArray();
            region.SelectedIndex=Math.Max(0,Array.FindIndex(result.Regions,r=>r.Id==result.Region));
            region.IsEnabled=format.IsEnabled=!result.Searched;
            if(result.Searched) format.SelectedIndex=result.Mask==7?0:1+(int)Math.Log2(result.Mask);
            info.Text=$"找到 {result.Count} 项    ·    锁定 {result.Locks} 项";
            results.Children.Clear();
            if(result.Count>50)
            {
                int page=result.Page;
                var previous=Tool("back","上一页",()=>Request(0,page-1)); previous.IsEnabled=page>0;
                var next=Tool("forward","下一页",()=>Request(0,page+1)); next.IsEnabled=(page+1)*50<result.Count;
                results.Children.Add(Row(previous,Text($"第 {page+1} / {(result.Count+49)/50} 页",12),next));
            }
            foreach(var item in result.Hits)
            {
                var field=new TextBox {Text=item.Value?.ToString()??"",Width=136,Padding=new Thickness(8,5,8,5)};
                void Apply(int verb)
                {
                    if(!long.TryParse(field.Text,out long value)) {info.Text="请先输入整数。";return;}
                    long[] parameters=[result.Epoch,item.Region,item.Size,item.Offset,item.Type,value];
                    if(verb==4) parameters=[..parameters,item.Locked?0:1];
                    Request(verb,parameters);
                }
                long address=result.Regions.First(r=>r.Id==item.Region).Base+item.Offset;
                var cmd=Row(field,Button("修改",()=>Apply(3)).Space(5),
                    Button(item.Locked?"解锁":"锁定",()=>Apply(4),null,item.Locked?"Strong":"Outline").Space(4));
                results.Children.Add(Line(Text($"0x{address:X6}    ·    {formats[item.Type]}",13,"Soft"),cmd).Space(0,4,0,4));
            }
        }
        catch(Exception e) {info.Text=e.Message;}
        finally {panel.IsEnabled=true;busy=false;}
    }
}
