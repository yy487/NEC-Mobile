using Microsoft.Win32;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

public partial class MainWindow
{
    void Management()
    {
        var page=Stack(Text("管理",25,"Ink",true).Space(0,10,0,8));
        var pending=VisibleGames.Where(g=>g.Pending).ToList();
        if(pending.Count>0)
        {
            page.Children.Add(Section($"待配置  ·  {pending.Count}"));
            foreach(var game in pending)
                page.Children.Add(Surface(Field(game.Title,game.StartupLabel,Button("检查盘位",()=>Go("detail",game.Id,1),"tune","Outline"))).Space(0,0,0,8));
        }
        page.Children.Add(Section("导入与备份"));
        var data=Stack(Field("游戏 ZIP 和镜像","一组散盘会作为一款游戏添加，每个 ZIP 单独分组。",
            Row(Button("选择文件夹",()=>Pick(true),"folder"),Button("选择文件",()=>Pick(false),"plus","Outline").Space(6))),Rule(),
            Field("还原游戏备份","Windows 备份还原为新副本。Android 备份可迁移磁盘和盘位。",Button("选择备份",RestoreBackup,"import","Outline")));
        try
        {
            var legacy=Library.Legacy().Where(d=>!library.Games.Any(g=>g.Source==d.Location)).ToList();
            if (legacy.Count!=0)
            {
                data.Children.Add(Rule());
                data.Children.Add(Field("原镜像库","有 "+legacy.Count+" 项旧记录。迁移时会复制镜像并保留收藏。",Button("导入旧索引",()=>{
                    if(Sheet.Confirm(this,"将旧镜像导入游戏库？","每个旧镜像会作为一款游戏单独导入。需要组合多盘时，可改用多选文件。","导入"))
                        Import(legacy.Select(d=>d.Location).ToArray(),legacy:true);
                },"import","Outline")));
            }
        }
        catch(Exception) { data.Children.Add(Text("原镜像索引读取失败，旧文件已保留。",13,"Amber").Space(0,10)); }
        page.Children.Add(Surface(data));
        var summary=VisibleGames.Select(g=>new { Game=g, Size=g.Disks.Sum(d=> {
            var file=new FileInfo(g.PathFor(d.File)); return file.Exists?file.Length:0L;
        })}).OrderByDescending(x=>x.Size).ToList();
        page.Children.Add(Section("游戏磁盘  ·  "+Files.Size(summary.Sum(x=>x.Size))));
        page.Children.Add(Text("压缩整理会合并增量。还原镜像会恢复普通格式。两项操作都保留盘位、存档和最新写入。",13,"Soft",false,true).Space(0,0,0,10));
        if(summary.Count>0)
        {
            page.Children.Add(Row(Button("全部压缩整理",()=>Optimize(VisibleGames.ToList(),19),"hard","Outline"),
                Button("全部还原镜像",()=>Optimize(VisibleGames.ToList(),0),"undo").Space(8)).Space(0,0,0,12));
            var rows=Stack();
            foreach (var item in summary)
            {
                var g=item.Game;
                var menu=Row(Tool("export","备份游戏",()=>ExportBackup(g)),Tool("hard","整理存储",()=>{
                    int choice=Sheet.Choice(this,g.Title,"选择磁盘存储方式。",["压缩整理","还原普通镜像"],-1);
                    if(choice>=0) Optimize([g],choice==0?19:0);
                }).Space(4),Tool("forward","查看游戏磁盘",()=>Go("detail",g.Id,1)).Space(4));
                rows.Children.Add(Field(g.Title,$"{Files.Size(item.Size)}   ·   {g.Disks.Count(d=>d.Packed)} / {g.Disks.Count} 已压缩",menu));
            }
            page.Children.Add(Surface(rows));
        }
        var archived=library.Games.Where(g=>g.Archived).ToList();
        if (archived.Count>0)
        {
            page.Children.Add(Section("已归档"));
            var archive=Stack();
            foreach(var game in archived)
                archive.Children.Add(Field(game.Title,game.Info,Button("恢复",()=>Update(game with { Archived=false }),"undo","Outline")));
            page.Children.Add(Surface(archive));
        }
        PageLayout(page);
    }

