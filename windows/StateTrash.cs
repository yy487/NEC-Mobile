using System.IO;

namespace NEC.Desktop;

internal sealed partial class States
{
    string Trash => Path.Combine(Folder,"removed");
    string Marker(string key)
    {
        if (!Guid.TryParseExact(key,"N",out _)) throw new InvalidDataException("进度编号无效。");
        return Path.Combine(Trash,key+".json");
    }
    RemovedState Removal(string key)
    {
        var item=Files.Read<RemovedState>(Marker(key));
        if(item.Slot is <0 or >Last || item.State==null || item.State.Key!=key || item.State.Format!=1 ||
            item.State.Platform is not (88 or 98) || item.State.Drives==null || item.State.Machine==null)
            throw new InvalidDataException("回收站记录无效。");
        return item;
    }
    public List<RemovedState> Removed()
    {
        if(!Directory.Exists(Trash)) return [];
        var live=Read().Values.Select(x=>x.Key).ToHashSet(StringComparer.OrdinalIgnoreCase);
        return Directory.EnumerateFiles(Trash,"*.json").Select(path=>Path.GetFileNameWithoutExtension(path))
            .Where(key=>!live.Contains(key)).Select(Removal).OrderByDescending(s=>s.RemovedAt).ToList();
    }
    // Commit the recovery pointer before removing the live pointer. A live
    // slot always wins if the process stops between the two atomic writes.
    void Retain(int slot,StateInfo state)
    {
        Directory.CreateDirectory(Trash);
        Files.Write(Marker(state.Key),new RemovedState(slot,state,DateTimeOffset.Now));
    }
    public void Remove(int slot,string key)
    {
        var entries=Read();
        if(!entries.Remove(slot,out var state) || state.Key!=key)
            throw new IOException("进度已经更新，请刷新后重新选择。");
        if(entries.Values.Any(s=>s.Key==key)) throw new IOException("该进度还被其他槽位使用。");
        Retain(slot,state);
        Files.Write(Index,entries);
    }
    public void Recover(string key,string? expected)
    {
        var item=Removal(key);
        var entries=Read();
        if(entries.Values.Any(s=>s.Key==key) || entries.GetValueOrDefault(item.Slot)?.Key!=expected)
            throw new IOException("原槽位已经更新，请刷新后重新选择。");
        if(!File.Exists(Path.Combine(Folder,key,"machine.sav"))) throw new IOException("存档文件已缺失。");
        if(entries.TryGetValue(item.Slot,out var displaced)) Retain(item.Slot,displaced);
        entries[item.Slot]=item.State;
        Files.Write(Index,entries);
        File.Delete(Marker(key));
    }
    public void Purge(string key)
    {
        var removed=Removal(key);
        if(Read().Values.Any(s=>s.Key.Equals(key,StringComparison.OrdinalIgnoreCase)))
            throw new IOException("该进度仍在使用。");
        string dir=Path.Combine(Folder,removed.State.Key);
        if((File.GetAttributes(Folder)|File.GetAttributes(Trash)).HasFlag(FileAttributes.ReparsePoint))
            throw new IOException("无法清理链接目录。");
        if(Directory.Exists(dir))
        {
            if(File.GetAttributes(dir).HasFlag(FileAttributes.ReparsePoint))
                throw new IOException("无法清理链接目录。");
            foreach(string name in new[]{"machine.sav","machine.sav.midi","frame.png"})
                File.Delete(Path.Combine(dir,name));
            if(!Directory.EnumerateFileSystemEntries(dir).Any()) Directory.Delete(dir,false);
        }
        File.Delete(Marker(key));
    }
}
