using Microsoft.Win32;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

public partial class MainWindow
{
    StackPanel detailBody=Stack();
    void Detail(Game game)
    {
        var page=Stack();
        Toolbar.Content=Row(Tool("star",game.Favorite?"取消收藏":"收藏",()=>Update(game with {Favorite=!game.Favorite}),game.Favorite),
            Tool("pen","编辑游戏名称和分类",()=>EditGame(game)).Space(4),
            Tool("export","备份游戏",()=>ExportBackup(game)).Space(4));
        bool resume=false;
        try { resume=new States(game).HasAuto; } catch { /* The progress panel explains incompatible indexes. */ }
        var launch=game.NeedsDosReview
            ? Button("重新识别并启动",()=>Play(game,-1),"bolt","Strong")
            : Button(resume?"继续游戏":"开始游戏",()=>Play(game,resume?States.Auto:-1),"play","Strong");
        var actions=Row(launch);
        if (resume && !game.NeedsDosReview) actions.Children.Add(Button("重新启动",()=>Play(game,-1),"reset","Outline").Space(8));
        if (game.Pending) actions.Children.Add(Button("检查盘位",()=>Go("detail",game.Id,1),"tune").Space(6));
        var hero=Stack(Text(game.Title,26,"Ink",true,true),
            Text($"{game.Info}   ·   {Files.Elapsed(game.Seconds)}"+(game.Category!=""?"   ·   "+game.Category:""),13,"Soft").Space(0,7),
            actions.Space(0,20));
        page.Children.Add(Line(hero,null,Poster(game,137,214).Space(0,0,24)).Space(0,11,0,23));
        string[] names=["概览","磁盘","配置","资料"];
        var tabs=Row();
        for(int i=0;i<names.Length;i++)
        {
            int t=i;
            var tab=Button(names[t],()=>Go("detail",game.Id,t));
            tab.Padding=new Thickness(20,7,20,7);
            if(route.Tab==t) {
                tab.SetResourceReference(BackgroundProperty,"Active");
                tab.SetResourceReference(ForegroundProperty,"Accent");
                tab.FontWeight=FontWeights.SemiBold;
            }
            tabs.Children.Add(tab.Space(0,0,5));
        }
        page.Children.Add(tabs);
        page.Children.Add(Rule().Space(0,12,0,3));
        var layout=page;
        detailBody=page=Stack();
        layout.Children.Add(page);
        switch(route.Tab)
        {
            case 1: MediaTab(page,game); break;
            case 2: ConfigTab(page,game); break;
            case 3: FilesTab(page,game); break;
            default:
                page.Children.Add(Section("启动环境"));
                var env=Stack(Line(Text(game.StartupLabel==""?"现有盘位":game.StartupLabel,14,"Ink",true,true),
                    Badge(game.Pending?"待确认":game.Manual?"手动":"已配置",game.Pending).Space(10)));
                env.Children.Add(Text(DriveText(game),13,"Soft",false,true).Space(0,9));
                if(game.SuggestMouse) env.Children.Add(Text("检测到鼠标驱动，建议启用鼠标。",12,"Accent").Space(0,7));
                page.Children.Add(Surface(env));
                page.Children.Add(Section("游戏进度"));
                page.Children.Add(SnapshotRows(game));
                if(game.Notes!="") { page.Children.Add(Section("笔记")); page.Children.Add(Text(game.Notes,14,"Soft",false,true)); }
                break;
        }
        PageLayout(layout);
    }

