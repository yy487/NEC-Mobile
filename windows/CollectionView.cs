using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

internal sealed class Shelves : Panel
{
    int columns;
    const double Gap=16,ItemHeight=225;
    protected override Size MeasureOverride(Size available)
    {
        double width=double.IsFinite(available.Width)?available.Width:760;
        columns=Math.Max(1,(int)((width+Gap)/(208+Gap)));
        double cell=(width+Gap)/columns-Gap;
        foreach(UIElement tile in InternalChildren) tile.Measure(new Size(Math.Max(0,cell),ItemHeight));
        return new Size(width,Math.Ceiling((double)InternalChildren.Count/columns)*(ItemHeight+Gap));
    }
    protected override Size ArrangeOverride(Size finalSize)
    {
        double step=(finalSize.Width+Gap)/columns;
        for(int i=0;i<InternalChildren.Count;i++)
            InternalChildren[i].Arrange(new Rect(i%columns*step,(i/columns)*(ItemHeight+Gap),Math.Max(0,step-Gap),ItemHeight));
        return finalSize;
    }
}

public partial class MainWindow
{
    static readonly (string Start,string End)[] Swatches=[
        ("#305462","#193848"),("#756484","#413E60"),("#8C584B","#533835"),
        ("#587970","#234B46"),("#747B8D","#39435B"),("#93744C","#504634")];

    // Covers are optional. The fallback is drawn at display resolution.
    static Border Poster(Game game,double height,double width=double.NaN,bool latest=false)
    {
        var art=Art.Cover(game,latest);
        var result=new Border { Width=width,Height=height,CornerRadius=new CornerRadius(height<85?8:13),
            ClipToBounds=true,VerticalAlignment=VerticalAlignment.Center };
        if (art!=null)
        {
            result.Background=new ImageBrush(art){Stretch=Stretch.UniformToFill};
            return result;
        }
        var colors=Swatches[Convert.ToInt32(game.Id[..2],16)%Swatches.Length];
        var brush=new LinearGradientBrush((Color)ColorConverter.ConvertFromString(colors.Start),
            (Color)ColorConverter.ConvertFromString(colors.End),42);
        result.Background=brush;
        if (height<85)
        {
            var disk=Icon(game.Disks.Any(d=>d.Hard)?"hard":"disk",height*.45);
            disk.SetValue(System.Windows.Documents.TextElement.ForegroundProperty,Brushes.White);
            result.Child=disk;
            return result;
        }
        var device=Text(game.SystemName,11,null,true);
        device.Foreground=Brushes.White; device.Opacity=.78; device.FontFamily=new FontFamily("Cascadia Mono, Consolas");
        var label=Text(game.Title,21,null,true,true);
        label.Foreground=Brushes.White; label.MaxHeight=63; label.TextTrimming=TextTrimming.CharacterEllipsis;
        var diskArt=Icon(game.Disks.Any(d=>d.Hard)?"hard":"disk",height*.82);
        diskArt.SetValue(System.Windows.Documents.TextElement.ForegroundProperty,Brushes.White);
        diskArt.Opacity=.11; diskArt.HorizontalAlignment=HorizontalAlignment.Right;
        var overlay=new Grid();
        overlay.Children.Add(diskArt.Space(0,0,10));
        var info=Stack(device,label.Space(0,5)).Space(19,15,18,19);
        info.VerticalAlignment=VerticalAlignment.Bottom;
        overlay.Children.Add(info);
        result.Child=overlay;
        return result;
    }