    async void Optimize(List<Game> games,int level)
    {
        if(!Sheet.Confirm(this,level==0?"还原普通镜像？":"压缩整理磁盘？",$"将处理 {games.Count} 款游戏的内部磁盘副本。需要额外空间，取消时已完成的磁盘会保留。","开始")) return;
        await Work("整理游戏磁盘",async (cancel,progress)=>await Task.Run(()=>{
            foreach (var original in games)
            {
                using var lease=original.Lease();
                var game=original;
                foreach (var disk in original.Disks)
                {
                    cancel.ThrowIfCancellationRequested();
                    if(level==0 && !disk.Packed) continue;
                    progress.Report(game.Title+"   ·   "+disk.Name);
                    string source=game.PathFor(disk.File);
                    string temp=source+"."+Files.Key()+".part";
                    try
                    {
                        MediaProbe.Convert(source,temp,level);
                        if(level!=0 && new FileInfo(temp).Length>=new FileInfo(source).Length) continue;
                        var next=disk with { Packed=level!=0,Bytes=MediaProbe.Inspect(temp).Size };
                        File.Move(temp,source,true);
                        game=game with { Disks=game.Disks.Select(d=>d.File==next.File?next:d).ToList() };
                        game.Save();
                    }
                    finally { File.Delete(temp); }
                }
            }
        },cancel));
    }
    async void ExportDisk(Game game,Disk disk)
    {
        var save=new SaveFileDialog { Title="导出原始格式磁盘", FileName=Files.SafeName(Path.GetFileNameWithoutExtension(disk.Name))+Path.GetExtension(disk.File),
            Filter="游戏磁盘|*"+Path.GetExtension(disk.File) };
        if(save.ShowDialog(this)!=true) return;
        await Work("导出磁盘",async (cancel,progress)=>{
            progress.Report("正在读取包含游戏内写入的逻辑镜像…");
            await Task.Run(()=>MediaProbe.Export(game.PathFor(disk.File),save.FileName),cancel);
            Notify("磁盘已导出。");
        });
    }
    async void ExportBackup(Game game)
    {
        var save=new SaveFileDialog { Title="备份游戏",FileName=Files.SafeName(game.Title)+"-"+DateTime.Now.ToString("yyyyMMdd-HHmm")+".zip",
            Filter="Windows 游戏备份|*.zip" };
        if(save.ShowDialog(this)!=true) return;
        await Work("备份游戏",async (cancel,progress)=>{
            using var lease=game.Lease();
            progress.Report("正在打包磁盘、资料、截图和进度…");
            await Task.Run(()=>Backup.Write(game,save.FileName,cancel),cancel);
            Notify("游戏备份已保存。");
        });
    }
    void RestoreBackup()
    {
        var pick=new OpenFileDialog{Title="还原游戏备份",Filter="NEC Mobile 备份|*.zip;*.necsave|所有文件|*.*"};
        if(pick.ShowDialog(this)==true) Import([pick.FileName]);
    }

