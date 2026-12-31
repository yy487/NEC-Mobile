using System.ComponentModel;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

internal sealed class PlayerWindow : Window
{
    readonly Game game;
    readonly Preferences options;
    readonly Session session;
    readonly DockPanel layout=new();
    readonly Image screen=new(){ Stretch=Stretch.Uniform,Focusable=true };
    readonly Border inspector;
    readonly StackPanel tools=Stack();
    readonly TextBlock status=Text("正在准备…",12,"Soft");
    readonly TextBlock message=Text("",13,null,false,true);
    readonly Border toast;
    readonly DispatcherTimer hideMessage=new(){Interval=TimeSpan.FromSeconds(3.5)};
    readonly Button pause, sound;
    readonly HashSet<Key> hotkeys=[];
    readonly Grid area=new(){Background=Brushes.Black, ClipToBounds=true};
    readonly ScaleTransform zoom=new();
    readonly TranslateTransform pan=new();
    readonly PlayerMouse mouse;
    readonly Button mouseTool;
    readonly Border fullTools;
    WriteableBitmap? bitmap;
    int volume;
    int crtMode;
    ComboBox? crtPicker;
    bool stopping,closed,manualPause,inactive,full;
    bool mouseActive;
    const string CaptureHint="已捕获鼠标   ·   中键或 Ctrl+H 释放";
    string pane="";
    bool debugLive;
    DebugPanel? debugPanel;
    bool Held => inactive || pane is "进度" or "换盘" || (pane=="Debug" ? !debugLive : manualPause);
    WindowState beforeFull;
    UIElement top=null!,bottom=null!;
    public PlayerWindow(Game game,Preferences options,int slot)
    {
        App.ApplyTheme("dark");
        this.game=game; this.options=options; volume=options.Volume;
        session=new Session(game,options,slot);
        mouse=new PlayerMouse(screen,area,session,options,PanBy,ShowNote);
        Title=game.Title+" · NEC Mobile"; Width=1110; Height=787; MinWidth=800; MinHeight=495;
        WindowStartupLocation=WindowStartupLocation.CenterScreen;
        FontFamily=new FontFamily("Segoe UI Variable Text, Segoe UI, Microsoft YaHei UI");
        FontSize=14; Background=Brush("Canvas"); Foreground=Brush("Ink"); UseLayoutRounding=true;
        Chrome(this,50);
        pause=Tool("pause","暂停  Ctrl+P",TogglePause);
        sound=Tool(volume==0?"mute":"audio","静音  Ctrl+M",ToggleMute);
        mouseTool=Tool("mouse","捕获或释放鼠标  中键 / Ctrl+H",mouse.Toggle);
        top=Line(Text(game.Title,15,"Ink",true),SystemButtons(this),Icon("pc",19,"Soft").Space(18,0,12)).Space(0,0,8);
        var title=new Border{ Child=top as UIElement, Height=50 };
        top=title;
        layout.Children.Add(top); DockPanel.SetDock(top,Dock.Top);
        var actions=Row(pause,
            Tool("reset","重启并保留重启前进度",Restart),Tool("disk","快速存档  Ctrl+S",()=>session.Save(States.Quick)),
            Tool("undo","读取快存  Ctrl+L",()=>session.Load(States.Quick)),
            Tool("camera","截图  Ctrl+Shift+S",session.Screenshot),sound,mouseTool,
            Tool("expand","全屏  F11",Fullscreen));
        var menus=Row(Button("换盘",()=>Pane("换盘"),"swap"),Button("进度",()=>Pane("进度"),"clock"),
            Button("控制",()=>Pane("控制"),"tune"),Button("Debug",()=>Pane("Debug"),"chip"),
            Tool("exit","保存会话并退出",Close).Space(5));
        bottom=Line(status.Space(12,0,12),menus,actions).Space(12,8,12,8);
        DockPanel.SetDock(bottom,Dock.Bottom);
        layout.Children.Add(bottom);
        inspector=Surface(Scroll(tools),"Sidebar",14,0,false);
        inspector.Width=0; inspector.Visibility=Visibility.Collapsed;
        inspector.ClipToBounds=true;
        DockPanel.SetDock(inspector,Dock.Right); layout.Children.Add(inspector);
        screen.RenderTransformOrigin=new Point(.5,.5);
        screen.RenderTransform=new TransformGroup { Children={zoom,pan} };
        crtMode=Math.Clamp(options.CrtMode,0,2);
        UpdateScaling();
        area.Children.Add(screen);
        fullTools=Surface(Row(Tool("pause","暂停或继续",TogglePause),Tool("swap","换盘",()=>Pane("换盘")),
            Tool("clock","进度",()=>Pane("进度")),Tool("tune","控制",()=>Pane("控制")),
            Tool("chip","Debug · Ctrl+Shift+D",()=>Pane("Debug")),Tool("restore","退出全屏",Fullscreen)),
            "Canvas",4,12);
        fullTools.HorizontalAlignment=HorizontalAlignment.Center;
        fullTools.VerticalAlignment=VerticalAlignment.Top;
        fullTools.Visibility=Visibility.Collapsed;
        area.Children.Add(fullTools.Space(0,8));
        message.Foreground=Brushes.White;
        toast=new Border { Child=message, Background=new SolidColorBrush(Color.FromArgb(220,44,45,48)),
            CornerRadius=new CornerRadius(10),Padding=new Thickness(15,10,15,10),MaxWidth=510,
            HorizontalAlignment=HorizontalAlignment.Center,VerticalAlignment=VerticalAlignment.Bottom,
            IsHitTestVisible=false,Visibility=Visibility.Collapsed,Margin=new Thickness(18) };
        area.Children.Add(toast); layout.Children.Add(area);
        mouse.Changed+=()=>{
            if(mouse.Captured)
            {
                fullTools.Visibility=Visibility.Collapsed;
                if(full) ShowNote(CaptureHint);
            }
            else if(message.Text==CaptureHint)
            {
                hideMessage.Stop();
                toast.Visibility=Visibility.Collapsed;
            }
            mouseTool.Content=Icon("mouse",18,mouse.Captured?"Accent":null);
            Status();
        };
        area.MouseMove+=(_,e)=>{
            if(full) fullTools.Visibility=!screen.IsMouseCaptured && e.GetPosition(area).Y<69?Visibility.Visible:Visibility.Collapsed;
        };
        Content=layout;
        hideMessage.Tick+=(_,_)=>{hideMessage.Stop();toast.Visibility=Visibility.Collapsed;};
        session.Notice+=s=>Dispatcher.BeginInvoke(()=>ShowNote(s));
        session.Updated+=()=>Dispatcher.BeginInvoke(()=>{ RefreshPane(); UpdatePointer(); });
        session.Closed+=reason=>Dispatcher.BeginInvoke(()=>{
            closed=true;
            debugPanel?.Stop();
            UpdatePointer();
            CompositionTarget.Rendering-=Render;
            if(reason!=null) Sheet.Explain(this,"会话提示",reason);
            Close();
        });
        Loaded+=(_,_)=>{
            CompositionTarget.Rendering+=Render;
            screen.Focus();
            session.Start();
        };
        Closing+=ClosingSession;
        Activated+=(_,_)=>{ if(inactive) { inactive=false; PauseState(); } UpdatePointer(); };
        Deactivated+=(_,_)=>{
            ReleaseInput();
            if(options.PauseInactive && !stopping) { inactive=true; PauseState(); }
            UpdatePointer();
        };
        LocationChanged+=(_,_)=>mouse.Release();
        StateChanged+=(_,_)=>UpdatePointer();
        PreviewKeyDown+=KeyDownHandler;
        PreviewKeyUp+=KeyUpHandler;
        area.MouseWheel+=(_,e)=>{
            if(Keyboard.Modifiers.HasFlag(ModifierKeys.Control)) {
                zoom.ScaleX=zoom.ScaleY=Math.Clamp(zoom.ScaleX+(e.Delta>0?.1:-.1),1,3);
                mouse.Rebase();
                PanBy(0,0);
            }
        };
        area.SizeChanged+=(_,_)=>ResizeDisplay();
    }
    void ResizeDisplay()
    {
        if(bitmap==null || area.ActualWidth<=0 || area.ActualHeight<=0) return;
        double w=area.ActualWidth,h=area.ActualHeight;
        double factor=Math.Min(w/bitmap.Width,h/bitmap.Height);
        screen.Stretch=Stretch.Fill;
        if(game.Machine.Aspect=="4:3")
        {
            w=Math.Min(w,h*4/3); h=w*3/4;
        }
        else if(game.Machine.Aspect!="FILL")
        {
            if(game.Machine.Aspect=="INTEGER")
            {
                double dpi=VisualTreeHelper.GetDpi(this).DpiScaleX;
                if(factor*dpi>=1) factor=Math.Floor(factor*dpi)/dpi;
            }
            w=bitmap.Width*factor; h=bitmap.Height*factor;
        }
        screen.Width=w; screen.Height=h;
        mouse.Rebase();
        PanBy(0,0);
    }
    void PanBy(double dx,double dy)
    {
        double x=Math.Max(0,(screen.ActualWidth*zoom.ScaleX-area.ActualWidth)/2);
        double y=Math.Max(0,(screen.ActualHeight*zoom.ScaleY-area.ActualHeight)/2);
        pan.X=Math.Clamp(pan.X+dx,-x,x);
        pan.Y=Math.Clamp(pan.Y+dy,-y,y);
    }
    void Render(object? sender,EventArgs args)
    {
        var next=session.Present(bitmap,crtMode);
        if(next!=bitmap) { bitmap=next;screen.Source=next;ResizeDisplay();UpdatePointer(); }
        if(mouseActive!=session.MouseActive)
        {
            mouseActive=session.MouseActive;
            UpdatePointer();
        }
    }
    void UpdateScaling() => RenderOptions.SetBitmapScalingMode(screen,
        crtMode!=0 ? BitmapScalingMode.Linear : options.Sharp ? BitmapScalingMode.NearestNeighbor : BitmapScalingMode.HighQuality);
    void SetCrt(int mode)
    {
        if(mode==crtMode || mode<0 || mode>=Preferences.CrtLabels.Length) return;
        crtMode=mode;
        UpdateScaling();
        if(crtPicker!=null) crtPicker.SelectedIndex=mode;
        if(pane!="控制") ShowNote("CRT 滤镜  ·  "+Preferences.CrtLabels[mode]);
    }
    void ShowNote(string text)
    {
        message.Text=text; toast.Visibility=Visibility.Visible;
        Motion.Enter(toast,0,10);
        hideMessage.Stop(); hideMessage.Start();
    }
    void Status()
    {
        string hint=mouse.Captured ? "中键或 Ctrl+H 释放  ·  " : mouse.ClickToCapture ? "点击画面捕获鼠标  ·  " : "";
        status.Text=stopping?"正在保存…":Held?"已暂停":
            hint+$"PC-{session.Platform}  ·  "+game.Label(session.Drives.BootHdd?session.Drives.Hdd:session.Drives.A);
    }
    void ClosingSession(object? sender,CancelEventArgs e)
    {
        if(closed) return;
        e.Cancel=true;
        if(stopping) return;
        stopping=true; UpdatePointer(); ShowNote("正在保存会话…"); session.Finish();
    }
    void TogglePause()
    {
        if(pane=="Debug") debugLive=!debugLive;
        else manualPause=!manualPause;
        PauseState();
    }
    void PauseState()
    {
        bool hold=Held;
        pause.Content=Icon(hold?"play":"pause");
        pause.ToolTip=hold?"继续  Ctrl+P":"暂停  Ctrl+P";
        if(hold) ReleaseInput();
        session.Pause(hold); UpdatePointer();
        debugPanel?.SetLive(debugLive && !inactive);
    }
    void UpdatePointer()
    {
        bool playing=IsActive && WindowState!=WindowState.Minimized && !Held && !closed && !stopping &&
            session.Ready && bitmap!=null && pane=="";
        mouse.Update(playing);
        mouseTool.IsEnabled=playing && session.MouseEnabled;
        Status();
    }
    void ReleaseInput() { mouse.Release();session.ReleaseKeys(); }
    void ToggleMute()
    {
        volume=volume==0?Math.Max(1,options.Volume):0;
        session.Volume(volume); sound.Content=Icon(volume==0?"mute":"audio");
        if(pane=="控制") RefreshPane();
    }
    void Fullscreen()
    {
        mouse.Release();
        if (!full)
        {
            beforeFull=WindowState;
            WindowState=WindowState.Normal;
            ResizeMode=ResizeMode.NoResize;
            System.Windows.Shell.WindowChrome.SetWindowChrome(this,null);
            WindowStyle=WindowStyle.None;
            WindowState=WindowState.Maximized; Padding=new Thickness(0);
            top.Visibility=bottom.Visibility=Visibility.Collapsed;
            ShowNote("F11 退出全屏   ·   Ctrl+D 换盘   ·   Ctrl+J 进度");
        }
        else
        {
            WindowState=WindowState.Normal;
            ResizeMode=ResizeMode.CanResize;
            Chrome(this,50); WindowState=beforeFull;
            fullTools.Visibility=Visibility.Collapsed;
            top.Visibility=bottom.Visibility=Visibility.Visible;
        }
        full=!full;
    }
    void Restart()
    {
        if(Sheet.Confirm(this,"重新启动？","会先保留重启前的进度，并沿用当前盘位。","重启")) session.Reset();
    }