    void Collection()
    {
        string title = route.Page switch { "favorites"=>"我的收藏","88"=>"PC-88","98"=>"PC-98","category"=>route.Id,_=>"全部游戏" };
        var content=new ContentControl { HorizontalContentAlignment=HorizontalAlignment.Stretch,
            VerticalContentAlignment=VerticalAlignment.Stretch };
        var count=Text("",13,"Soft").Space(11,4,0,0);
        var input=new TextBox { FontSize=13,Width=145,Text=query,Padding=new Thickness(0,3,0,3),
            BorderThickness=new Thickness(0),Background=Brushes.Transparent,VerticalContentAlignment=VerticalAlignment.Center };
        var placeholder=Text("搜索游戏",13,"Faint").Space(2); placeholder.IsHitTestVisible=false;
        var shortcut=Text("Ctrl K",11,"Faint").Space(6);
        var searchBox=Surface(Row(Icon("search",16,"Soft").Space(10,0,7),new Grid{Children={input,placeholder}},shortcut.Space(2,0,10)),"Surface",0,9,false);
        searchBox.Height=34;
        searchBox.MouseLeftButtonDown+=(_,_)=>input.Focus();
        search=input;
        void UpdateResults()
        {
            query=input.Text;
            placeholder.Visibility=query=="" ? Visibility.Visible : Visibility.Collapsed;
            shortcut.Visibility=query=="" ? Visibility.Visible : Visibility.Hidden;
            var source=VisibleGames.Where(g=>route.Page switch {
                "favorites"=>g.Favorite, "88"=>g.Platform==88, "98"=>g.Platform==98,"category"=>g.Category==route.Id,_=>true });
            string term=query.Trim();
            if (term.Length!=0)
                source=source.Where(g=>(g.Title+" "+g.Category+" "+g.SystemName+" "+g.Notes).Contains(term,StringComparison.OrdinalIgnoreCase) ||
                    g.Disks.Any(d=>d.Name.Contains(term,StringComparison.OrdinalIgnoreCase)));
            var games=settings.Sort switch {
                "title"=>source.OrderBy(g=>g.Title), "added"=>source.OrderByDescending(g=>g.Added),
                "time"=>source.OrderByDescending(g=>g.Seconds), _=>source.OrderByDescending(g=>g.LastPlay).ThenByDescending(g=>g.Added)
            };
            var items=games.ToList();
            count.Text=items.Count.ToString();
            if(items.Count==0)
            {
                bool empty=term.Length==0 && route.Page!="favorites" && route.Page!="category";
                string heading=term.Length!=0?"没有找到匹配的游戏":route.Page=="favorites"?"还没有收藏":"从一款游戏开始";
                string hint=empty?"拖入 ZIP、磁盘镜像或游戏文件夹，多张软盘可以一起添加。":
                    term.Length!=0?"试试游戏名、分类或磁盘名。":"在游戏详情中点亮星标，就能在这里找到它。";
                var center=Stack();
                center.MaxWidth=485;
                if(!empty) center.Children.Add(Icon(term.Length!=0?"search":"star",34,"Faint").Space(0,0,0,18));
                var h=Text(heading,23,"Ink",true); h.HorizontalAlignment=HorizontalAlignment.Center;
                var help=Text(hint,14,"Soft",false,true); help.TextAlignment=TextAlignment.Center;
                center.Children.Add(h);
                center.Children.Add(help.Space(0,10,0,22));
                var buttons=empty?Row(Button("添加游戏",()=>Pick(false),"plus","Strong"),Button("选择文件夹",()=>Pick(true),"folder","Outline").Space(10)):
                    Row(Button(term.Length!=0?"清除搜索":"前往游戏库",()=>{ if(term!="") input.Clear(); else Go("games"); },null,"Outline"));
                buttons.HorizontalAlignment=HorizontalAlignment.Center;
                center.Children.Add(buttons);
                center.HorizontalAlignment=HorizontalAlignment.Center; center.VerticalAlignment=VerticalAlignment.Center;
                content.Content=center.Space(0,0,0,40);
                return;
            }
            Panel list=settings.Grid ? new Shelves() : Stack();
            foreach (var game in items)
                list.Children.Add(settings.Grid ? Tile(game) : ListItem(game));
            content.Content=Scroll(list.Space(30,0,30,32));
        }
        input.TextChanged+=(_,_)=>UpdateResults();
        input.KeyDown+=(_,e)=>{if(e.Key==Key.Escape) input.Clear();};
        Toolbar.Content=Row(searchBox,Tool("folder","添加文件夹",()=>Pick(true)).Space(10),
            Button("添加游戏",()=>Pick(false),"plus","Strong").Space(5));
        Button gridTool=null!,listTool=null!;
        void View(bool grid)
        {
            if(grid==settings.Grid) return;
            SavePreferences(settings with { Grid=grid });
            UpdateResults(); Motion.Enter(content);
            gridTool.SetResourceReference(BackgroundProperty,settings.Grid?"Active":"Canvas");
            listTool.SetResourceReference(BackgroundProperty,settings.Grid?"Canvas":"Active");
        }
        gridTool=Tool("grid","封面",()=>View(true),settings.Grid);
        listTool=Tool("list","列表",()=>View(false),!settings.Grid);
        var group=Row(gridTool,listTool,
            Tool("sort","排序",()=>{
                string[] order=["recent","added","title","time"];
                int pick=Sheet.Choice(this,"游戏排序","",["最近游玩","最新添加","游戏名称","游玩时长"],Array.IndexOf(order,settings.Sort));
                if(pick>=0) { SavePreferences(settings with {Sort=order[pick]}); UpdateResults(); }
            }).Space(6));
        var heading=Line(Row(Text(title,24,"Ink",true),count),group).Space(32,22,30,20);
        DockPanel.SetDock(heading,Dock.Top);
        Body.Content=new DockPanel {Children={heading,content}};
        UpdateResults();
    }
    Button Tile(Game game)
    {
        var image=new Grid { Height=150 };
        image.Children.Add(Poster(game,150));
        if (game.Pending)
        {
            var badge=Badge("待配置",true).Space(10,10); badge.HorizontalAlignment=HorizontalAlignment.Left;
            badge.VerticalAlignment=VerticalAlignment.Top;
            image.Children.Add(badge);
        }
        var meta=Stack(Text(game.Title,15,"Ink",true),Text(game.Info,12,"Soft").Space(0,4));
        var launch=Tool(game.Pending?"tune":"play",game.Pending?"检查启动环境":"开始游戏",()=>{
            if(game.Pending) Go("detail",game.Id,1); else Play(game);
        });
        var title=Line(meta,launch,game.Favorite?Icon("star",15,"Amber",true).Space(0,0,6):null).Space(2,11);
        var b=Click(Stack(image,title),()=>Go("detail",game.Id),null,game.Title);
        Motion.Lift(b);
        b.Padding=new Thickness(6); b.HorizontalContentAlignment=HorizontalAlignment.Stretch;
        return b;
    }
    Button ListItem(Game game)
    {
        var caption=Stack(Text(game.Title,15,"Ink",true),Text(game.Info+(game.Category==""?"":"   ·   "+game.Category),12,"Soft").Space(0,4));
        var right=Row(game.Pending?Badge("待配置",true):Text(game.TimeText,12,"Soft"),
            Tool("star",game.Favorite?"取消收藏":"收藏",()=>Update(game with {Favorite=!game.Favorite}),game.Favorite).Space(13),
            Tool(game.Pending?"tune":"play","打开游戏",()=>{ if(game.Pending) Go("detail",game.Id,1); else Play(game); }).Space(6));
        var line=Line(caption,right,Poster(game,54,82).Space(0,0,16));
        var b=Click(line,()=>Go("detail",game.Id));
        b.HorizontalContentAlignment=HorizontalAlignment.Stretch;
        return b.Space(0,0,0,3);
    }

