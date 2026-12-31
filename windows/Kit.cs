using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Shell;

namespace NEC.Desktop;

internal static class Kit
{
    // Consistent 24-unit strokes. Icons inherit their button's foreground.
    static readonly Dictionary<string,string> Shapes = new()
    {
        ["library"]="M4 4V20 M9 4V20 M14 5L20 19 M13 6L17 4 22 18 18 20Z",
        ["play"]="M7 4L20 12 7 20Z",
        ["pause"]="M8 5V19 M16 5V19",
        ["stop"]="M5 5H19V19H5Z",
        ["clock"]="M21 12A9 9 0 1 1 12 3A9 9 0 0 1 21 12 M12 7V12L15 14",
        ["folder"]="M3 6Q3 4 5 4H10L12 7H19Q21 7 21 9V18Q21 20 19 20H5Q3 20 3 18Z M3 10H21",
        ["gear"]="M9 4L10 2H14L15 5 18 6 21 6 22 10 20 12 21 15 22 17 19 20 16 19 14 22H10L9 19 6 18 3 18 2 14 4 12 3 9 2 7 5 4 8 5Z M15.5 12A3.5 3.5 0 1 1 8.5 12A3.5 3.5 0 1 1 15.5 12",
        ["star"]="M12 2.8L14.9 8.7 21.5 9.7 16.7 14.3 17.9 21 12 17.8 6.1 21 7.3 14.3 2.5 9.7 9.1 8.7Z",
        ["pc"]="M5 4H19Q21 4 21 6V15Q21 17 19 17H5Q3 17 3 15V6Q3 4 5 4Z M12 17V21 M8 21H16",
        ["mouse"]="M5 9A7 7 0 0 1 19 9V15A7 7 0 0 1 5 15Z M12 2V9 M5 10H19",
        ["disk"]="M5 3H16L21 8V19Q21 21 19 21H5Q3 21 3 19V5Q3 3 5 3Z M7 3V9H16V3 M7 21V14H17V21 M13 5V7",
        ["hard"]="M3 13L6 5H18L21 13V19H3Z M3 13H21 M6 16H7 M10 16H11",
        ["panel"]="M5 4H19Q21 4 21 6V18Q21 20 19 20H5Q3 20 3 18V6Q3 4 5 4Z M9 4V20",
        ["back"]="M14 5L7 12 14 19",
        ["forward"]="M10 5L17 12 10 19",
        ["plus"]="M12 4V20 M4 12H20",
        ["search"]="M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10 M15 15L21 21",
        ["grid"]="M4 4H10V10H4Z M14 4H20V10H14Z M4 14H10V20H4Z M14 14H20V20H14Z",
        ["list"]="M4 6H5 M9 6H20 M4 12H5 M9 12H20 M4 18H5 M9 18H20",
        ["sort"]="M3 7H15 M3 12H12 M3 17H9 M18 4V20 M14 16L18 20 22 16",
        ["min"]="M5 12H19", ["max"]="M5 5H19V19H5Z", ["restore"]="M5 8H16V19H5Z M8 8V5H19V16H16",
        ["close"]="M5 5L19 19 M19 5L5 19",
        ["check"]="M4 12L10 18 20 6",
        ["swap"]="M3 7H20L16 3 M21 17H4L8 21",
        ["reset"]="M4 11A8 8 0 1 1 6 18 M4 5V11H10",
        ["undo"]="M9 5L3 11 9 17 M4 11H14Q21 11 21 19",
        ["rewind"]="M12 12L21 5V19Z M3 12L12 5V19Z",
        ["camera"]="M8 6L10 3H14L16 6H19Q21 6 21 8V18Q21 20 19 20H5Q3 20 3 18V8Q3 6 5 6Z M16 13A4 4 0 1 1 8 13A4 4 0 1 1 16 13",
        ["expand"]="M4 9V4H9 M15 4H20V9 M20 15V20H15 M9 20H4V15",
        ["exit"]="M9 3H4V21H9 M10 12H21 M16 7L21 12 16 17",
        ["audio"]="M4 9H8L14 4V20L8 15H4Z M17 9Q20 12 17 15 M20 6Q25 12 20 18",
        ["mute"]="M3 9H7L13 4V20L7 15H3Z M17 9L22 15 M22 9L17 15",
        ["keyboard"]="M3 5H21V19H3Z M6 9H7 M10 9H11 M14 9H15 M18 9H18.2 M6 12H7 M10 12H11 M14 12H15 M18 12H18.2 M8 15H16",
        ["info"]="M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12 M12 11V17 M12 7V7.5",
        ["export"]="M12 15V3 M7 8L12 3 17 8 M4 13V20H20V13",
        ["import"]="M12 3V15 M7 10L12 15 17 10 M4 13V20H20V13",
        ["album"]="M5 4H19Q21 4 21 6V18Q21 20 19 20H5Q3 20 3 18V6Q3 4 5 4Z M3 16L9 10 14 15 17 12 21 16 M15 8H15.2",
        ["archive"]="M3 4H21V9H3Z M5 9V20H19V9 M10 13H14",
        ["trash"]="M3 6H21 M9 6V3H15V6 M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6 M10 10V17 M14 10V17",
        ["tune"]="M3 7H8 M12 7H21 M3 17H13 M17 17H21 M8 5H12V9H8Z M13 15H17V19H13Z",
        ["up"]="M5 15L12 8 19 15", ["down"]="M5 9L12 16 19 9",
        ["pen"]="M4 16L16 4 20 8 8 20 3 21Z M13 7L17 11",
        ["bolt"]="M13 2L4 14H11L10 22 20 10H13Z",
        ["tag"]="M3 4H12L21 13 13 21 3 11Z M8 8H8.5",
        ["chip"]="M6 6H18V18H6Z M9 3V6 M15 3V6 M9 18V21 M15 18V21 M3 9H6 M3 15H6 M18 9H21 M18 15H21 M10 10H14V14H10Z",
        ["eject"]="M4 15L12 4 20 15Z M4 19H20"
    };
    static readonly Dictionary<string,Geometry> Cache = [];
    internal static Brush Brush(string name) => (Brush)Application.Current.FindResource(name);
    internal static T Space<T>(this T item,double left=0,double top=0,double right=0,double bottom=0) where T : FrameworkElement
    { item.Margin=new Thickness(left,top,right,bottom); return item; }
    internal static T W<T>(this T item,double width) where T : FrameworkElement
    { item.Width=width; return item; }
    internal static TextBlock Text(string text,double size=14,string? color="Ink",bool bold=false,bool wrap=false)
    {
        var t=new TextBlock { Text=text, FontSize=size, FontWeight=bold?FontWeights.SemiBold:FontWeights.Normal,
            VerticalAlignment=VerticalAlignment.Center, TextTrimming=wrap?TextTrimming.None:TextTrimming.CharacterEllipsis,
            TextWrapping=wrap?TextWrapping.Wrap:TextWrapping.NoWrap };
        if(color!=null) t.SetResourceReference(TextBlock.ForegroundProperty,color);
        return t;
    }
    internal static Viewbox Icon(string key, double size=18,string? color=null,bool filled=false)
    {
        if(!Cache.TryGetValue(key,out var shape))
        {
            shape = Geometry.Parse(Shapes[key]); shape.Freeze(); Cache.Add(key,shape);
        }
        var path = new Path { Data=shape, StrokeThickness=1.7, StrokeLineJoin=PenLineJoin.Round,
            StrokeStartLineCap=PenLineCap.Round, StrokeEndLineCap=PenLineCap.Round };
        if(color==null)
        {
            path.SetBinding(Shape.StrokeProperty,new System.Windows.Data.Binding {
                RelativeSource=System.Windows.Data.RelativeSource.Self,
                Path=new PropertyPath(System.Windows.Documents.TextElement.ForegroundProperty) });
        }
        else path.SetResourceReference(Shape.StrokeProperty,color);
        if(filled) path.SetBinding(Shape.FillProperty,new System.Windows.Data.Binding("Stroke"){Source=path});
        return new Viewbox { Width=size,Height=size,Child=new Canvas { Width=24,Height=24,Children={path} },
            VerticalAlignment=VerticalAlignment.Center };
    }
    internal static StackPanel Stack(params UIElement?[] children)
    {
        var s=new StackPanel();
        foreach(var child in children) if(child!=null) s.Children.Add(child);
        return s;
    }
    internal static StackPanel Row(params UIElement?[] children)
    {
        var s=Stack(children); s.Orientation=Orientation.Horizontal; s.VerticalAlignment=VerticalAlignment.Center;
        return s;
    }
    internal static DockPanel Line(UIElement fill,UIElement? right=null,UIElement? left=null)
    {
        var panel=new DockPanel { VerticalAlignment=VerticalAlignment.Center };
        if (right!=null) { DockPanel.SetDock(right,Dock.Right); panel.Children.Add(right); }
        if (left!=null) { DockPanel.SetDock(left,Dock.Left); panel.Children.Add(left); }
        panel.Children.Add(fill); return panel;
    }
    internal static Border Surface(UIElement child,string bg="Canvas",int pad=16,int radius=13,bool edge=true)
    {
        var b=new Border { CornerRadius=new CornerRadius(radius), Padding=new Thickness(pad), Child=child,
            BorderThickness=new Thickness(edge?1:0) };
        b.SetResourceReference(Border.BackgroundProperty,bg);
        b.SetResourceReference(Border.BorderBrushProperty,"Line");
        return b;
    }
    internal static Button Click(UIElement child,Action action,string? style=null,string? tip=null)
    {
        var b=new Button { Content=child, ToolTip=tip };
        Motion.Hover(b);
        if(style!=null) b.SetResourceReference(FrameworkElement.StyleProperty,style);
        if(tip!=null) AutomationProperties.SetName(b,tip);
        b.Click+=(_,e)=>{ e.Handled=true; action(); }; return b;
    }
    internal static Button Button(string label,Action action,string? icon=null,string? style=null)
    {
        var result=Click(icon==null?Text(label,13,null):Row(Icon(icon,16).Space(0,0,7),Text(label,13,null)),action,style);
        AutomationProperties.SetName(result,label);
        return result;
    }
    internal static Button Tool(string icon,string tip, Action action, bool active=false, double size=18)
    {
        var result=Click(Icon(icon,size,null,active && icon=="star"),action,null,tip);
        result.Width=34; result.Height=34; result.Padding=new Thickness(0);
        if(active) result.SetResourceReference(Control.BackgroundProperty,"Active");
        return result;
    }
    internal static TextBlock Section(string text) => Text(text,16,"Ink",true).Space(0,22,0,12);
    internal static Border Rule() => new() { Height=1,Background=Brush("Line"),Margin=new Thickness(0,12,0,12) };
    internal static Border Badge(string text, bool warning=false) =>
        Surface(Text(text,12,warning?"Amber":"Accent",true).Space(8,4,8,4),warning?"Warn":"Tint",0,7,false);
    internal static ComboBox Select(IEnumerable<string> entries,int index=0,double width=215)
    {
        var combo = new ComboBox { ItemsSource=entries.ToArray(), Width=width, FontSize=13, SelectedIndex=index,
            VerticalAlignment=VerticalAlignment.Center };
        if (combo.SelectedIndex < 0 && combo.Items.Count>0) combo.SelectedIndex=0;
        return combo;
    }
    internal static CheckBox Switch(bool on) => new() { IsChecked=on,VerticalAlignment=VerticalAlignment.Center };
    internal static DockPanel Field(string title,string hint,FrameworkElement control)
    {
        control.Margin=new Thickness(14,0,0,0);
        return Line(Stack(Text(title,14,"Ink",true),hint==""?null:Text(hint,12,"Soft",false,true).Space(0,4)),
            control).Space(0,8,0,8);
    }
    internal static ScrollViewer Scroll(UIElement child) => new() { Content=child, VerticalScrollBarVisibility=ScrollBarVisibility.Auto,
        HorizontalScrollBarVisibility=ScrollBarVisibility.Disabled, PanningMode=PanningMode.VerticalOnly };
    internal static void Chrome(Window w,double height)
    {
        w.WindowStyle=WindowStyle.None;
        WindowChrome.SetWindowChrome(w,new WindowChrome { CaptionHeight=height,CornerRadius=new CornerRadius(0),
            GlassFrameThickness=new Thickness(0),ResizeBorderThickness=new Thickness(6),UseAeroCaptionButtons=false });
        w.StateChanged-=WindowPadding;
        w.StateChanged+=WindowPadding;
    }
    static void WindowPadding(object? sender,EventArgs args)
    {
        if(sender is Window w) w.Padding=new Thickness(w.WindowState==WindowState.Maximized?7:0);
    }
    internal static StackPanel SystemButtons(Window w)
    {
        var min=Tool("min","最小化",()=>w.WindowState=WindowState.Minimized,false,16);
        var max=Tool("max","最大化",()=>w.WindowState=w.WindowState==WindowState.Maximized?WindowState.Normal:WindowState.Maximized,false,16);
        var close=Tool("close","关闭",w.Close,false,16);
        foreach (var button in new[]{ min,max,close }) { button.Width=39; button.Height=31; }
        close.MouseEnter+=(_,_)=>{ close.Background=System.Windows.Media.Brushes.Firebrick; close.Foreground=System.Windows.Media.Brushes.White; };
        close.MouseLeave+=(_,_)=>{ close.ClearValue(Control.BackgroundProperty); close.ClearValue(Control.ForegroundProperty); };
        w.StateChanged+=(_,_)=>{
            max.Content=Icon(w.WindowState==WindowState.Maximized?"restore":"max",16);
            max.ToolTip=w.WindowState==WindowState.Maximized?"还原":"最大化";
        };
        var buttons=Row(min,max,close);
        WindowChrome.SetIsHitTestVisibleInChrome(buttons,true); return buttons;
    }
}
