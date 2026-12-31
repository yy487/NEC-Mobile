using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shell;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

// A single visual language for choices, editing and one-off confirmations.
internal sealed class Sheet : Window
{
    readonly StackPanel body=Stack();
    readonly StackPanel actions=Row();
    public Sheet(Window owner,string title,string explanation="",double width=474)
    {
        Owner=owner; Title=title; Width=width; SizeToContent=SizeToContent.Height;
        MaxHeight=Math.Max(380,Math.Min(owner.ActualHeight-45,SystemParameters.WorkArea.Height-60));
        ResizeMode=ResizeMode.NoResize;
        WindowStartupLocation=WindowStartupLocation.CenterOwner;
        WindowStyle=WindowStyle.None;
        ShowInTaskbar=false;
        FontFamily=owner.FontFamily;
        FontSize=14;
        UseLayoutRounding=true;
        SetResourceReference(BackgroundProperty,"Canvas");
        SetResourceReference(ForegroundProperty,"Ink");
        WindowChrome.SetWindowChrome(this,new WindowChrome { CaptionHeight=56,ResizeBorderThickness=new Thickness(0),
            GlassFrameThickness=new Thickness(0), UseAeroCaptionButtons=false });
        var dismiss=Tool("close","关闭",Close);
        WindowChrome.SetIsHitTestVisibleInChrome(dismiss,true);
        var head=Line(Text(title,18,"Ink",true),dismiss).Space(0,0,0,10);
        DockPanel.SetDock(head,Dock.Top);
        if (explanation!="") body.Children.Add(Text(explanation,13,"Soft",false,true).Space(0,0,0,14));
        actions.HorizontalAlignment=HorizontalAlignment.Right;
        actions.Space(0,18);
        DockPanel.SetDock(actions,Dock.Bottom);
        Content=Surface(new DockPanel { Children={ head,actions,Scroll(body) } },"Canvas",22,12);
        Loaded+=(_,_)=>Motion.Enter(body,0,7);
        PreviewKeyDown+=(_,e)=>{ if(e.Key==Key.Escape) { e.Handled=true; Close(); } };
    }
    public T Add<T>(T element) where T:FrameworkElement { body.Children.Add(element); return element; }
    public void Accept(string name="确定",string? cancel="取消")
    {
        if(cancel!=null) actions.Children.Add(Button(cancel,Close).Space(0,0,8));
        var accept=Button(name,()=>DialogResult=true,null,"Strong");
        accept.IsDefault=true; actions.Children.Add(accept);
    }
    public static bool Confirm(Window owner,string title,string detail,string positive)
    {
        var sheet=new Sheet(owner,title,detail);
        sheet.Accept(positive);
        return sheet.ShowDialog()==true;
    }
    public static void Explain(Window owner,string title,string detail)
    {
        var sheet=new Sheet(owner,title,detail,502);
        sheet.Accept("知道了",null); sheet.ShowDialog();
    }
    public static int Choice(Window owner,string title,string info,IReadOnlyList<string> labels,int selected=0)
    {
        var sheet=new Sheet(owner,title,info,512);
        int answer=-1;
        for(int i=0;i<labels.Count;i++)
        {
            int choice=i;
            var b=Click(Line(Text(labels[i],14,"Ink",false,true),
                choice==selected?Icon("check",16,"Accent").Space(12):null),()=>{answer=choice;sheet.Close();});
            b.HorizontalContentAlignment=HorizontalAlignment.Stretch;
            b.Padding=new Thickness(12,10,12,10);
            if(choice==selected) b.SetResourceReference(BackgroundProperty,"Tint");
            sheet.Add(b.Space(0,1));
        }
        sheet.ShowDialog();
        return answer;
    }
}
