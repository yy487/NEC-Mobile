using System.Windows;
using static NEC.Desktop.Kit;

namespace NEC.Desktop;

internal static class StateActions
{
    public static bool ConfirmRemoval(Window owner,Game game,int slot,StateInfo item,bool playing)
    {
        var detail=$"《{game.Title}》  ·  {item.TimeText}\n\n只移除这一条进度，游戏内保存在磁盘上的记录不变。可从游戏详情的回收站恢复。";
        if(playing && slot==States.Auto) detail+="\n\n退出播放器时会另外保存新的自动会话。";
        return Sheet.Confirm(owner,"删除「"+States.Label(slot)+"」？",detail,"移到回收站");
    }
}

public partial class MainWindow
{
    void ChangeState(Game game,Action update,string message)
    {
        try
        {
            using var lease=game.Lease();
            update();
            Render();
            Notify(message);
        }
        catch(Exception ex) {Sheet.Explain(this,"无法更新进度",ex.Message);}
    }
    void ShowRemoved(Game game,List<RemovedState> deleted)
    {
        var sheet=new Sheet(this,"进度回收站","《"+game.Title+"》  ·  已删除的进度不参与自动轮换，也不会打包进游戏备份。",595);
        var states=new States(game);
        var saved=states.Read();
        foreach(var item in deleted)
        {
            var label=States.Label(item.Slot);
            var key=item.State.Key;
            var existing=saved.GetValueOrDefault(item.Slot);
            var restore=Button("恢复",()=>{
                if(existing!=null && !Sheet.Confirm(sheet,"恢复到「"+label+"」？",
                    "这个位置已有 "+existing.TimeText+" 的进度。恢复时会先将当前记录移到回收站。","恢复并保留当前记录")) return;
                sheet.Close();
                ChangeState(game,()=>states.Recover(key,existing?.Key),"已恢复「"+label+"」。");
            },"undo","Outline");
            var purge=Button("永久删除",()=>{
                if(!Sheet.Confirm(sheet,"永久删除「"+label+"」？",
                    $"《{game.Title}》 · {item.State.TimeText}\n\n将永久删除这份即时状态和缩略图。之后无法从回收站恢复。游戏磁盘和其他进度不受影响。","永久删除")) return;
                sheet.Close();
                ChangeState(game,()=>states.Purge(key),"已永久删除这条进度。");
            });
            purge.SetResourceReference(ForegroundProperty,"Red");
            sheet.Add(Field(label,item.State.TimeText,Row(restore,purge.Space(6))));
        }
        sheet.ShowDialog();
    }
}
