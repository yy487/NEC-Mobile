using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

// A separate player pane. While observing, at most one emulation-thread
// snapshot is in flight. Closing the pane stops the observer, even on errors.
internal sealed class DebugPanel
{
    readonly Session session;
    readonly Action<string> notify;
    readonly ComboBox section;
    readonly TextBlock hint=Text("",12,"Soft",false,true);
    readonly TextBlock detail=Text("",12,"Ink",false,true);
    readonly TextBox address=new(){Text="0000",MaxLength=17,ToolTip="十六进制地址，可加区域编号，例如 1:4000"};
    readonly FrameworkElement memory;
    readonly Button step,toggle;
    readonly CheckBox errors=new(){Content="只看 DOS 错误",VerticalAlignment=VerticalAlignment.Center};
    readonly DispatcherTimer timer=new(){Interval=TimeSpan.FromMilliseconds(500)};
    bool live,busy,stopped;
    string[] pages=["","","",""];
    uint location;
    int bank=-1;
    public DebugPanel(Session session,StackPanel root,Action resume,Action<string> notify)
    {
        this.session=session;
        this.notify=notify;
        step=Button("单帧",()=>Request(true,false),"play","Outline");
        toggle=Button("继续观察",resume,null,"Strong");
        root.Children.Add(Line(toggle,Row(step,Button("刷新",Refresh).Space(5),Button("复制报告",Copy)).Space(6)));
        var names=new[]{"机器与寄存器","内存 · 只读","会话事件","DOS 文件访问"};
        section=Kit.Select(names.Take(session.Platform==98?4:3),0,198);
        root.Children.Add(Line(section,Button("清空记录",()=>Request(false,true))).Space(0,12));
        memory=Line(address,Button("查看",Jump,"search","Outline").Space(6));
        address.KeyDown+=(_,e)=>{ if(e.Key==Key.Enter){Jump();e.Handled=true;} };
        root.Children.Add(memory.Space(0,10));
        root.Children.Add(errors.Space(0,10));
        root.Children.Add(hint.Space(0,10,0,10));
        detail.FontFamily=new FontFamily("Cascadia Mono, Consolas, Microsoft YaHei UI");
        detail.LineHeight=19;
        root.Children.Add(Surface(detail,"Canvas",11,9));
        root.Children.Add(Text("只在本次会话保留。复制报告包含盘名和 DOS 路径，不含内存数据。",12,"Soft",false,true).Space(0,12));
        section.SelectionChanged+=(_,_)=>Render();
        errors.Click+=(_,_)=>Render();
        timer.Tick+=(_,_)=>Refresh();
        Render();
    }
    public void Stop() { stopped=true; timer.Stop(); }
    public void SetLive(bool running)
    {
        live=running;
        toggle.Content=live?"暂停观察":"继续观察";
        step.IsEnabled=!live && !busy;
        if(live) timer.Start(); else timer.Stop();
        Refresh();
    }
    void Jump()
    {
        var parts=address.Text.Trim().Split(':');
        int region=-1;
        if(parts.Length>2 || (parts.Length==2 && (!int.TryParse(parts[0],NumberStyles.HexNumber,null,out region) || region<0)) ||
            !uint.TryParse(parts[^1],NumberStyles.HexNumber,null,out var addr))
        { notify("请填写十六进制地址，例如 0040 或 1:4000。"); return; }
        location=addr;
        bank=region;
        Refresh();
    }
    public void Refresh() => Request(false,false);
    async void Request(bool advance,bool clear)
    {
        if(stopped || busy) return;
        busy=true;
        step.IsEnabled=false;
        try
        {
            var next=await session.Inspect(advance,clear,location,bank);
            if(stopped) return;
            pages=next;
            Render();
        }
        catch(Exception ex) { if(!stopped) hint.Text=ex.Message; }
        finally { busy=false; step.IsEnabled=!live; }
    }
    void Render()
    {
        int index=section.SelectedIndex;
        if(index<0) return;
        memory.Visibility=index==1?Visibility.Visible:Visibility.Collapsed;
        errors.Visibility=index==3?Visibility.Visible:Visibility.Collapsed;
        hint.Text=(live?"实时观察 · 每 0.5 秒刷新":"已暂停 · 可单帧推进")+"   "+(index switch {
            1=>"十六进制地址或 区域:地址，最多 128 字节。",
            2=>"按帧号倒序，最多 96 条。",
            3=>"实模式 / VM86 · 2 缺文件，3 缺路径，5 拒绝访问。游戏检查空存档时也会返回 2。",
            _=>"Ctrl+Shift+D 切换面板"
        });
        string value=pages[index];
        if(index==3 && errors.IsChecked==true)
            value=string.Join("\n",value.Split('\n').Where(s=>s.Contains("[DOS ")));
        detail.Text=string.IsNullOrWhiteSpace(value)?"暂无记录":value.TrimEnd();
    }
    void Copy()
    {
        if(pages[0]=="") return;
        try
        {
            Clipboard.SetText("NEC Mobile · Windows\n"+pages[0]+"\n\n"+pages[2]+"\n"+pages[3]);
            notify("调试报告已复制");
        }
        catch { notify("剪贴板暂不可用。"); }
    }
}