    static string DriveText(Game g) => "软驱 A   "+g.Label(g.Boot.A)+"       软驱 B   "+g.Label(g.Boot.B)+
        (g.Boot.Hdd!=""?"       硬盘   "+g.Label(g.Boot.Hdd):"")+
        (g.Boot.Cd!=""?"       CD-ROM   "+g.Label(g.Boot.Cd):"");
    void EditGame(Game game)
    {
        var sheet=new Sheet(this,"编辑游戏");
        sheet.Add(Text("名称",13,"Soft"));
        var name=sheet.Add(new TextBox {Text=game.Title,MaxLength=120}.Space(0,6,0,16));
        sheet.Add(Text("分类",13,"Soft"));
        var category=sheet.Add(new TextBox {Text=game.Category,MaxLength=40}.Space(0,6));
        sheet.Accept("保存");
        if(sheet.ShowDialog()==true && name.Text.Trim()!="")
            Update(game with { Title=name.Text.Trim(), Category=category.Text.Trim() });
    }
    void MediaTab(StackPanel page,Game game)
    {
        var floppies=game.Disks.Where(d=>!d.Hard).ToList();
        var hd=game.Disks.Where(d=>d.Hard).ToList();
        var panel=Stack();
        ComboBox Drive(string label,List<Disk> disks,string file)
        {
            var select=Kit.Select(new[]{"空"}.Concat(disks.Select(d=>d.Name)),disks.FindIndex(d=>d.File==file)+1,312);
            panel.Children.Add(Field(label,"",select)); return select;
        }
        var a=Drive("软驱 A",floppies,game.Boot.A);
        var b=Drive("软驱 B",floppies,game.Boot.B);
        var h=game.Platform==98?Drive("硬盘",hd,game.Boot.Hdd):null;
        ComboBox? cd=null;
        if(game.Platform==98 && game.Cds.Count>0)
        {
            cd=Kit.Select(new[]{"空"}.Concat(game.Cds.Select(d=>$"{d.Name} · {d.Tracks} 轨")),
                game.Cds.FindIndex(d=>d.Cue==game.Boot.Cd)+1,312);
            panel.Children.Add(Field("CD-ROM","IDE 次通道主设备 · 只读",cd));
        }
        var boot=Kit.Select(["从软盘启动","从硬盘启动"],game.Boot.BootHdd?1:0,312);
        if(game.Platform==98) panel.Children.Add(Field("启动设备","",boot));
        static string FileOf(ComboBox? combo,List<Disk> list)=>combo!=null && combo.SelectedIndex>0?list[combo.SelectedIndex-1].File:"";
        void Apply()
        {
            try
            {
                var drives=new Drives(FileOf(a,floppies),FileOf(b,floppies),FileOf(h,hd),game.Platform==98 && boot.SelectedIndex==1)
                    { Cd=cd is { SelectedIndex: >0 } ? game.Cds[cd.SelectedIndex-1].Cue : "" };
                drives.Validate(game);
                Update(game with { Boot=drives, Manual=true, Pending=false, Startup="使用现有盘位" });
                Notify("已保存，重新启动时生效。继续游戏会沿用存档盘位。");
            }
            catch(Exception ex) { Sheet.Explain(this,"请检查盘位",ex.Message); }
        }
        page.Children.Add(Section("启动环境与盘位"));
        if (game.StartupLabel!="")
            page.Children.Add(Surface(Text(game.StartupLabel,13,game.Pending?"Amber":"Accent",false,true),game.Pending?"Warn":"Tint",12,10,false).Space(0,0,0,12));
        panel.Children.Add(Rule());
        panel.Children.Add(Line(Text("手动选择只影响下次重新启动。",12,"Soft",false,true),
            Row(Button("自动配盘",()=>Recognize(game),"bolt","Outline"),Button("保存盘位",Apply,null,"Strong").Space(8))));
        page.Children.Add(Surface(panel));
        var actions=Row(Button("追加磁盘",()=>Pick(false,game),"plus","Outline"),
            Tool("folder","从文件夹补盘",()=>Pick(true,game)).Space(5));
        if (game.Platform==98)
        {
            actions.Children.Add(Button("内置磁盘",()=>Blank(game),"disk").Space(6));
            actions.Children.Add(Button("准备启动环境",()=>ChooseDos(game),"tune").Space(4));
        }
        page.Children.Add(Line(Text("游戏磁盘",16,"Ink",true),actions).Space(0,25,0,12));
        var list=Stack();
        foreach (var d in game.Disks)
        {
            string device=d.File==game.Boot.A?"软驱 A":d.File==game.Boot.B?"软驱 B":d.File==game.Boot.Hdd?"硬盘":"";
            var count=new FileInfo(game.PathFor(d.File));
            string capacity=count.Exists?"   ·   占用 "+Files.Size(count.Length):"   ·   文件缺失";
            var name=Stack(Text(d.Name,14,"Ink",true),Text((d.Role!=""?d.Role+"   ·   ":"")+d.Caption+capacity,12,"Soft").Space(0,5));
            var commands=Row(device==""?null:Badge(device),Tool("export","导出完整磁盘",()=>ExportDisk(game,d)).Space(12));
            list.Children.Add(Line(name,commands,Icon(d.Hard?"hard":"disk",20,"Soft").Space(0,0,14)).Space(0,9,0,9));
        }
        foreach(var disc in game.Cds)
        {
            var name=Stack(Text(disc.Name,14,"Ink",true),
                Text($"CUE/BIN · {disc.Tracks} 轨 · {Files.Size(disc.Bytes)} · 只读",12,"Soft").Space(0,5));
            list.Children.Add(Line(name,Badge(disc.Cue==game.Boot.Cd?"CD-ROM":"备用光盘"),Icon("disk",20,"Soft").Space(0,0,14)).Space(0,9,0,9));
        }
        page.Children.Add(Surface(list));
        page.Children.Add(Section("启动诊断"));
        page.Children.Add(Surface(Text(game.Diagnosis.Length>0?game.Diagnosis:"请点击自动配盘，重新分析磁盘。",13,"Soft",false,true),"Surface",16,12,false));
    }

