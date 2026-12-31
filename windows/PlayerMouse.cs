using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace NEC.Desktop;

// Capture only while the game has focus. Cursor visibility stays local to
// the image. Neither ShowCursor nor a desktop-wide ClipCursor is needed.
internal sealed class PlayerMouse
{
    readonly Image screen;
    readonly FrameworkElement area;
    readonly Session session;
    readonly Action<double,double> pan;
    readonly Action<string> notice;
    readonly DispatcherTimer idle=new(){ Interval=TimeSpan.FromSeconds(1.6) };
    Point? drag, last;
    Vector fraction;
    int buttons;
    bool enabled, idleHidden;
    public bool Smart { get; private set; }
    public bool Captured { get; private set; }
    public int Speed { get; set; }
    public event Action? Changed;
    bool Active => enabled && session.Ready && session.MouseEnabled;
    public bool ClickToCapture => Active && Smart && session.MouseActive;

    public PlayerMouse(Image screen,FrameworkElement area,Session session,Preferences options,
        Action<double,double> pan,Action<string> notice)
    {
        this.screen=screen;
        this.area=area;
        this.session=session;
        this.pan=pan;
        this.notice=notice;
        Smart=options.HidePointer;
        Speed=Math.Clamp(options.MouseSpeed,0,2);
        idle.Tick+=(_,_)=>{
            idle.Stop();
            if(!Active || !Smart || Captured || screen.IsMouseCaptured || !screen.IsMouseOver) return;
            idleHidden=true;
            Cursor();
        };
        screen.MouseEnter+=(_,_)=>Wake();
        screen.MouseLeave+=(_,_)=>{ if(!screen.IsMouseCaptured) Reset(); };
        screen.MouseMove+=Move;
        screen.MouseDown+=Button;
        screen.MouseUp+=Button;
        screen.LostMouseCapture+=(_,_)=>Reset();
        screen.Unloaded+=(_,_)=>Release();
    }

    public void Update(bool playing)
    {
        enabled=playing;
        if(!Active) Release();
        else if(!Captured) Wake();
    }
    public void SetSmart(bool smart)
    {
        Smart=smart;
        Release();
        Wake();
    }
    void Cursor()
    {
        var cursor=Captured || idleHidden ? Cursors.None : drag!=null ? Cursors.SizeAll : null;
        if(screen.Cursor==cursor) return;
        screen.Cursor=cursor;
        if(screen.IsMouseOver || screen.IsMouseCaptured) Mouse.UpdateCursor();
    }
    void Wake()
    {
        idle.Stop();
        idleHidden=false;
        Cursor();
        if(Active && Smart && !screen.IsMouseCaptured && screen.IsMouseOver)
            idle.Start();
    }
    public void Rebase()
    {
        last=null;
        fraction=default;
    }
    void Reset()
    {
        bool wasCaptured=Captured;
        Captured=idleHidden=false;
        idle.Stop();
        if(buttons!=0) session.Mouse(0,0,0);
        buttons=0;
        drag=null;
        Rebase();
        Cursor();
        if(wasCaptured) Changed?.Invoke();
    }
    public void Release()
    {
        if(screen.IsMouseCaptured) screen.ReleaseMouseCapture();
        else Reset();
    }
    public void Toggle()
    {
        if(Captured) { Release(); return; }
        if(!Active)
        {
            notice(session.MouseEnabled ? "请先关闭面板并继续游戏" : "请先在游戏的机器设置中启用鼠标");
            return;
        }
        if(drag!=null || buttons!=0) return;
        screen.Focus();
        if(!screen.CaptureMouse()) { notice("暂时无法捕获鼠标");return; }
        Captured=true;
        Rebase();
        Wake();
        RelativeMove();
        if(Captured) Changed?.Invoke();
    }

