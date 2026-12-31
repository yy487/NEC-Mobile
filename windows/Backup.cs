using System.IO;
using System.IO.Compression;
using System.Text.Json;

namespace NEC.Desktop;

internal static class Backup
{
    private record Manifest(int Format, Game Game, Dictionary<int,StateInfo> Slots);
    private const string Prefix = "NEC-Mobile/";

    public static void Write(Game game, string destination, CancellationToken cancel)
    {
        var states = new States(game).Read();
        string stage = Path.Combine(game.Folder, ".part-" + Files.Key());
        Directory.CreateDirectory(stage);
        string file = destination + "." + Files.Key() + ".part";
        try
        {
            using (var archive = ZipFile.Open(file,ZipArchiveMode.Create))
            {
                using (var manifest = archive.CreateEntry(Prefix + "backup.json").Open())
                    JsonSerializer.Serialize(manifest, new Manifest(game.Cds.Count>0?2:1,game with { Source="" },states));
                void Include(string path,string name)
                {
                    cancel.ThrowIfCancellationRequested();
                    archive.CreateEntryFromFile(path,Prefix+name,CompressionLevel.Fastest);
                }
                foreach (var disk in game.Disks)
                {
                    string raw = Path.Combine(stage,disk.File);
                    MediaProbe.Convert(game.PathFor(disk.File),raw);
                    Include(raw,"disks/"+disk.File);
                    File.Delete(raw);
                }
                if (game.Cover != "") Include(game.PathFor(game.Cover), "cover");
                foreach(var disc in game.Cds)
                {
                    disc.Validate(game.Folder);
                    foreach(string part in disc.Members()) Include(game.PathFor(part),"cd/"+part);
                }
                foreach(var font in game.Fonts) Include(game.PathFor(font.File),"fonts/"+font.File);
                string pictures = Path.Combine(game.Folder, "album");
                if (Directory.Exists(pictures))
                    foreach (string picture in Directory.EnumerateFiles(pictures, "*.png"))
                        Include(picture, "album/"+Path.GetFileName(picture));
                foreach (var snapshot in states.Values.DistinctBy(s => s.Key))
                    foreach (string name in new[] { "machine.sav","machine.sav.midi","frame.png" })
                    {
                        string path = Path.Combine(game.Folder,"states",snapshot.Key,name);
                        if (name == "machine.sav" || File.Exists(path))
                            Include(path, $"states/{snapshot.Key}/{name}");
                    }
            }
            File.Move(file,destination,false);
        }
        finally { File.Delete(file); Files.RemoveStage(game.Folder,stage); }
    }

    public static Game Restore(List<InputFile> sources,string dir,int level,CancellationToken cancel)
    {
        var entries = sources.ToDictionary(x => x.Relative, StringComparer.OrdinalIgnoreCase);
        InputFile Require(string name,long limit)
        {
            if (!entries.TryGetValue(Prefix+name,out var file) || file.Length < 0 || file.Length > limit)
                throw new InvalidDataException("备份缺少完整的 " + name);
            return file;
        }
        if (sources.Sum(x => (decimal)x.Length) > 8L << 30) throw new InvalidDataException("备份展开后超过 8 GiB。");
        using var stream = Require("backup.json",4<<20).Open();
        var manifest = JsonSerializer.Deserialize<Manifest>(stream);
        if (manifest is not {Format:1 or 2} || manifest.Game is not {Platform:88 or 98} || manifest.Game.Disks.Count is <1 or >512 ||
            manifest.Game.Cds==null || manifest.Game.Cds.Count>32 || (manifest.Format==1 && manifest.Game.Cds.Count!=0))
            throw new InvalidDataException("不支持的 Windows 备份。");
        var game = manifest.Game with { Id = Files.Key(), Title = manifest.Game.Title + "（还原）", Source = "", Archived=false, Disks=[] };
        foreach (var disk in manifest.Game.Disks)
        {
            if (!System.Text.RegularExpressions.Regex.IsMatch(disk.File,@"^d[a-f0-9]{12}\.[a-z0-9]{3}$") || !MediaProbe.IsDisk(disk.File))
                throw new InvalidDataException("备份磁盘名无效。");
            string raw = Path.Combine(dir,"input"+Path.GetExtension(disk.File));
            Require("disks/"+disk.File,4L<<30).CopyTo(raw,cancel);
            var (size,_,_) = MediaProbe.Inspect(raw);
            MediaProbe.Convert(raw,Path.Combine(dir,disk.File),level);
            File.Delete(raw);
            game.Disks.Add(disk with { Bytes=size, Packed=level!=0 });
        }
        foreach(var disc in game.Cds)
        {
            foreach(string part in disc.Members())
                Require("cd/"+part,part==disc.Cue ? 65536 : 1L<<30).CopyTo(Path.Combine(dir,part),cancel);
            disc.Validate(dir);
        }
        foreach (var font in game.Fonts)
        {
            if(!System.Text.RegularExpressions.Regex.IsMatch(font.File,@"^font-[a-f0-9]{32}\.(rom|bmp)$"))
                throw new InvalidDataException("备份字库文件名无效。");
            Require("fonts/"+font.File,16<<20).CopyTo(Path.Combine(dir,font.File),cancel);
        }
        if (game.Cover != "")
        {
            Require("cover",16<<20).CopyTo(Path.Combine(dir,"cover.png"),cancel);
            game = game with { Cover="cover.png" };
        }
        foreach (var entry in sources.Where(e => e.Relative.StartsWith(Prefix+"album/") && e.Extension==".png" && e.Length<=(32<<20)))
        {
            Directory.CreateDirectory(Path.Combine(dir,"album"));
            entry.CopyTo(Path.Combine(dir,"album",Files.Key()+".png"),cancel);
        }
        var slots = manifest.Slots;
        if (slots.Count != 0)
        {
            foreach (var (slot,state) in slots)
            {
                if (slot is <0 or >States.Last || state.Format!=1 || !Guid.TryParseExact(state.Key,"N",out _) ||
                    state.Platform is not (88 or 98)) throw new InvalidDataException("无效的存档记录。");
                string folder = Path.Combine(dir,"states",state.Key);
                if (Directory.Exists(folder)) continue;
                Directory.CreateDirectory(folder);
                foreach (string name in new[] { "machine.sav","machine.sav.midi","frame.png" })
                {
                    string path = $"states/{state.Key}/{name}";
                    if (name == "machine.sav" || entries.ContainsKey(Prefix+path))
                        Require(path,name == "machine.sav" ? 512<<20 : 16<<20).CopyTo(Path.Combine(folder,name),cancel);
                }
            }
            Files.Write(Path.Combine(dir,"states","slots.json"),slots);
        }
        Files.Write(Path.Combine(dir,"game.json"),game);
        Directory.Move(dir,game.Folder);
        return game;
    }
}