    void Pane(string name)
    {
        debugPanel?.Stop();
        debugPanel=null;
        debugLive=false;
        pane=pane==name?"":name;
        PauseState();
        if(pane!="")
        {
            inspector.IsHitTestVisible=true;
            inspector.Visibility=Visibility.Visible;
            RefreshPane();
            Motion.Width(inspector,pane=="Debug"?410:312);
            Motion.Enter(tools,18,0);
        }
        else
        {
            inspector.IsHitTestVisible=false;
            Motion.Width(inspector,0,true);
        }
        screen.Focus();
    }
    void RefreshPane()
    {
        if (pane=="Debug" && debugPanel!=null) { debugPanel.Refresh(); return; }
        crtPicker=null;
        tools.Children.Clear();
        if(pane=="") return;
        tools.Children.Add(Line(Text(pane,17,"Ink",true),Tool("close","关闭",()=>Pane(""))).Space(0,0,0,12));
        if (pane=="Debug")
        {
            debugPanel=new DebugPanel(session,tools,TogglePause,ShowNote);
            debugPanel.SetLive(debugLive && !inactive);
        }
        else if (pane=="换盘")
        {
            tools.Children.Add(Text("选择软驱，再换入磁盘。关闭面板后继续。",13,"Soft",false,true));
            var disks=game.Disks.Where(d=>!d.Hard && (session.Platform!=88 || d.Format is "D88" or "88D")).ToList();
            foreach(int drive in new[]{0,1})
            {
                string active=drive==0?session.Drives.A:session.Drives.B;
                tools.Children.Add(Line(Section(drive==0?"软驱 A":"软驱 B"),Tool("eject","弹出",()=>session.Mount(drive,""))));
                tools.Children.Add(Text(game.Label(active),13,"Accent",false,true));
                var chooser=Kit.Select(disks.Select(d=>d.Name),Math.Max(0,disks.FindIndex(d=>d.File==active)),double.NaN);
                tools.Children.Add(chooser.Space(0,9));
                var change=Button("换入",()=>{ if(chooser.SelectedIndex>=0) session.Mount(drive,disks[chooser.SelectedIndex].File); },"swap","Outline");
                change.IsEnabled=disks.Count>0;
                tools.Children.Add(change.Space(0,8));
                if(disks.Find(d=>d.User) is Disk user)
                    tools.Children.Add(Button("换入用户盘",()=>session.Mount(drive,user.File),"disk").Space(0,5));
            }
            if(session.Drives.Hdd!="") { tools.Children.Add(Section("硬盘")); tools.Children.Add(Text(game.Label(session.Drives.Hdd),13,"Soft",false,true)); }
            if(session.Drives.Cd!="") { tools.Children.Add(Section("CD-ROM · 只读")); tools.Children.Add(Text(game.Label(session.Drives.Cd),13,"Soft",false,true)); }
        }
        else if(pane=="进度")
        {
            tools.Children.Add(Text("读档和倒带不撤销游戏盘写入。",12,"Soft",false,true).Space(0,0,0,9));
            Dictionary<int,StateInfo> saved;
            try { saved=new States(game).Read(); }
            catch(Exception e) { tools.Children.Add(Text(e.Message,13,"Amber",false,true)); return; }
            foreach(int slot in new[]{States.Auto,States.Quick,1,2,3,4,5,6}.Concat(Enumerable.Range(States.Restart,States.Last-States.Restart+1)))
            {
                bool used=saved.TryGetValue(slot,out var state);
                bool writable=slot is >=1 and <=States.Quick;
                if(!used && !writable) continue;
                var buttons=Row();
                if(writable) buttons.Children.Add(Tool("disk","保存",()=>session.Save(slot)));
                if(used) buttons.Children.Add(Tool("play","读取",()=>{ session.Load(slot);Pane(""); }));
                if(used) buttons.Children.Add(Tool("trash","删除这条进度",()=>{
                    if(StateActions.ConfirmRemoval(this,game,slot,state!,true))
                        session.RemoveState(slot,state!.Key);
                }));
                var title=Stack(Text(States.Label(slot),13,"Ink",true),Text(state?.At.ToLocalTime().ToString("MM/dd HH:mm")??"空",11,"Soft").Space(0,4));
                var preview=used?Art.Read(state!.Image(game),128):null;
                var thumb=new Border { Width=61,Height=42,CornerRadius=new CornerRadius(6),Background=preview!=null?new ImageBrush(preview):Brush("Surface") };
                tools.Children.Add(Line(title,buttons,thumb.Space(0,0,9)).Space(0,6,0,6));
            }
        }
        else
        {
            var pointer=Switch(mouse.Smart);
            pointer.Click+=(_,_)=>mouse.SetSmart(pointer.IsChecked==true);
            tools.Children.Add(Field("智能捕获鼠标","检测到鼠标后点击画面捕获。中键或 Ctrl+H 可随时切换。",pointer));
            var mouseSpeed=Kit.Select(["慢速","标准","快速"],mouse.Speed,100);
            mouseSpeed.SelectionChanged+=(_,_)=>mouse.Speed=mouseSpeed.SelectedIndex;
            tools.Children.Add(Field("鼠标速度","",mouseSpeed).Space(0,8,0,16));
            crtPicker=Kit.Select(Preferences.CrtLabels,crtMode,100);
            crtPicker.SelectionChanged+=(sender,_)=>SetCrt(((ComboBox)sender).SelectedIndex);
            tools.Children.Add(Field("CRT 滤镜","Ctrl+T 切换，暂停时可对比同一帧。",crtPicker).Space(0,0,0,16));
            var slider=new Slider{Minimum=0,Maximum=100,Value=volume};
            slider.ValueChanged+=(_,_)=>{volume=(int)slider.Value;session.Volume(volume);sound.Content=Icon(volume==0?"mute":"audio");};
            tools.Children.Add(Text("音量",13,"Soft"));tools.Children.Add(slider.Space(0,8,0,16));
            tools.Children.Add(Text("速度  ·  变速时静音",13,"Soft"));
            var speeds=Row();
            foreach(double speed in new double[]{.5,1,2,4})
                speeds.Children.Add(Button(speed+"×",()=>{session.Speed(speed);ShowNote($"速度  {speed}×");},null,"Outline").Space(0,0,5));
            tools.Children.Add(speeds.Space(0,9));
            tools.Children.Add(Section("常用键"));
            var keys=new WrapPanel();
            foreach(var (label,key) in new (string,int)[]{("Esc",27),("Enter",13),("Space",32),("Tab",9),("Stop",19),("Ctrl",306),("Shift",304),("F1",282),("F2",283),("F3",284),("F4",285),("F5",286)})
                keys.Children.Add(Button(label,async ()=>{session.Key(key,true);await Task.Delay(115);session.Key(key,false);},null,"Outline").Space(0,0,5,6));
            tools.Children.Add(keys);
            tools.Children.Add(Button("恢复画面大小",()=>{zoom.ScaleX=zoom.ScaleY=1;pan.X=pan.Y=0;},"expand").Space(0,12));
            tools.Children.Add(Button("游戏内存",()=>{
                session.Pause(true);
                try { new MemoryPanel(this,session).Open(); }
                finally { PauseState(); }
            },"chip","Outline").Space(0,8));
            tools.Children.Add(Section("快捷键"));
            tools.Children.Add(Text("Ctrl+S    快存\nCtrl+L    快读\nCtrl+Z    撤销\nCtrl+D    换盘\nCtrl+J    进度\nCtrl+P    暂停\nCtrl+Shift+S    截图\nCtrl+滚轮    放大画面\nF11    全屏",13,"Soft",false,true));
        }
    }
    void KeyDownHandler(object sender,KeyEventArgs e)
    {
        if(e.OriginalSource is TextBox && e.Key!=Key.Escape) return;
        if(e.OriginalSource is ComboBox or ComboBoxItem &&
            !(e.Key==Key.T && Keyboard.Modifiers==ModifierKeys.Control)) return;
        Key key=e.Key==Key.System?e.SystemKey:e.Key;
        if(key==Key.F4 && Keyboard.Modifiers==ModifierKeys.Alt) return;
        if(e.IsRepeat) {e.Handled=true;return;}
        bool ctrl=Keyboard.Modifiers.HasFlag(ModifierKeys.Control);
        Action? action=key switch {
            Key.F11=>Fullscreen, Key.Escape when pane!=""=>()=>Pane(""),
            Key.P when ctrl=>TogglePause, Key.M when ctrl=>ToggleMute,
            Key.H when ctrl=>mouse.Toggle,
            Key.T when ctrl=>()=>SetCrt((crtMode+1)%Preferences.CrtLabels.Length),
            Key.S when ctrl && Keyboard.Modifiers.HasFlag(ModifierKeys.Shift)=>session.Screenshot,
            Key.S when ctrl=>()=>session.Save(States.Quick), Key.L when ctrl=>()=>session.Load(States.Quick),
            Key.D when ctrl && Keyboard.Modifiers.HasFlag(ModifierKeys.Shift)=>()=>Pane("Debug"),
            Key.Z when ctrl=>()=>session.Load(States.Undo), Key.D when ctrl=>()=>Pane("换盘"),
            Key.J when ctrl=>()=>Pane("进度"), _=>null
        };
        if(action!=null) {hotkeys.Add(key); e.Handled=true; action();return;}
        int code=GuestKey(key);
        if(code!=0) { session.Key(code,true);e.Handled=true; }
    }
    void KeyUpHandler(object sender,KeyEventArgs e)
    {
        if (e.OriginalSource is TextBox) return;
        Key key=e.Key==Key.System?e.SystemKey:e.Key;
        if(hotkeys.Remove(key)) { e.Handled=true;return; }
        int code=GuestKey(key);
        if(code!=0) {session.Key(code,false);e.Handled=true;}
    }
    int GuestKey(Key k)
    {
        if (game.Keys.TryGetValue(k.ToString(),out int key)) return key;
        if(k>=Key.A && k<=Key.Z) return 'a'+(k-Key.A);
        if(k>=Key.D0 && k<=Key.D9) return '0'+(k-Key.D0);
        if(k>=Key.NumPad0 && k<=Key.NumPad9) return 256+(k-Key.NumPad0);
        if(k>=Key.F1 && k<=Key.F12) return 282+(k-Key.F1);
        return k switch {
            Key.Enter=>13,Key.Space=>32,Key.Escape=>27,Key.Up=>273,Key.Down=>274,Key.Right=>275,Key.Left=>276,
            Key.Back=>8,Key.Tab=>9,Key.Pause=>19,Key.CapsLock=>301,Key.Scroll=>302,Key.Delete=>127,
            Key.Insert=>277,Key.Home=>278,Key.End=>279,Key.PageUp=>280,Key.PageDown=>281,
            Key.LeftShift=>304,Key.RightShift=>303,Key.LeftCtrl=>306,Key.RightCtrl=>305,Key.LeftAlt=>308,Key.RightAlt=>307,
            Key.OemMinus=>'-',Key.OemPlus=>'=',Key.OemComma=>',',Key.OemPeriod=>'.',Key.OemQuestion=>'/',
            Key.Oem1=>';',Key.OemQuotes=>':',Key.OemOpenBrackets=>'[',Key.OemCloseBrackets=>']',Key.Oem5=>'\\',
            Key.Oem3=>'@',Key.Oem102=>'_',Key.Add=>270,Key.Subtract=>269,Key.Multiply=>268,Key.Divide=>267,Key.Decimal=>266,
            _=>0
        };
    }
}
