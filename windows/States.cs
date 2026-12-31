using System.IO;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace NEC.Desktop;

// All session files are relative to a private game directory. The renderer
// always freezes the frame before it travels to the UI thread.
internal record StateInfo(string Key, int Platform, Machine Machine, Drives Drives, DateTimeOffset At, int Format = 1)
{
    public string Relative => Path.Combine("states", Key, "machine.sav");
    public string Image(Game game) => Path.Combine(game.Folder, "states", Key, "frame.png");
    public string TimeText => At.ToLocalTime().ToString("yyyy/MM/dd  HH:mm");
}

internal record RemovedState(int Slot,StateInfo State,DateTimeOffset RemovedAt);
internal sealed partial class States(Game game)
{
    public const int Auto=0, Quick=7, Restart=8, Undo=9, Rewind=12, Last=17;
    public static string Label(int slot) => slot switch {
        Auto => "自动会话", Quick => "快速存档", Restart => "重启前",
        >= Undo and < Rewind => $"撤销 {slot-Undo+1}", >= Rewind => $"倒带 {slot-Rewind+1}",
        _ => $"存档 {slot:00}"
    };
    string Folder => Path.Combine(game.Folder,"states");
    string Index => Path.Combine(Folder,"slots.json");
    public Dictionary<int,StateInfo> Read()
    {
        var entries = File.Exists(Index) ? Files.Read<Dictionary<int,StateInfo>>(Index) : [];
        foreach (var (slot,state) in entries)
        {
            if (slot is < 0 or > Last || state == null || !Guid.TryParseExact(state.Key,"N",out _) ||
                state.Format != 1 || state.Platform is not (88 or 98) || state.Drives == null || state.Machine == null)
                throw new InvalidDataException("存档索引版本不兼容，未修改原文件。");
        }
        return entries;
    }
    public StateInfo At(int slot)
    {
        if (!Read().TryGetValue(slot,out var state) || !File.Exists(Path.Combine(game.Folder,state.Relative)))
            throw new IOException("这个位置没有可用存档。");
        return state;
    }
    public bool HasAuto => Read().TryGetValue(Auto,out var state) && File.Exists(Path.Combine(game.Folder,state.Relative));

    public static void Png(BitmapSource frame,string dest)
    {
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(frame));
        using var output = new FileStream(dest,FileMode.CreateNew,FileAccess.Write,FileShare.None);
        encoder.Save(output);
    }

    // Called on the session thread, after the core is fully initialized.
    // The only commit point is a replacement of the small slot index.
    public void Save(int slot, Drives drives, BitmapSource? frame, bool freshBoot=false)
    {
        if (slot is < 0 or > Last) throw new ArgumentOutOfRangeException(nameof(slot));
        var entries = Read();
        Directory.CreateDirectory(Folder);
        string key = Files.Key();
        string stage = Path.Combine(Folder, ".part-" + key);
        Directory.CreateDirectory(stage);
        try
        {
            var state = new StateInfo(key,game.Platform,game.Machine,drives,DateTimeOffset.Now);
            string path = Path.Combine("states", ".part-" + key, "machine.sav");
            if (SessionApi.nec_save(path) == 0 || !File.Exists(Path.Combine(game.Folder,path)))
                throw new IOException("内核没有完成存档，已保留原有进度。");
            if (frame != null) Png(frame, Path.Combine(stage,"frame.png"));
            Directory.Move(stage, Path.Combine(Folder,key));
            var old = entries.Values.Select(x => x.Key).ToList();
            void Shift(int start, int end)
            {
                for (int i = end; i > start; --i)
                {
                    if (entries.TryGetValue(i-1,out var previous)) entries[i]=previous;
                    else entries.Remove(i);
                }
            }
            if (slot == Undo) Shift(Undo,Rewind-1);
            if (slot == Rewind) Shift(Rewind,Last);
            if (slot==Auto && freshBoot && entries.TryGetValue(Auto,out var previousSession))
                entries[Restart]=previousSession;
            if (slot is >= 1 and <= Quick && entries.TryGetValue(slot,out var replaced))
            {
                Shift(Undo,Rewind-1);
                entries[Undo]=replaced;
            }
            entries[slot]=state;
            Files.Write(Index,entries);
            foreach (string orphan in old.Except(entries.Values.Select(x => x.Key)))
            {
                string retired = Path.Combine(Folder,orphan);
                try
                {
                    if (File.Exists(Marker(orphan)) || !Directory.Exists(retired) || File.GetAttributes(retired).HasFlag(FileAttributes.ReparsePoint)) continue;
                    foreach (string file in new[] { "machine.sav","machine.sav.midi","frame.png" })
                        File.Delete(Path.Combine(retired,file));
                    Directory.Delete(retired,false);
                }
                catch (Exception e) when (e is IOException or UnauthorizedAccessException) { /* A retained snapshot is safe. */ }
            }
        }
        finally { Files.RemoveStage(Folder,stage); }
    }
}

internal static class Art
{
    public static BitmapSource? Read(string? path,int width = 600)
    {
        if (string.IsNullOrEmpty(path) || !File.Exists(path)) return null;
        try
        {
            using var stream = File.OpenRead(path);
            var source = new BitmapImage();
            source.BeginInit();
            source.CreateOptions = BitmapCreateOptions.IgnoreColorProfile;
            source.CacheOption = BitmapCacheOption.OnLoad;
            source.DecodePixelWidth = width;
            source.StreamSource = stream;
            source.EndInit();
            source.Freeze();
            return source;
        }
        catch (Exception e) when (e is IOException or NotSupportedException or ArgumentException or FileFormatException or UnauthorizedAccessException or System.Runtime.InteropServices.COMException)
        { return null; }
    }
    public static BitmapSource? Cover(Game game, bool latest = false)
    {
        BitmapSource? cover = game.Cover == "" ? null : Read(game.PathFor(game.Cover));
        if (cover != null && !latest) return cover;
        try
        {
            if (new States(game).Read().TryGetValue(States.Auto,out var state))
                return Read(state.Image(game)) ?? cover;
        }
        catch (Exception e) when (e is IOException or InvalidDataException or System.Text.Json.JsonException) {}
        return cover;
    }
}
