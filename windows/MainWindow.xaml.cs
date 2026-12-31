using Microsoft.Win32;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

public partial class MainWindow : Window
{
    private sealed record Route(string Page="games",string Id="",int Tab=0);
    private readonly Library library = new();
    private Preferences settings;
    private Route route=new();
    private readonly Stack<Route> past=[],future=[];
    private CancellationTokenSource? operation;
    private bool inGame;
    private readonly DispatcherTimer toastTime = new(){ Interval=TimeSpan.FromSeconds(3.6) };
    private string query="";
    private TextBox? search;
    private Game? Selected => library.Games.Find(x=>x.Id==route.Id);
    private IEnumerable<Game> VisibleGames => library.Games.Where(x=>!x.Archived);
    private IEnumerable<Game> Recent => VisibleGames.Where(x=>x.LastPlay!=null).OrderByDescending(x=>x.LastPlay);
    private bool Compact => settings.Collapsed || ActualWidth is > 0 and < 990;

    internal MainWindow(Preferences preferences)
    {
        settings=preferences;
        InitializeComponent();
        Chrome(this,53);
        CaptionButtons.Content=SystemButtons(this);
        library.Reload();
        toastTime.Tick+=(_,_)=>{ toastTime.Stop(); Toast.Visibility=Visibility.Collapsed; };
        SizeChanged+=(_,e)=>{
            if (e.WidthChanged && (e.PreviousSize.Width<990)!=(e.NewSize.Width<990)) Sidebar();
        };
        MouseDown+=(_,e)=>{
            if(e.ChangedButton==MouseButton.XButton1) NavigateHistory(false);
            if(e.ChangedButton==MouseButton.XButton2) NavigateHistory(true);
        };
        Loaded+=(_,_)=>{
            Render();
            if(library.Unreadable>0) Notify($"{library.Unreadable} 项资料无法读取，已保留原目录。");
        };
    }
    void Notify(string message)
    {
        ToastLabel.Text=message; Toast.Visibility=Visibility.Visible;
        Motion.Enter(Toast,0,12);
        toastTime.Stop(); toastTime.Start();
    }
    void SavePreferences(Preferences next)
    {
        try { next.Save(); settings=next; Motion.Enabled=next.Motion; }
        catch(Exception ex) { Sheet.Explain(this,"无法保存设置",ex.Message); }
    }
    bool Update(Game game,bool refresh=true)
    {
        try
        {
            using var lease=game.Lease();
            game.Save();
            int index=library.Games.FindIndex(g=>g.Id==game.Id);
            if(index>=0) library.Games[index]=game;
            else library.Games.Add(game);
            if(refresh) Render();
            return true;
        }
        catch(Exception ex) { Sheet.Explain(this,"无法更新游戏资料",ex.Message); return false; }
    }
    void Go(string page, string id="",int tab=0)
    {
        if (operation!=null || inGame) return;
        var next = new Route(page,id,tab);
        var previous=route;
        if (next!=route)
        {
            if (next.Page!=route.Page || next.Id!=route.Id) past.Push(route);
            future.Clear();
            query="";
            route=next;
        }
        Render();
        if(previous.Page==route.Page && previous.Id==route.Id && route.Page=="detail" && previous.Tab!=route.Tab)
            Motion.Enter(detailBody,Math.Sign(route.Tab-previous.Tab)*19,0);
        else if(previous!=route) Motion.Enter(Body,route.Page=="detail"?22:0,route.Page=="detail"?0:10);
    }
    void NavigateHistory(bool forward)
    {
        if (operation!=null || inGame) return;
        var from=forward?future:past;
        if(from.Count==0) return;
        (forward?past:future).Push(route);
        route=from.Pop();
        query=""; Render();
        Motion.Enter(Body,forward?24:-24,0);
    }
    void Sidebar()
    {
        Motion.Width(Rail,Compact?64:224);
        Wordmark.Visibility=Compact?Visibility.Collapsed:Visibility.Visible;
        SidebarTools.Content=Tool("panel","切换侧栏  Ctrl+B",()=>{
            SavePreferences(settings with {Collapsed=!settings.Collapsed}); Sidebar();
        });
        Nav.Children.Clear(); NavFoot.Children.Clear();
        void SectionName(string label)
        {
            Nav.Children.Add(Compact ? Rule().Space(7,15,7,12) : Text(label,12,"Faint",true).Space(13,23,0,6));
        }
        void Link(StackPanel host,string icon,string title,Action action,bool active=false,string? badge=null)
        {
            UIElement face=Compact ? Icon(icon,18) :
                Line(Text(title,14,null,active),badge!=null?Text(badge,12,"Soft").Space(6):null,Icon(icon,18).Space(0,0,11));
            var item=Click(face,action,null,title);
            item.Height=38; item.Padding=Compact?new Thickness(0):new Thickness(11,0,10,0);
            item.HorizontalContentAlignment=Compact?HorizontalAlignment.Center:HorizontalAlignment.Stretch;
            if(active) {
                item.SetResourceReference(BackgroundProperty,"Active");
                item.SetResourceReference(ForegroundProperty,"Accent");
            }
            host.Children.Add(item.Space(0,1));
        }
        Link(Nav,"plus","添加游戏",()=>Pick(false));
        Link(Nav,"search","搜索游戏",Find);
        SectionName("资料库");
        Link(Nav,"library","游戏库",()=>Go("games"),route.Page=="games",VisibleGames.Count().ToString());
        Link(Nav,"star","我的收藏",()=>Go("favorites"),route.Page=="favorites");
        Link(Nav,"clock","进度",()=>Go("progress"),route.Page=="progress");
        SectionName("机型");
        Link(Nav,"pc","PC-88",()=>Go("88"),route.Page=="88");
        Link(Nav,"pc","PC-98",()=>Go("98"),route.Page=="98");
        if(!Compact && Recent.Any())
        {
            SectionName("最近游玩");
            foreach (var game in Recent.Take(5))
                Link(Nav,"play",game.Title,()=>Go("detail",game.Id),route.Id==game.Id);
        }
        if (!Compact)
        {
            var categories = VisibleGames.Select(g=>g.Category).Where(c=>c!="").Distinct().Order().ToList();
            if (categories.Count>0) SectionName("分类");
            foreach (var c in categories) Link(Nav,"tag",c,()=>Go("category",c),route.Page=="category" && route.Id==c);
        }
        int pending=VisibleGames.Count(g=>g.Pending);
        Link(NavFoot,"folder","管理",()=>Go("manage"),route.Page=="manage",pending==0 ? null : pending.ToString());
        Link(NavFoot,"gear","设置",()=>Go("settings"),route.Page=="settings");
    }
    void Render()
    {
        Sidebar();
        var back=Tool("back","后退  Alt+←",()=>NavigateHistory(false));
        var next=Tool("forward","前进  Alt+→",()=>NavigateHistory(true));
        back.IsEnabled=past.Count>0; next.IsEnabled=future.Count>0;
        History.Content=Row(back,next);
        Toolbar.Content=null;
        search=null;
        if (route.Page=="detail" && Selected==null) route=new();
        Breadcrumb.Text=route.Page switch {
            "detail"=>"游戏库  /  "+Selected?.Title, "progress"=>"进度", "manage"=>"管理", "settings"=>"设置",
            "favorites"=>"我的收藏", "88"=>"PC-88", "98"=>"PC-98", "category"=>route.Id, _=>"游戏库"
        };
        switch(route.Page)
        {
            case "detail": Detail(Selected!); break;
            case "progress": ProgressPage(); break;
            case "manage": Management(); break;
            case "settings": SettingsPage(); break;
            default: Collection(); break;
        }
    }
    void Find()
    {
        if (route.Page!="games") Go("games");
        search?.Focus(); search?.SelectAll();
    }
    void OnKeys(object sender,KeyEventArgs e)
    {
        if (operation!=null) { if(e.Key==Key.Escape) operation.Cancel(); return; }
        if (inGame) return;
        if (Keyboard.Modifiers==ModifierKeys.Control)
        {
            switch(e.Key)
            {
                case Key.O: Pick(false); break;
                case Key.F: case Key.K: Find(); break;
                case Key.B: SavePreferences(settings with {Collapsed=!settings.Collapsed}); Sidebar(); break;
                case Key.OemComma: Go("settings"); break;
                default: return;
            }
        }
        else if (Keyboard.Modifiers==ModifierKeys.Alt && e.SystemKey is Key.Left or Key.Right) NavigateHistory(e.SystemKey==Key.Right);
        else if(e.Key==Key.Escape)
        {
            if(search!=null && search.Text!="") search.Clear();
            else NavigateHistory(false);
        }
        else return;
        e.Handled=true;
    }
    void OnDrop(object sender,DragEventArgs e)
    {
        if(!inGame && operation==null && e.Data.GetData(DataFormats.FileDrop) is string[] paths && paths.Length>0)
            Import(paths);
    }
    void Pick(bool folder,Game? append=null)
    {
        if(folder)
        {
            var dialog = new OpenFolderDialog { Title="选择一款游戏的文件夹" };
            if(dialog.ShowDialog(this)==true) Import([dialog.FolderName],append);
        }
        else
        {
            var dialog=new OpenFileDialog { Multiselect=true, Title=append==null?"添加游戏":"追加磁盘",
                Filter="游戏 ZIP、备份和磁盘镜像|*.zip;*.necsave;*.cue;*.bin;"+MediaProbe.Filter+"|游戏 ZIP|*.zip|Android 备份|*.necsave|引导盘和 CD-ROM|*.cue;*.bin;"+MediaProbe.Filter+"|所有文件|*.*" };
            if(dialog.ShowDialog(this)==true) Import(dialog.FileNames,append);
        }
    }
    void WindowClosing(object? sender, CancelEventArgs args)
    {
        if (operation!=null || inGame) { args.Cancel=true; Notify(inGame?"请先退出游戏，以便保存进度。":"请先取消或等待当前操作完成。"); }
    }
    void CancelJob(object sender,RoutedEventArgs e) => operation?.Cancel();
    async Task Work(string label,Func<CancellationToken,IProgress<string>,Task> action)
    {
        if (operation!=null || inGame) return;
        operation=new();
        IsEnabled=true;
        Overlay.Visibility=Visibility.Visible;
        JobTitle.Text=label; JobDetail.Text="正在准备…";
        var progress=new Progress<string>(s=>JobDetail.Text=s);
        string? failure=null;
        try { await action(operation.Token,progress); }
        catch(OperationCanceledException) { Notify("已停止当前操作，已完成的项目保留。"); }
        catch(Exception ex) { failure=ex.GetBaseException().Message; }
        finally
        {
            operation.Dispose(); operation=null;
            Overlay.Visibility=Visibility.Collapsed;
            library.Reload();
            Render();
        }
        if (failure!=null) Sheet.Explain(this,label+"未完成",failure);
    }
    async void Import(string[] paths, Game? append=null, bool legacy=false)
    {
        var groups=legacy ? paths.Select(path=>new[]{path}).ToList() : GameImport.Group(paths);
        if (groups.Count==0) return;
        List<string> failures=[];
        List<Game> added=[];
        var old = legacy ? Library.Legacy() : [];
        await Work(append==null?"添加游戏":"追加磁盘",async (cancel,progress)=>{
            using var lease=append?.Lease();
            foreach (var group in groups)
            {
                cancel.ThrowIfCancellationRequested();
                try
                {
                    progress.Report("正在识别 "+Path.GetFileName(group[0]));
                    using var input=await Task.Run(()=>new GameImport(group,settings.ZipCodepage,cancel),cancel);
                    int preferred = route.Page is "88" or "98" ? int.Parse(route.Page) : 0;
                    InputFile? program=null;
                    if (input.Mobile!=null)
                    {
                        if(append!=null) throw new IOException("请把 Android 备份单独导入为游戏。");
                        if(!Sheet.Confirm(this,"导入 Android 游戏备份","将导入磁盘、游戏内保存的进度、机型和原有盘位。Android 即时档和自动会话无法直接用于 Windows。","导入为新游戏")) continue;
                    }
                    else if (input.IsBackup)
                    {
                        if (!Sheet.Confirm(this,"还原 Windows 备份","备份可能包含模拟器状态。请仅还原自己保存或信任的备份。现有游戏和进度会保留。","还原为新副本")) continue;
                    }
                    else if (input.Programs.Count>0 && !input.HasCd)
                    {
                        bool useDos=input.Disks.Count==0;
                        if (!useDos)
                        {
                            int choice=Sheet.Choice(this,input.Title,"压缩包或目录里同时包含磁盘和 DOS 程序。",
                                [$"导入整组磁盘（{input.Disks.Count} 张）","从 DOS 文件创建硬盘"]);
                            if(choice<0) continue;
                            useDos=choice==1;
                        }
                        if(useDos)
                        {
                            var programs=input.Programs.Where(p=>!DiskInventory.Driver(p.Relative)).ToList();
                            if(programs.Count==0) throw new IOException("只找到驱动或系统程序，未找到游戏启动入口。");
                            int index=programs.Count==1 ? 0 : Sheet.Choice(this,"选择 DOS 启动程序","将在独立的 PC-98 FreeDOS 硬盘内运行。",programs.Select(x=>x.Relative).ToArray());
                            if(index<0) continue;
                            program=programs[index]; preferred=98;
                        }
                    }
                    var existing=append==null && !input.IsBackup ? library.Games.Find(g=>g.Source==input.Source && !g.Archived) : null;
                    if(existing!=null && legacy) continue;
                    if(existing!=null && !Sheet.Confirm(this,"游戏已在库中","再次导入会创建独立副本。需要补盘时，请在现有游戏的磁盘页追加。","创建副本"))
                    { added.Add(existing); continue; }
                    var result=await Task.Run(()=>input.Import(settings.Level,preferred,program,append,progress,cancel),cancel);
                    if(legacy && old.Any(o=>o.Location==result.Source && o.Favorite))
                    { result=result with {Favorite=true}; result.Save(); }
                    added.Add(result);
                    if(append!=null) append=result;
                }
                catch(Exception ex) when (ex is not OperationCanceledException)
                { failures.Add(Path.GetFileName(group[0])+"   "+ex.Message); }
            }
        });
        if (added.Count>0)
        {
            if (added.Count==1 || append!=null) Go("detail",added[^1].Id,append!=null?1:0);
            else Go("games");
            Notify(append==null?$"游戏库中已就绪 {added.Count} 项":"已补充磁盘并更新诊断");
        }
        if (failures.Count>0) Sheet.Explain(this,$"{failures.Count} 项未添加",string.Join("\n\n",failures.Take(8)));
    }