    async void Recognize(Game game) => await RecheckDrives(game);

    async Task<Game?> RecheckDrives(Game game)
    {
        Game? prepared=null;
        await Work("自动识别",async (cancel,progress)=>{
            using var lease=game.Lease();
            progress.Report("检查磁盘目录、启动脚本与设备配置…");
            var next=await Task.Run(()=>DiskInventory.Analyze(game,game.Folder,settings.Level,true,cancel),cancel);
            next.Save();
            prepared=next;
            Notify(next.Pending?"已更新诊断，请确认启动环境。":"启动盘位已更新。");
        });
        return prepared;
    }
    async void Blank(Game game)
    {
        int option=Sheet.Choice(this,"添加内置磁盘","每次添加都会建立独立的可写副本。",["空白用户盘 · FAT12 1.2 MB","DOS 维护工具盘","FreeDOS(98) 启动盘"]);
        if(option<0) return;
        string name=new[]{"用户盘 "+(1+game.Disks.Count(d=>d.User)), "维护工具盘","FreeDOS(98) 启动盘"}[option];
        await Work("添加内置磁盘",async (cancel,progress)=>{
            using var lease=game.Lease();
            progress.Report("正在准备"+name+"…");
            var template= new[]{"fat12-1200-v2.fdi","freedos-tools-v2.fdi","freedos-v2.fdi"}[option];
            var disk=await Task.Run(()=>MediaProbe.Prepare(Files.Asset(template),name,
                game.Folder,settings.Level).Single(),cancel);
            (game with { Disks=[..game.Disks,disk with { Role=name, Generated=new[]{"save","tools","boot"}[option] }] }).Save();
        });
    }
    async void ChooseDos(Game game)
    {
        var candidates=game.Disks.Where(d=>d.Generated is "" or "installer" && !d.User).ToList();
        if (candidates.Count==0) { Notify("需要一张游戏数据盘或安装盘。"); return; }
        int choice=Sheet.Choice(this,"选择数据盘","从软盘的安装程序建立独立目标硬盘，或为已安装的程序制作启动副本。",candidates.Select(d=>d.Name).ToArray());
        if(choice<0) return;
        var source=candidates[choice];
        var facts=DosFacts.Read(game.PathFor(source.File));
        var entries=facts.Programs.Where(p=>!DiskInventory.Driver(p) && p!="NECMOB/START.BAT" && p!="AUTOEXEC.BAT")
            .OrderByDescending(DiskInventory.Installer).ToArray();
        if(entries.Length==0) { Sheet.Explain(this,"没有找到游戏程序","这张盘没有可识别的 DOS 入口，请使用现有盘位或选择其他盘。"); return; }
        int pick=Sheet.Choice(this,"选择启动文件","游戏程序只会在模拟器内运行。",entries);
        if(pick<0) return;
        string entry=entries[pick];
        bool installer=DiskInventory.Installer(entry) && !source.Hard;
        if(installer && !Sheet.Confirm(this,"安装到新硬盘","FreeDOS 启动后，请在模拟器中选择 A: 为安装目标。安装盘会放入第一软驱 B:，可在游戏内换盘。完成后再次选择准备启动环境，从安装目标硬盘中选择游戏程序。","准备独立硬盘")) return;
        await Work("准备启动环境",async (cancel,progress)=>{
            using var lease=game.Lease();
            progress.Report("正在创建独立启动副本…");
            var disk=await Task.Run(()=>DosGame.Startup(game.Folder,settings.Level,source,entry,installer,cancel),cancel);
            var drives=(disk.Hard ? new Drives(installer?source.File:"","",disk.File,true) :
                new Drives(disk.File,source.Hard?"":source.File,source.Hard?source.File:"",false)) with { Cd=game.Boot.Cd };
            (game with { Disks=[..game.Disks,disk],Boot=drives,Manual=true,Pending=false,
                Startup=installer?"安装到 A: 目标硬盘 · "+entry:"FreeDOS(98) · "+entry }).Save();
            Notify("已准备完成。请重新启动游戏。");
        });
    }
    void ConfigTab(StackPanel page,Game game)
    {
        var m=game.Machine;
        var machine=Kit.Select(["PC-88  ·  M88","PC-98  ·  NP2kai"],game.Platform==88?0:1);
        var mode=new ComboBox{Width=215};
        var board=new ComboBox{Width=215};
        string advanced=m.Advanced;
        var aspect=Kit.Select(["4:3","原始像素比例","填满窗口","整数缩放"],Array.IndexOf(MachineOptions.Ratios,m.Aspect));
        int[] sizes=[1,3,7,11,13,16,32,64,120];
        var memory=Kit.Select(sizes.Select(n=>n+" MB"),Array.IndexOf(sizes,m.Memory));
        var mouse=Switch(m.Mouse);
        var beep=Switch(m.Beep);
        var midi=Switch(m.Midi);
        var fast=Switch(m.HighClock);
        var wait=Switch(m.Wait);
        var fonts98=game.Fonts.Where(f=>string.IsNullOrEmpty(f.Pc88Target)).ToList();
        var font=Kit.Select(new[] {"内置 FONT.ROM"}.Concat(fonts98.Select(f=>f.Name)),fonts98.FindIndex(f=>f.File==m.Font)+1);
        var font98Row=Row(font,Tool("plus","导入字库",()=>ImportFont(game)).Space(4));
        string machineHint=game.MachineHint;
        var reason=Text(machineHint,13,"Soft",false,true);
        var pc88Panel=Stack();
        var selected88=new Dictionary<string,string>(game.Pc88Fonts);
        void FontRows()
        {
            pc88Panel.Children.Clear();
            pc88Panel.Children.Add(Section("PC-88 字库"));
            var group=Stack();
            foreach(var (target,size) in Pc88Fonts.Slots)
            {
                var choices=game.Fonts.Where(f=>f.Pc88Target==target).ToList();
                string label=target switch { "kanji1.rom"=>"第一汉字库","kanji2.rom"=>"第二汉字库","font.rom"=>"文本字形",_=>"80SR 假名字形" };
                string fallback=target switch { "font.rom"=>"从 kanji1.rom 读取","font80sr.rom"=>"使用默认字形",_=>"内置 "+target };
                int choice=choices.FindIndex(f=>f.File==selected88.GetValueOrDefault(target))+1;
                var combo=Kit.Select(choices.Select((f,i)=>$"{f.Name} · 自定义 {i+1}").Prepend(fallback),choice,202);
                combo.SelectionChanged+=(_,_)=>{
                    if(combo.SelectedIndex>0) selected88[target]=choices[combo.SelectedIndex-1].File;
                    else selected88.Remove(target);
                };
                void AddFont()
                {
                    var picker=new OpenFileDialog {Title=$"为本游戏导入 {target}",Filter="字库文件|*.rom;*.bin;*.fnt|所有文件|*.*"};
                    if(picker.ShowDialog(this)!=true) return;
                    try
                    {
                        var info=new FileInfo(picker.FileName);
                        if(Pc88Fonts.Slots.ContainsKey(info.Name) && !target.Equals(info.Name,StringComparison.OrdinalIgnoreCase))
                            throw new IOException("请在 "+info.Name.ToLowerInvariant()+" 对应的行导入。");
                        var imported=Pc88Fonts.Import(new InputFile(info.Name,info.Length,info.OpenRead),game.Folder,target);
                        var active=new Dictionary<string,string>(game.Pc88Fonts) { [target]=imported.File };
                        var next=game with { Fonts=[..game.Fonts,imported], Pc88Fonts=active };
                        if(!Update(next,false)) return;
                        game=next; selected88[target]=imported.File; FontRows();
                        Notify("已导入 "+target+"，下次打开游戏生效。");
                    }
                    catch(Exception ex) { Sheet.Explain(this,"字库未导入",ex.Message); }
                }
                group.Children.Add(Field(label,$"{target}  ·  {size/1024} KiB",Row(combo,Button("导入",AddFont,"import","Outline").Space(8))));
            }
            group.Children.Add(Rule());
            group.Children.Add(Line(Text("仅对这款游戏生效，原文件保持不变。",12,"Soft",false,true),
                Button("恢复内置字库",()=>{
                    var next=game with { Pc88Fonts=[] };
                    if(!Update(next,false)) return;
                    game=next; selected88.Clear(); FontRows(); Notify("下次打开游戏将使用内置字库。");
                },"reset")));
            pc88Panel.Children.Add(Surface(group));
        }
        FontRows();
        var config=Stack();
        string[] boards=[];
        void Refresh()
        {
            bool m88=machine.SelectedIndex==0;
            bool initial=m88==(game.Platform==88);
            string[] modes=m88?MachineGuess.BasicModes:["标准  ·  4 倍频","快速  ·  8 倍频","高速  ·  16 倍频"];
            pc88Panel.Visibility=m88?Visibility.Visible:Visibility.Collapsed;
            boards=m88?["OPNA","OPN"]:MachineOptions.Boards;
            mode.ItemsSource=modes; mode.SelectedIndex=initial?Math.Clamp(m.Mode,0,modes.Length-1):0;
            board.ItemsSource=boards; board.SelectedIndex=initial?Math.Max(0,Array.IndexOf(boards,m.Board)):0;
            config.Children.Clear();
            config.Children.Add(Field(m88?"BASIC 模式":"CPU 时钟","",mode));
            if (m88)
            {
                config.Children.Add(Field("8 MHz 模式","关闭时使用 4 MHz",fast));
                config.Children.Add(Field("软驱等待","兼容依赖软盘时序的程序",wait));
            }
            else {
                config.Children.Add(Field("扩展内存","根据程序需求选择，增加内存会使存档变大。",memory));
                config.Children.Add(Field("字库","优先使用游戏自带的有效字库。",font98Row));
            }
            config.Children.Add(Field("音源板","",board));
        }
        // Each row owns its control. Keep it when the machine selector changes.
        void Rebuild()
        {
            foreach (var row in config.Children.OfType<DockPanel>()) row.Children.Clear();
            Refresh();
        }
        Refresh();
        machine.SelectionChanged+=(_,_)=>{machineHint=reason.Text="手动选择机型"; Rebuild();};
        async void Detect()
        {
            try
            {
                var guess=await Task.Run(()=>MachineDetection.Scan(game));
                if(!reason.IsLoaded) return;
                machine.SelectedIndex=guess.Platform==88?0:1;
                if(guess.Platform==88) mode.SelectedIndex=guess.Mode;
                machineHint=reason.Text=guess.Reason;
                Notify($"识别为 {guess.Label}，保存配置后生效。");
            }
            catch(Exception ex) { Sheet.Explain(this,"无法识别机型",ex.Message); }
        }
        page.Children.Add(Section("机器配置"));
        page.Children.Add(Surface(Stack(Line(Text("机型",14,"Ink",true),Row(machine,Button("自动识别",Detect,"bolt","Outline").Space(8))),
            reason.Space(0,6,0,5),config,
            Field("画面比例","",aspect),
            Field("高级配置","机型、显示时序、音源和混音器。",Button("高级设置",()=>{
                advanced=MachineOptions.Edit(this,machine.SelectedIndex==0?88:98,advanced);
            },"tune","Outline")),
            Field("蜂鸣器","",beep),Field("MIDI","使用内置 TimGM6mb 音色。",midi),Field("鼠标","将游戏画面内的移动和点击发送给模拟器。",mouse))));
        page.Children.Add(pc88Panel);
        page.Children.Add(Line(Text("设置在重新启动后生效。继续进度会恢复原配置。",12,"Soft",false,true),
            Button("保存配置",()=>{
                int platform=machine.SelectedIndex==0?88:98;
                var next=game with { Platform=platform,MachineHint=machineHint,Pc88Fonts=selected88,Machine=new Machine {
                    Mode=mode.SelectedIndex,Board=boards[board.SelectedIndex],Memory=sizes[memory.SelectedIndex],
                    Font=font.SelectedIndex>0?fonts98[font.SelectedIndex-1].File:"",
                    Advanced=advanced,Aspect=MachineOptions.Ratios[aspect.SelectedIndex],
                    Beep=beep.IsChecked==true, Mouse=mouse.IsChecked==true, Midi=midi.IsChecked==true,
                    HighClock=fast.IsChecked==true,Wait=wait.IsChecked==true } };
                if(game.Platform!=platform)
                {
                    var floppy=next.Disks.Where(d=>d.Generated=="" && !d.User && d.Format is ("D88" or "88D")).ToList();
                    next=platform==88 && floppy.Count>0
                        ? next with { Boot=Drives.Arrange(floppy), Pending=false, Startup="PC-88 原盘启动", Manual=false }
                        : next with {Pending=true,Startup="机型已更改，请重新确认盘位。"};
                }
                Update(next); Notify("配置已保存。");
            },null,"Strong")).Space(0,15));
        page.Children.Add(Section("按键映射"));
        page.Children.Add(Surface(Field("自定义键盘","仅应用到当前游戏。",Button("设置按键",()=>EditKeys(game),"keyboard","Outline"))));
    }
    void ImportFont(Game game)
    {
        var picker=new OpenFileDialog { Title="选择 PC-98 字库",Filter="PC-98 字库|*.rom;*.bmp" };
        if(picker.ShowDialog(this)!=true) return;
        try
        {
            var info=new FileInfo(picker.FileName);
            var font=GameFonts.Add(new InputFile(info.Name,info.Length,info.OpenRead),game.Folder);
            Update(game with { Fonts=[..game.Fonts,font],Machine=game.Machine with {Font=font.File} });
            Notify("已选用 "+font.Name+"，重新启动时生效。");
        }
        catch(Exception ex) { Sheet.Explain(this,"字库不可用",ex.Message); }
    }
    void FilesTab(StackPanel page,Game game)
    {
        page.Children.Add(Section("游戏资料"));
        var notes=new TextBox { Text=game.Notes,AcceptsReturn=true,TextWrapping=TextWrapping.Wrap,Height=110,
            VerticalScrollBarVisibility=ScrollBarVisibility.Auto, MaxLength=4096 };
        page.Children.Add(Line(Text(game.Source==""?"从备份还原":game.Source,13,"Soft",false,true),
            Row(Button("选择封面",()=>SetCover(game),"album","Outline"),Button("编辑资料",()=>EditGame(game),"pen").Space(6))));
        page.Children.Add(Section("笔记"));
        page.Children.Add(notes);
        page.Children.Add(Button("保存笔记",()=>{Update(game with { Notes=notes.Text });Notify("已保存。");},null,"Outline").Space(0,10));
        page.Children.Add(Section("截图相册"));
        string folder=Path.Combine(game.Folder,"album");
        string[] photos=Directory.Exists(folder)?Directory.GetFiles(folder,"*.png").OrderByDescending(x=>x).ToArray():[];
        if(photos.Length==0) page.Children.Add(Text("游戏时按 Ctrl+Shift+S 保存画面。",13,"Soft"));
        var album=new WrapPanel();
        foreach(string image in photos)
        {
            var preview=Art.Read(image,360);
            if(preview!=null)
                album.Children.Add(Click(new Image{Source=preview,Width=200,Height=125},()=>Photo(game,image),null,"查看截图"));
        }
        page.Children.Add(album);
        page.Children.Add(Section("管理"));
        page.Children.Add(Surface(Field("从游戏库移除","保留所有磁盘、截图和进度，可在管理页恢复。",Button("归档",()=>{
            if(!Sheet.Confirm(this,"归档这款游戏？","所有存档和磁盘会保留。可以在管理页随时恢复。","归档")) return;
            Update(game with {Archived=true},false); Go("games");
        },"archive","Outline"))));
    }
    void Photo(Game game,string file)
    {
        var sheet=new Sheet(this,"游戏截图","",Math.Min(820,ActualWidth-60));
        sheet.Add(new Image { Source=Art.Read(file,1200), MaxHeight=400 });
        sheet.Add(Row(Button("用作封面",()=>{sheet.Close(); SetCover(game,file);},"album","Outline"),
            Button("导出截图",()=>{
                var dialog=new SaveFileDialog { FileName=Path.GetFileName(file), Filter="PNG 图片|*.png" };
                if(dialog.ShowDialog(sheet)==true)
                    try { File.Copy(file,dialog.FileName,false); sheet.Close(); Notify("已导出截图。"); }
                    catch(Exception ex) { Sheet.Explain(sheet,"未导出",ex.Message); }
            },"export").Space(8)).Space(0,18));
        sheet.ShowDialog();
    }
    void SetCover(Game game,string? file=null)
    {
        if(file==null)
        {
            var dialog=new OpenFileDialog{Filter="封面图片|*.png;*.jpg;*.jpeg;*.bmp"};
            if(dialog.ShowDialog(this)!=true) return;
            file=dialog.FileName;
        }
        try
        {
            if(new FileInfo(file).Length>(16<<20)) throw new IOException("封面图片需小于 16 MB。");
            var art=Art.Read(file,960) ?? throw new IOException("无法读取这张图片。");
            string name="cover-"+Files.Key()+".png";
            States.Png(art,game.PathFor(name));
            Update(game with {Cover=name});
        }
        catch(Exception ex) { Sheet.Explain(this,"无法设置封面",ex.Message); }
    }
}