    [StructLayout(LayoutKind.Sequential)]
    struct Pixel { public int X,Y; }
    [DllImport("user32.dll")] static extern bool GetCursorPos(out Pixel point);
    [DllImport("user32.dll")] static extern bool SetCursorPos(int x,int y);
    [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();

    void RelativeMove()
    {
        // Read the live physical position, not a queued WPF coordinate from
        // before a recenter. PointFromScreen accounts for DPI, pan and zoom.
        if(!screen.IsMouseCaptured || PresentationSource.FromVisual(screen) is not HwndSource source ||
            !GetCursorPos(out var p)) { Release();return; }
        var actual=new Point(p.X,p.Y);
        var point=screen.PointFromScreen(actual);
        SendDelta(point);
        var local=area.PointFromScreen(actual);
        if(Inside(area,local) && Inside(screen,point)) return;
        // Recenter only near a visible edge. No cursor clipping is left
        // behind if the emulator stalls, crashes or loses the foreground.
        if(source.Handle!=GetForegroundWindow()) { Release();return; }
        var center=area.PointToScreen(new Point(area.ActualWidth/2,area.ActualHeight/2));
        int x=(int)Math.Round(center.X),y=(int)Math.Round(center.Y);
        if(!SetCursorPos(x,y)) { Release();return; }
        last=screen.PointFromScreen(new Point(x,y));
    }
    static bool Inside(FrameworkElement view,Point point) =>
        point.X>view.ActualWidth*.1 && point.X<view.ActualWidth*.9 &&
        point.Y>view.ActualHeight*.1 && point.Y<view.ActualHeight*.9;
    void SendDelta(Point point)
    {
        if(last is Point previous && screen.Source is BitmapSource frame && screen.ActualWidth>0 && screen.ActualHeight>0)
        {
            double speed=Speed switch { 0=>.6,2=>1.6,_=>1 };
            fraction.X+=(point.X-previous.X)*frame.Width/screen.ActualWidth*speed;
            fraction.Y+=(point.Y-previous.Y)*frame.Height/screen.ActualHeight*speed;
            int dx=(int)fraction.X,dy=(int)fraction.Y;
            fraction.X-=dx;
            fraction.Y-=dy;
            if(dx!=0 || dy!=0) session.Mouse(dx,dy,buttons);
        }
        last=point;
    }
    void Move(object sender,MouseEventArgs e)
    {
        if(drag is Point origin)
        {
            var here=e.GetPosition(area);
            pan(here.X-origin.X,here.Y-origin.Y);
            drag=here;
            return;
        }
        if(!Active) return;
        if(Captured) { RelativeMove();return; }
        Wake();
        if(!Smart || buttons!=0) SendDelta(e.GetPosition(screen));
    }
    void Button(object sender,MouseButtonEventArgs e)
    {
        bool down=e.ButtonState==MouseButtonState.Pressed;
        if(drag!=null)
        {
            if(!down && e.ChangedButton==MouseButton.Left) Release();
            e.Handled=true;
            return;
        }
        if(down) screen.Focus();
        // Panning the view stays available when paused for inspection.
        if(down && e.ChangedButton==MouseButton.Left && buttons==0 &&
            Keyboard.Modifiers.HasFlag(ModifierKeys.Control) && screen.RenderTransform.Value.M11>1)
        {
            Release();
            if(screen.CaptureMouse()) { drag=e.GetPosition(area); Cursor(); }
            e.Handled=true;
            return;
        }
        if(!Active) return;
        e.Handled=true;
        if(e.ChangedButton==MouseButton.Middle) { if(down) Toggle();return; }
        int mask=e.ChangedButton switch { MouseButton.Left=>1, MouseButton.Right=>2, _=>0 };
        if(mask==0) return;
        // A click that acquires capture must not also select an item in-game.
        if(down && !Captured && ClickToCapture && buttons==0 && e.StylusDevice==null) { Toggle();return; }
        if(!down && (buttons&mask)==0) return;
        if(down && !screen.IsMouseCaptured && !screen.CaptureMouse()) return;
        Wake();
        buttons=down ? buttons|mask : buttons&~mask;
        session.Mouse(0,0,buttons);
        if(buttons==0 && !Captured) Release();
    }
}