    async void Play(Game game,int? slot=null)
    {
        if (inGame || operation!=null) return;
        // Refresh a stale, failed scan only on an explicit new launch.
        // Existing session and save-slot requests keep their recorded media.
        if (game.NeedsDosReview && (slot==null || slot<0))
        {
            var updated=await RecheckDrives(game);
            if(updated==null) return;
            if(updated.Pending) { Go("detail",updated.Id,1); return; }
            game=updated;
            slot=-1;
        }
        try
        {
            var states=new States(game);
            int chosen=slot ?? (settings.AutoResume && states.HasAuto ? States.Auto : -1);
            if (chosen==-1)
            {
                game.Boot.Validate(game);
                if(game.Pending && !Sheet.Confirm(this,"确认启动盘位",game.Startup+"\n\n你也可以在磁盘页调整盘位。","按现有盘位启动")) return;
                if (states.HasAuto && !Sheet.Confirm(this,"重新启动","退出后，上次自动会话会保留在「重启前」。手动档和快存不变。","重新启动")) return;
            }
            else states.At(chosen);
            var start=new ProcessStartInfo(Files.Asset("NEC.Desktop.exe")) { UseShellExecute=false, WorkingDirectory=game.Folder };
            start.ArgumentList.Add("--play"); start.ArgumentList.Add(game.Id); start.ArgumentList.Add(chosen.ToString());
            using var process=Process.Start(start) ?? throw new IOException("无法打开播放器。");
            inGame=true;
            IsEnabled=false;
            await process.WaitForExitAsync();
            if(process.ExitCode!=0) Notify("会话意外退出，原有存档已保留。");
        }
        catch(Exception ex) { Sheet.Explain(this,"无法开始游戏",ex.Message); }
        finally { IsEnabled=true; inGame=false; library.Reload(); Render(); Activate(); }
    }
}