    void PageLayout(StackPanel page,bool reset=true)
    {
        var scroll=Scroll(page.Space(34,12,34,34));
        if (!reset && Body.Content is ScrollViewer previous) scroll.ScrollToVerticalOffset(previous.VerticalOffset);
        Body.Content=scroll;
    }
    void ProgressPage()
    {
        var page=Stack(Text("进度",25,"Ink",true).Space(0,10,0,8));
        foreach (var g in Recent)
        {
            var show=Click(Line(Stack(Text(g.Title,16,"Ink",true),Text(g.SystemName+"   ·   "+g.TimeText+"   ·   "+Files.Elapsed(g.Seconds),13,"Soft").Space(0,4)),
                Icon("forward",17,"Faint"),Poster(g,55,86,true).Space(0,0,16)),()=>Go("detail",g.Id));
            show.HorizontalContentAlignment=HorizontalAlignment.Stretch; page.Children.Add(show.Space(0,15,0,5));
            page.Children.Add(SnapshotRows(g));
        }
        if (!Recent.Any()) page.Children.Add(Text("游戏结束后，自动会话和即时存档会显示在这里。",14,"Soft").Space(0,10));
        PageLayout(page);
    }
    static string SlotHint(Game game,StateInfo state) =>
        $"{state.TimeText}   ·   PC-{state.Platform}   ·   "+game.Label(state.Drives.BootHdd?state.Drives.Hdd:state.Drives.A)+
        (state.Drives.Cd==""?"":"   +   CD "+game.Label(state.Drives.Cd));
    Border SnapshotRows(Game game)
    {
        var panel=Stack();
        try
        {
            var states=new States(game);
            var saved=states.Read();
            if(saved.Count==0) panel.Children.Add(Text("还没有存档。在游戏里按 Ctrl+S 快存。",13,"Soft").Space(10,8,0,8));
            foreach(var (slot,state) in saved.OrderBy(x=>x.Key==States.Quick?0.5:x.Key))
            {
                var preview=Art.Read(state.Image(game),200);
                var frame=new Border { Width=80,Height=50,CornerRadius=new CornerRadius(6),
                    Background=preview!=null?new ImageBrush(preview):Brush("Surface") };
                var button=Click(Line(Stack(Text(States.Label(slot),14,"Ink",true),Text(SlotHint(game,state),12,"Soft").Space(0,4)),
                    Icon("play",16,"Soft").Space(10),frame.Space(0,0,14)),()=>Play(game,slot));
                button.HorizontalContentAlignment=HorizontalAlignment.Stretch;
                var remove=Button("删除",()=>{
                    if(StateActions.ConfirmRemoval(this,game,slot,state,false))
                        ChangeState(game,()=>states.Remove(slot,state.Key),"进度已移到回收站，可随时恢复。");
                },"trash");
                remove.SetResourceReference(ForegroundProperty,"Red");
                panel.Children.Add(Line(button,remove.Space(4,0,5)));
            }
            var deleted=states.Removed();
            if(deleted.Count>0)
            {
                panel.Children.Add(Rule().Space(8,6,8,6));
                panel.Children.Add(Line(Text($"回收站 · {deleted.Count} 条进度",13,"Soft"),
                    Button("查看与恢复",()=>ShowRemoved(game,deleted),"undo","Outline")).Space(12,4,7,4));
            }
        }
        catch(Exception ex) { panel.Children.Add(Text("存档索引无法读取 · "+ex.Message,13,"Amber",false,true)); }
        return Surface(panel,"Canvas",7);
    }
}