    void SettingsPage()
    {
        var page=Stack(Text("设置",25,"Ink",true).Space(0,10,0,8));
        var theme=Kit.Select(["跟随系统","浅色","深色"],Array.IndexOf(new[]{"system","light","dark"},settings.Theme));
        theme.SelectionChanged+=(_,_)=>{
            string value=new[]{"system","light","dark"}[theme.SelectedIndex];
            SavePreferences(settings with { Theme=value }); App.ApplyTheme(value); Render();
        };
        var style=Kit.Select(["封面","列表"],settings.Grid?0:1);
        style.SelectionChanged+=(_,_)=>SavePreferences(settings with {Grid=style.SelectedIndex==0});
        page.Children.Add(Section("外观"));
        page.Children.Add(Surface(Stack(Field("主题","",theme),Field("游戏库视图","",style),
            Field("界面动效","页面切换、侧栏收放和封面悬停，遵循系统动画设置。",Toggle(settings.Motion,b=>settings with {Motion=b})))));
        CheckBox Toggle(bool on,Func<bool,Preferences> change)
        {
            var check=Switch(on);
            check.Click+=(_,_)=>SavePreferences(change(check.IsChecked==true));
            return check;
        }
        page.Children.Add(Section("游玩"));
        var volume=new Slider {Minimum=0,Maximum=100,Value=settings.Volume,Width=170,IsSnapToTickEnabled=true,TickFrequency=1};
        var number=Text(settings.Volume+"%",13,"Soft").W(43);
        volume.ValueChanged+=(_,_)=>number.Text=(int)volume.Value+"%";
        volume.PreviewMouseLeftButtonUp+=(_,_)=>SavePreferences(settings with { Volume=(int)volume.Value });
        volume.KeyUp+=(_,_)=>SavePreferences(settings with { Volume=(int)volume.Value });
        int[] intervals=[0,10,30,60,120];
        var rewind=Kit.Select(["关闭","每 10 秒","每 30 秒","每 1 分钟","每 2 分钟"],Array.IndexOf(intervals,settings.RewindSeconds));
        rewind.SelectionChanged+=(_,_)=>SavePreferences(settings with {RewindSeconds=intervals[rewind.SelectedIndex]});
        var mouseSpeed=Kit.Select(["慢速","标准","快速"],Math.Clamp(settings.MouseSpeed,0,2));
        mouseSpeed.SelectionChanged+=(_,_)=>SavePreferences(settings with {MouseSpeed=mouseSpeed.SelectedIndex});
        var crt=Kit.Select(Preferences.CrtLabels,Math.Clamp(settings.CrtMode,0,2));
        crt.SelectionChanged+=(_,_)=>SavePreferences(settings with {CrtMode=crt.SelectedIndex});
        page.Children.Add(Surface(Stack(Field("默认音量","播放器中的临时调整不影响系统音量。",Row(number,volume)),
            Field("自动继续","从游戏库启动时恢复上次会话。",Toggle(settings.AutoResume,b=>settings with { AutoResume=b })),
            Field("失去焦点时暂停","切换到其他程序时自动暂停。",Toggle(settings.PauseInactive,b=>settings with { PauseInactive=b })),
            Field("智能捕获鼠标","检测到游戏读取鼠标后，点击画面捕获。中键或 Ctrl+H 释放。关闭后可自由进出画面。",Toggle(settings.HidePointer,b=>settings with { HidePointer=b })),
            Field("鼠标速度","可在播放器的「控制」面板临时调整。",mouseSpeed),
            Field("CRT 滤镜","柔和适合阅读文字，经典加强扫描线与荧光栅格。游戏中按 Ctrl+T 切换。",crt),
            Field("清晰像素","原画模式下关闭此项可平滑缩放。",Toggle(settings.Sharp,b=>settings with {Sharp=b})),
            Field("定时倒带","保留最近 6 个节点。读档和倒带不会撤销游戏盘写入。",rewind))));
        page.Children.Add(Section("导入和存储"));
        int[] compression=[0,9,19];
        var level=Kit.Select(["关闭","标准 · Zstd 9","高压 · Zstd 19"],Array.IndexOf(compression,settings.Level));
        level.SelectionChanged+=(_,_)=>SavePreferences(settings with {Level=compression[level.SelectedIndex]});
        int[] codes=[932,936,65001];
        var encoding=Kit.Select(["日文 · CP932","简体中文 · GBK","UTF-8"],Array.IndexOf(codes,settings.ZipCodepage));
        encoding.SelectionChanged+=(_,_)=>SavePreferences(settings with {ZipCodepage=codes[encoding.SelectedIndex]});
        page.Children.Add(Surface(Stack(Field("新磁盘的默认格式","外部原件保持只读。",level),
            Field("旧 ZIP 文件名编码","仅用于未标明 UTF-8 的压缩包。",encoding),
            Field("DOS 游戏硬盘模板",settings.Template==""?"内置 FreeDOS(98) · 仅用于导入 DOS 程序目录":settings.TemplateName,
                Button("选择模板",SelectTemplate,"hard","Outline")),
            Field("游戏数据位置",Files.Home,Button("复制路径",()=>{Clipboard.SetText(Files.Home);Notify("已复制。");},"folder","Outline")))));
        page.Children.Add(Section("关于"));
        string? version=typeof(App).Assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
        page.Children.Add(Surface(Stack(Field($"NEC Mobile  ·  Windows {version} x64","PC-88  /  M88      PC-98  /  NP2kai",Button("组件许可",Licenses,"info","Outline")),
            Rule(),Field("Windows 更新","在 GitHub 上检查稳定版，手动下载安装。",Button("检查更新",CheckWindowsUpdate,null,"Outline")),
            Rule(),Text("Ctrl+O 添加游戏     Ctrl+K 搜索     Ctrl+B 切换侧栏     Alt+← 后退",13,"Soft",false,true))));
        PageLayout(page);
    }
    void Licenses()
    {
        string path=Files.Asset("licenses");
        var files=Directory.EnumerateFiles(path).OrderBy(n=>n).ToArray();
        int index=Sheet.Choice(this,"开源组件和许可","",files.Select(n=>Path.GetFileName(n)).ToArray(),-1);
        if(index<0) return;
        var detail=new Sheet(this,Path.GetFileName(files[index]),"",Math.Min(760,ActualWidth-50));
        detail.Add(Text(File.ReadAllText(files[index]),13,"Soft",false,true));
        detail.Accept("关闭",null);detail.ShowDialog();
    }
    async void SelectTemplate()
    {
        int choice=Sheet.Choice(this,"DOS 游戏硬盘模板","只影响之后导入的 DOS 程序目录，不替换已有游戏盘。",
            ["内置 FreeDOS(98)","导入本地 DOS 系统 HDI"],settings.Template==""?0:1);
        if(choice<0) return;
        if(choice==0)
        {
            SavePreferences(settings with { Template="",TemplateName="",TemplateDrive="A",Initialization="" });
            Render();return;
        }
        var dialog=new OpenFileDialog { Title="导入本地 DOS 系统硬盘",Filter="PC-98 系统硬盘|*.hdi" };
        if(dialog.ShowDialog(this)!=true) return;
        await Work("准备 DOS 系统模板",async (cancel,progress)=>{
            progress.Report("正在读取 FAT 分区和系统文件…");
            var facts=await Task.Run(()=>DosFacts.Read(dialog.FileName),cancel);
            if(facts.Partitions!=1 || facts.Boot!="ready") throw new IOException("请选择带 DOS 系统和 COMMAND.COM 的单分区 HDI。");
            var sheet=new Sheet(this,"模板初始化","请选择这个 DOS 系统启动后的硬盘盘符。保留必要的驱动初始化，删除原游戏的自启动命令。");
            var drive=Kit.Select(["A:","B:","C:","D:","E:","F:"]);
            sheet.Add(Field("盘符","",drive));
            var startup=sheet.Add(new TextBox { AcceptsReturn=true,Height=150,VerticalScrollBarVisibility=ScrollBarVisibility.Auto,
                TextWrapping=TextWrapping.Wrap,Text=facts.Scripts.GetValueOrDefault("AUTOEXEC.BAT","").TrimEnd('\x1a') }.Space(0,12));
            sheet.Accept("导入模板");
            if(sheet.ShowDialog()!=true) return;
            string id=Files.Key();
            string home=Path.Combine(Files.Home,"templates");
            Directory.CreateDirectory(home);
            progress.Report("正在制作独立模板…");
            await Task.Run(()=>MediaProbe.Export(dialog.FileName,Path.Combine(home,id+".hdi")),cancel);
            SavePreferences(settings with {Template=id,TemplateName=Path.GetFileName(dialog.FileName),
                TemplateDrive=((string)drive.SelectedItem)[..1],Initialization=startup.Text});
        });
    }
    void EditKeys(Game game)
    {
        var sheet=new Sheet(this,"按键映射","选择目标按键后，在键盘上按下要绑定的实体键。按 Esc 取消捕获。");
        var map=new Dictionary<string,int>(game.Keys);
        var keys=new Dictionary<int,string> { [273]="上",[274]="下",[276]="左",[275]="右",[13]="Enter",[32]="空格",
            [27]="Esc",[122]="Z",[120]="X",[304]="Shift",[306]="Ctrl",[256]="数字键盘 0",[264]="数字键盘 8",
            [258]="数字键盘 2",[260]="数字键盘 4",[262]="数字键盘 6" };
        var list=sheet.Add(Stack());
        int active=-1;
        void Redraw()
        {
            list.Children.Clear();
            foreach(var (id,title) in keys)
            {
                string? assigned=map.FirstOrDefault(pair=>pair.Value==id).Key;
                var button=Button(active==id?"请按键…":assigned??"默认",()=>{active=id;Redraw();},null,"Outline").W(148);
                list.Children.Add(Field(title,"",button));
            }
        }
        Redraw();
        sheet.Add(Button("恢复默认",()=>{map.Clear();active=-1;Redraw();},"reset"));
        sheet.AddHandler(Keyboard.PreviewKeyDownEvent,new KeyEventHandler((_,args)=>{
            if(active<0) return;
            var key=args.Key==Key.System?args.SystemKey:args.Key;
            if(key!=Key.Escape)
            {
                foreach(var old in map.Where(p=>p.Value==active).ToArray()) map.Remove(old.Key);
                map[key.ToString()]=active;
            }
            active=-1;args.Handled=true; Redraw();
        }),true);
        sheet.Accept("保存");
        if(sheet.ShowDialog()==true) Update(game with {Keys=map});
    }
}
