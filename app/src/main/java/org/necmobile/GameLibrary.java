package org.necmobile;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileLock;
import java.util.*;
import java.util.zip.ZipEntry;

final class GameLibrary {
    private static final Object storageMutex = new Object();
    private interface StoredOperation<T> { T run() throws Exception; }
    interface GameChange { void apply(Game game) throws Exception; }
    final Library legacy;
    private final Context context;
    private final int platform;
    static final class Game {
        String id = UUID.randomUUID().toString(), name, source = "", first = "", second = "";
        long played, playTimeMillis, sessionPlayMillis;
        String playSession = "";
        String fontSelection = "", firmwareRevision = "", lastMachineInfo = "", kind = "disk";
        String startupPolicy = "auto", startupSystem = "auto", startupEntry = "", startupInstance = "", startupHint = "";
        String hardDisk = "", bootDevice = "auto", startupSource = "", startupMemory = "none";
        String cd="";
        final List<CdRom> cds=new ArrayList<>();
        CdRom disc(String cue){
            for(CdRom item:cds)if(item.cue.equals(cue))return item;
            return null;
        }
        boolean startupReady;
        String auxiliaryDrive="auto", confirmedDisk="";
        String diagnostic="", userDisk="", memoryReason="", category="";
        boolean favorite, suggestMouse;
        int memoryMb;
        final Map<String,String> roles=new LinkedHashMap<>();
        int startupPlanVersion;
        final Map<String, GeneratedMedia> generatedMedia = new LinkedHashMap<>();
        int mode, firstIndex, secondIndex;
        int desktopIcon;
        final Map<String,String> machineOptions = new LinkedHashMap<>();
        final List<Library.Disk> media = new ArrayList<>();
        Library.Disk disk(String file) {
            for (Library.Disk disk : media) if (disk.file.getName().equals(file)) return disk;
            return null;
        }
    }
    static final class Media {
        final Library.Disk disk;
        final int index;
        Media(Library.Disk disk, int index) { this.disk = disk; this.index = index; }
        String label() { return disk.label(index); }
        boolean same(Media other) { return other != null && index == other.index && disk.file.equals(other.disk.file); }
    }
    static final class GeneratedMedia {
        final String role, template, configuration;
        final int version;
        GeneratedMedia(String role, String template, int version) { this(role, template, version, ""); }
        GeneratedMedia(String role, String template, int version, String configuration) {
            this.role = role; this.template = template; this.version = version; this.configuration = configuration;
        }
    }
    static List<Media> media(Game game) {
        List<Media> result = new ArrayList<>();
        for (Library.Disk disk : game.media) for (int index = 0; index < disk.titles.size(); index++) result.add(new Media(disk, index));
        return result;
    }
    private Library.Disk readDisk(String name, File file) throws IOException {
        return new Library.Disk(name, file, platform == 88 ? D88.titles(file) : Collections.singletonList(""));
    }
    GameLibrary(Context context, int platform) {
        this.context = context.getApplicationContext(); this.platform = platform; legacy = new Library(this.context, platform);
    }
    private AtomicFile storage() { return new AtomicFile(new File(legacy.root, "games.json")); }
    private static String stem(String name) {
        int dot = name.lastIndexOf('.'); return dot > 0 ? name.substring(0, dot) : name;
    }
    static boolean hardDisk(Library.Disk disk) { return disk.file.getName().matches("(?i).*\\.(hdi|nhd|hdd|thd)$"); }
    private boolean image(String name) {
        return DiskFormats.accepts(platform, name);
    }
    private static boolean resource(String name) { return name.matches("[a-z0-9][a-z0-9_.-]{0,95}\\.(rom|fnt|bmp|wav|bin)"); }
    private static boolean coverName(String name) { return name.matches("(?i)(cover|folder|front|title)\\.(png|jpe?g|webp)"); }
    File cover(Game game) {
        File captured = new File(directory(game), "cover.png");
        if (captured.isFile()) return captured;
        File[] images = directory(game).listFiles(file -> coverName(file.getName()));
        if (images == null || images.length == 0) return null;
        Arrays.sort(images, Comparator.comparing(File::getName)); return images[0];
    }
    File directory(Game game) { return new File(legacy.root, "games/" + game.id); }
    private File resources(Game game) { return platform == 98 ? new File(directory(game), "np2kai") : directory(game); }
    private File resolve(String relative) throws IOException {
        File path = new File(relative);
        File file = (path.isAbsolute() ? path : new File(legacy.root, relative)).getCanonicalFile();
        if (!file.getPath().startsWith(legacy.root.getCanonicalPath() + File.separator)) throw new IOException("游戏文件路径无效");
        return file;
    }
    private String relative(File file) throws IOException {
        return legacy.root.getCanonicalFile().toURI().relativize(file.getCanonicalFile().toURI()).getPath();
    }
    private <T> T stored(StoredOperation<T> operation) throws Exception {
        synchronized (storageMutex) {
            try (RandomAccessFile file = new RandomAccessFile(new File(legacy.root, "games.lock"), "rw");
                 FileLock lock = file.getChannel().lock()) { return operation.run(); }
        }
    }
    List<Game> list() throws Exception { return stored(this::readGames); }
    private List<Game> readGames() throws Exception {
        File file = new File(legacy.root, "games.json");
        if (!file.exists() && !new File(file + ".bak").exists()) return migrate();
        JSONArray array = new JSONArray(new String(storage().readFully(), StandardCharsets.UTF_8));
        List<Game> result = new ArrayList<>();
        for (int i=0;i<array.length();i++) result.add(readGame(array.getJSONObject(i)));
        return result;
    }
    Game readGame(JSONObject row) throws Exception {
            Game game = new Game(); game.id = row.getString("id");
            if (!game.id.matches("[0-9a-f-]{36}")) throw new IOException("游戏记录无效");
            game.name = row.getString("name"); game.source = row.optString("source");
            game.first = row.optString("first"); game.second = row.optString("second");
            game.firstIndex = row.optInt("firstIndex"); game.secondIndex = row.optInt("secondIndex");
            game.hardDisk = row.optString("hardDisk"); game.bootDevice = row.optString("bootDevice", "auto");
            game.cd=row.optString("cd");
            JSONArray cds=row.optJSONArray("cds");
            if(cds!=null)for(int i=0;i<cds.length();i++){
                CdRom disc=new CdRom(cds.getJSONObject(i));
                if(platform!=98 || i>=32 || game.disc(disc.cue)!=null)throw new IOException("光盘记录重复或机型不符");
                game.cds.add(disc);
            }
            game.played = row.optLong("played"); game.mode = MachineOptions.bootMode(platform, row.optInt("mode"));
            game.playTimeMillis = Math.max(0, row.optLong("playTimeMillis"));
            game.playSession = row.optString("playSession");
            game.sessionPlayMillis = Math.max(0, row.optLong("sessionPlayMillis"));
            game.fontSelection = row.optString("fontSelection");
            game.firmwareRevision = row.optString("firmwareRevision");
            game.lastMachineInfo = row.optString("lastMachineInfo");
            game.kind = row.optString("kind", "disk");
            game.startupPolicy = row.optString("startupPolicy", "existing");
            game.startupSystem = row.optString("startupSystem", "auto");
            game.startupEntry = row.optString("startupEntry"); game.startupInstance = row.optString("startupInstance");
            game.startupHint = row.optString("startupHint");
            game.startupSource = row.optString("startupSource"); game.startupMemory = row.optString("startupMemory", "none");
            game.startupReady = row.optBoolean("startupReady", !game.first.isEmpty());
            game.startupPlanVersion = row.optInt("startupPlanVersion", 0);
            game.auxiliaryDrive=row.optString("auxiliaryDrive","auto");
            game.confirmedDisk=row.optString("confirmedDisk","");
            game.favorite=row.optBoolean("favorite"); game.category=row.optString("category");
            game.diagnostic=row.optString("diagnostic");game.userDisk=row.optString("userDisk");
            game.memoryMb=row.optInt("memoryMb");game.memoryReason=row.optString("memoryReason");
            game.suggestMouse=row.optBoolean("suggestMouse");
            JSONObject settings=row.optJSONObject("machineOptions");
            if (settings!=null) for (MachineOptions.Option option : MachineOptions.all(platform)) {
                String value=settings.optString(option.key,null);
                if (option.accepts(value)) game.machineOptions.put(option.key,value);
            }
            JSONArray media = row.getJSONArray("media");
            for (int n = 0; n < media.length(); n++) {
                JSONObject disk = media.getJSONObject(n);
                File image = resolve(disk.getString("path"));
                JSONArray stored = disk.optJSONArray("titles");
                List<String> titles = new ArrayList<>();
                if (platform == 88 && stored != null && stored.length() > 0 && stored.length() <= 64)
                    for (int j = 0; j < stored.length(); j++) titles.add(stored.getString(j));
                else titles.addAll(platform == 88 && image.isFile() ? D88.titles(image) : Collections.singletonList(""));
                game.media.add(new Library.Disk(disk.getString("name"), image, titles));
                if (disk.has("role")) game.roles.put(image.getName(),disk.getString("role"));
                JSONObject generated = disk.optJSONObject("generated");
                if (generated != null) game.generatedMedia.put(image.getName(), new GeneratedMedia(
                        generated.getString("role"), generated.getString("template"), generated.optInt("version", 1), generated.optString("configuration")));
            }
            // Older records could not express a second disk inside the same file.
            if (platform == 88 && !row.has("firstIndex") && game.second.isEmpty() && game.disk(game.first) != null && game.disk(game.first).titles.size() > 1) {
                game.second = game.first; game.secondIndex = 1;
            }
            return game;
    }
    JSONObject gameRow(Game game) throws Exception {
            JSONObject row = new JSONObject();
            row.put("id", game.id); row.put("name", game.name); row.put("source", game.source);
            row.put("first", game.first); row.put("second", game.second);
            row.put("firstIndex", game.firstIndex); row.put("secondIndex", game.secondIndex);
            row.put("hardDisk", game.hardDisk); row.put("bootDevice", game.bootDevice);
            JSONArray cds=new JSONArray();
            for(CdRom disc:game.cds)cds.put(disc.row());
            row.put("cds",cds).put("cd",game.cd);
            row.put("played", game.played); row.put("mode", game.mode);
            row.put("playTimeMillis", game.playTimeMillis); row.put("playSession", game.playSession);
            row.put("sessionPlayMillis", game.sessionPlayMillis);
            row.put("machineOptions",new JSONObject(game.machineOptions));
            row.put("fontSelection", game.fontSelection); row.put("firmwareRevision", game.firmwareRevision);
            row.put("lastMachineInfo", game.lastMachineInfo); row.put("kind", game.kind);
            row.put("startupPolicy", game.startupPolicy); row.put("startupSystem", game.startupSystem);
            row.put("startupEntry", game.startupEntry); row.put("startupInstance", game.startupInstance);
            row.put("startupHint", game.startupHint); row.put("startupReady", game.startupReady);
            row.put("startupPlanVersion", game.startupPlanVersion);
            row.put("auxiliaryDrive",game.auxiliaryDrive);
            row.put("confirmedDisk",game.confirmedDisk);
            row.put("favorite",game.favorite);row.put("category",game.category);
            row.put("diagnostic",game.diagnostic);row.put("userDisk",game.userDisk);
            row.put("memoryMb",game.memoryMb);row.put("memoryReason",game.memoryReason);
            row.put("suggestMouse",game.suggestMouse);
            row.put("startupSource", game.startupSource); row.put("startupMemory", game.startupMemory);
            JSONArray media = new JSONArray();
            for (Library.Disk disk : game.media) {
                JSONObject entry = new JSONObject(); entry.put("name", disk.name); entry.put("path", relative(disk.file));
                entry.put("titles", new JSONArray(disk.titles));
                entry.put("role",game.roles.get(disk.file.getName()));
                GeneratedMedia generated = game.generatedMedia.get(disk.file.getName());
                if (generated != null) {
                    JSONObject details = new JSONObject(); details.put("role", generated.role);
                    details.put("template", generated.template); details.put("version", generated.version);
                    details.put("configuration", generated.configuration);
                    entry.put("generated", details);
                }
                media.put(entry);
            }
            return row.put("media",media);
    }
    private void write(List<Game> games) throws Exception {
        JSONArray array = new JSONArray();
        for (Game game : games) array.put(gameRow(game));
        AtomicFile target = storage(); FileOutputStream out = target.startWrite();
        try { out.write(array.toString(2).getBytes(StandardCharsets.UTF_8)); target.finishWrite(out); }
        catch (Exception error) { target.failWrite(out); throw error; }
    }
    void save(Game game) throws Exception {
        stored(() -> {
            List<Game> games = readGames();
            games.removeIf(entry -> entry.id.equals(game.id)); games.add(game); write(games); return null;
        });
    }
    void updateGame(String id, GameChange change) throws Exception {
        stored(() -> {
            List<Game> games = readGames();
            Game current = null;
            for (Game game : games) if (game.id.equals(id)) { current = game; break; }
            if (current == null) throw new IOException("找不到本游戏记录");
            change.apply(current); write(games); return null;
        });
    }
    Game find(String id) throws Exception {
        for (Game game : list()) if (game.id.equals(id)) return game;
        return null;
    }
    private Game source(String uri) throws Exception {
        for (Game game : list()) if (game.source.equals(uri)) return game;
        return null;
    }
    private void arrange(Game game) {
        game.media.sort(Comparator.comparing(disk -> disk.name.toLowerCase(Locale.ROOT)));
        if (game.media.isEmpty()) return;
        Library.Disk boot = game.media.get(0);
        if (platform == 98) {
            for (Library.Disk disk : game.media) if (hardDisk(disk)) { game.hardDisk = disk.file.getName(); break; }
        }
        if (platform == 98 && !hardDisk(boot)) {
            for (Library.Disk disk : game.media) {
                if (!hardDisk(disk) && stem(disk.name).matches("(?i)(?:.*[ ._-])?(?:s|system|boot)")) {
                    boot = disk;
                    break;
                }
            }
        }
        game.first = boot.file.getName();
        game.firstIndex = game.secondIndex = 0; game.second = "";
        if (platform == 98 && hardDisk(boot)) {
            game.bootDevice = "hdd";
            for (Library.Disk disk : game.media) if (!hardDisk(disk)) {
                if (game.first.equals(boot.file.getName())) game.first = disk.file.getName();
                else { game.second = disk.file.getName(); break; }
            }
            return;
        }
        if (boot.titles.size() > 1) {
            game.second = game.first; game.secondIndex = 1; return;
        }
        if (!hardDisk(boot)) for (Library.Disk disk : game.media) {
            if (!hardDisk(disk) && !disk.name.equalsIgnoreCase(boot.name)) {
                game.second = disk.file.getName(); break;
            }
        }
    }
    private List<Game> migrate() throws Exception {
        Map<String,List<Library.Disk>> candidates = new LinkedHashMap<>();
        for (Library.Disk disk : legacy.list()) {
            disk = readDisk(disk.name, disk.file);
            String key = stem(disk.name).toLowerCase(Locale.ROOT).replaceFirst("[ _.-]*(?:disk|disc|盘)?[ _.-]*[ab12]$", "");
            candidates.computeIfAbsent(key, ignored -> new ArrayList<>()).add(disk);
        }
        List<Game> games = new ArrayList<>();
        for (List<Library.Disk> group : candidates.values()) {
            Map<String,List<Library.Disk>> names = new LinkedHashMap<>();
            for (Library.Disk disk : group) names.computeIfAbsent(disk.name.toLowerCase(Locale.ROOT), ignored -> new ArrayList<>()).add(disk);
            boolean paired = names.keySet().stream().anyMatch(name -> stem(name).matches(".*[a1]$")) &&
                    names.keySet().stream().anyMatch(name -> stem(name).matches(".*[b2]$"));
            if (paired) {
                Game game = new Game(); game.media.addAll(group); arrange(game);
                game.name = stem(game.disk(game.first).name).replaceFirst("(?i)[ _.-]*(?:disk|disc|盘)?[ _.-]*[a1]$", "");
                if (game.name.isEmpty()) game.name = stem(game.disk(game.first).name);
                games.add(game);
            } else for (List<Library.Disk> copies : names.values()) {
                Game game = new Game(); game.name = stem(copies.get(0).name); game.media.addAll(copies); arrange(game); games.add(game);
            }
        }
        write(games); return games;
    }
    private static String basename(String path) {
        String normalized = path.replace('\\', '/'); return normalized.substring(normalized.lastIndexOf('/') + 1);
    }
    private long addFile(Game game, String path, InputStream input, Set<String> seen,CdRom.Plan optical) throws Exception {
        if(optical.accepts(path))return optical.stage(directory(game),path,input);
        String name = basename(path);
        String normalized = name.toLowerCase(Locale.ROOT);
        BufferedInputStream buffered = new BufferedInputStream(input);
        byte[] prefix = DiskFormats.prefix(buffered);
        input = buffered;
        boolean font = platform == 98 && FontResources.bitmapHeader(prefix);
        String extension = font ? "" : DiskFormats.extension(platform, name, prefix);
        boolean diskImage = !extension.isEmpty();
        File target;
        if (diskImage) {
            File folder = new File(directory(game), "media"); folder.mkdirs();
            target = new File(folder, UUID.randomUUID() + "." + extension);
        } else if (font) {
            if (!seen.add(normalized)) throw new IOException("游戏包内有重名字库：" + name);
            File folder = new File(directory(game), "firmware-sources/game"); folder.mkdirs();
            target = new File(folder, normalized.endsWith(".bmp") ? normalized : UUID.randomUUID() + ".bmp");
        } else if (coverName(normalized)) {
            if (cover(game) != null) return 0;
            directory(game).mkdirs(); target = new File(directory(game), normalized);
        } else if (optical.present() && normalized.endsWith(".bin") && !FontResources.name(normalized)) {
            // Only the selected sheets may designate optical payloads.
            return 0;
        } else if (resource(normalized)) {
            if (!seen.add(normalized)) throw new IOException("游戏包内有重名资源：" + name);
            File folder = platform == 98 && FontResources.name(normalized) ? new File(directory(game), "firmware-sources/game") : resources(game);
            folder.mkdirs(); target = new File(folder, normalized);
        } else return 0;
        long count;
        if(diskImage) count=MediaInput.create(input,target,MediaInput.level(context),false);
        else try (FileOutputStream out = new FileOutputStream(target)) {
            count = Library.copy(input, out, 16 * 1024 * 1024);
            if (count == 0) throw new IOException("游戏文件为空：" + name);
            out.getFD().sync();
        }
        if (font) try (OutputStream label = new FileOutputStream(new File(target + ".label"))) { label.write(name.getBytes(StandardCharsets.UTF_8)); }
        if (diskImage) game.media.add(readDisk(name, target));
        return count;
    }
    private Game finish(Game game) throws Exception {
        if (game.media.isEmpty()) throw new IOException(game.cds.isEmpty()?"没有找到此平台支持的磁盘镜像":
            "CD-ROM 需要引导盘，请一起导入系统软盘或启动硬盘，也可在已有游戏中追加光盘");
        arrange(game);
        if (platform == 98) {
            try { new BootEnvironment(context, this).prepare(game, false); }
            catch (Exception error) { game.startupReady = false; game.startupHint = error.getMessage(); }
        }
        save(game); return game;
    }
    Game analyze(String id) throws Exception {
        Game game=find(id);
        if(game==null || platform!=98)throw new IOException("游戏记录不可用");
        DiskInventory.analyze(game).apply(game);
        updateGame(id,current->copyInventory(game,current));
        return find(id);
    }
    private static String digest(File file)throws Exception{
        java.security.MessageDigest sha=java.security.MessageDigest.getInstance("SHA-256");
        try(InputStream input=new MediaInput(file)){
            byte[] buf=new byte[65536];int n;
            while((n=input.read(buf))!=-1)sha.update(buf,0,n);
        }
        return android.util.Base64.encodeToString(sha.digest(),android.util.Base64.NO_WRAP);
    }
    Game append(String id,List<Uri> selections,boolean folder) throws Exception {
        AppStorage.requireStopped(context);
        Game game=find(id);
        if(game==null)throw new IOException("游戏不存在");
        Game staged=new Game();
        List<File> created=new ArrayList<>();
        Set<String> old=new HashSet<>();
        for(Library.Disk disk:game.media)old.add(disk.file.getName());
        try{
            List<GameImport> plans=GameImport.inspect(context,this,platform,selections,folder);
            long[] budget=new long[2];
            for(GameImport item:plans)stageSelection(staged,item,budget,true);
            if(staged.media.isEmpty() && staged.cds.isEmpty())throw new IOException("没有找到可追加的磁盘或光盘");
            if(staged.cds.size()+game.cds.size()>32)throw new IOException("每款游戏最多保留 32 张光盘");
            boolean diskOnly=staged.cds.isEmpty();
            Set<String> hashes=new HashSet<>(), names=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for(Library.Disk disk:game.media) {
                names.add(disk.name);
                if(diskOnly && !game.generatedMedia.containsKey(disk.file.getName()))hashes.add(digest(disk.file));
            }
            File media=new File(directory(game),"media");
            if(!media.isDirectory() && !media.mkdirs())throw new IOException("无法准备磁盘目录");
            for(Library.Disk disk:staged.media){
                if(diskOnly && !hashes.add(digest(disk.file)))continue;
                if(!names.add(disk.name))throw new IOException("有同名磁盘，未替换。补光盘时只需选择 CUE 和 BIN · "+disk.name);
                if(game.media.size()>=512)throw new IOException("磁盘数量超过上限");
                File dest=new File(media,disk.file.getName());
                java.nio.file.Files.move(disk.file.toPath(),dest.toPath());
                created.add(dest);
                game.media.add(new Library.Disk(disk.name,dest,disk.titles));
            }
            int oldCds=game.cds.size();
            for(CdRom disc:staged.cds){
                File destDir=new File(directory(game),"cd");
                if(!destDir.isDirectory() && !destDir.mkdirs())throw new IOException("无法准备光盘目录");
                for(String member:disc.members()){
                    File dest=new File(destDir,member);
                    java.nio.file.Files.move(new File(directory(staged),"cd/"+member).toPath(),dest.toPath());
                    created.add(dest);
                }
                game.cds.add(disc);
            }
            if(oldCds==0 && !staged.cds.isEmpty())game.cd=staged.cds.get(0).cue;
            if(created.isEmpty())throw new IOException("这些磁盘已在游戏库中，无需重复添加");
            boolean prepare=platform==98 && !game.startupReady && "auto".equals(game.startupPolicy);
            if(prepare){
                try{new BootEnvironment(context,this).prepare(game,false);}
                catch(IOException e){game.startupReady=false;game.startupHint=e.getMessage();}
            }else if(platform==98)DiskInventory.analyze(game).apply(game);
            updateGame(id,current->{
                Set<String> present=new HashSet<>();
                for(Library.Disk disk:current.media)present.add(disk.file.getName());
                if(!present.equals(old) || current.cds.size()!=oldCds)throw new IOException("磁盘列表有变化，请重新选择");
                current.cds.addAll(staged.cds);
                if(oldCds==0 && !staged.cds.isEmpty())current.cd=game.cd;
                for(Library.Disk disk:game.media)if(!old.contains(disk.file.getName()))current.media.add(disk);
                current.generatedMedia.putAll(game.generatedMedia);
                copyInventory(game,current);
                if(prepare){
                    current.startupHint=game.startupHint;
                    current.startupPlanVersion=game.startupPlanVersion;
                    if(game.startupReady){
                        LaunchMedia defaults=LaunchMedia.defaults(game);
                        defaults.validate(current,platform); defaults.applyDefaults(current);
                        current.startupReady=true; current.startupEntry=game.startupEntry;
                        current.startupInstance=game.startupInstance;
                    }
                }
            });
        }catch(Exception error){
            for(Library.Disk disk:game.media)if(!old.contains(disk.file.getName()))disk.file.delete();
            for(File dest:created)dest.delete();
            throw error;
        }finally{if(directory(staged).isDirectory())deleteTree(directory(staged));}
        return find(id);
    }
    Game importImages(List<Uri> selected, String title) throws Exception {
        List<GameImport> plans=GameImport.inspect(context,this,platform,selected,false);
        if(plans.size()!=1)throw new IOException("请选择单款游戏的磁盘镜像");
        return importSelection(plans.get(0),title);
    }
    Game importSelection(GameImport plan,String title) throws Exception {
        String name = title.trim();
        if (name.isEmpty() || name.length() > 80) throw new IOException("名称需为 1–80 个字符");
        List<String> locations = new ArrayList<>();
        for (Uri uri : plan.sources) locations.add(uri.toString());
        Collections.sort(locations);
        String sourceId = plan.folder || plan.zip ? locations.get(0) : "images\n" + String.join("\n", locations);
        Game existing = source(sourceId); if (existing != null) return existing;
        Game game = new Game(); game.name = name; game.source = sourceId;
        try {
            if(plan.optical.present() && plan.images<=plan.optical.count())
                throw new IOException("请同时选择引导盘、CUE 和全部 BIN，或从已有游戏中追加光盘");
            stageSelection(game,plan,new long[2],false);
            return finish(game);
        } catch (Exception error) { deleteTree(directory(game)); throw error; }
    }
    private void stageSelection(Game game,GameImport plan,long[] budget,boolean append) throws Exception {
        Set<String> seen=new HashSet<>();
        CdRom.Plan cd=plan.optical;
        Uri source=plan.sources.get(0);
        if(plan.folder){
            walk(game,source,DocumentsContract.getTreeDocumentId(source),"",seen,budget,0,cd,append);
        }else if(plan.zip){
            try(java.util.zip.ZipFile zip=GameImport.openArchive(context,source,8L<<30)){
                Enumeration<? extends ZipEntry> entries=zip.entries();
                while(entries.hasMoreElements()){
                    ZipEntry entry=entries.nextElement();
                    if(++budget[0]>512)throw new IOException("游戏包文件过多");
                    String path=entry.getName().replace('\\','/');
                    if(path.startsWith("/") || path.contains("../") || path.contains(":"))throw new IOException("游戏包路径无效");
                    if(entry.isDirectory() || (append && !image(path) && !cd.accepts(path)))continue;
                    if(entry.getSize()<0 || entry.getSize()>(8L<<30)-budget[1])throw new IOException("游戏包展开后超过 8 GiB");
                    try(InputStream stream=zip.getInputStream(entry)){
                        Library.ExpandedInput bounded=new Library.ExpandedInput(stream,entry.getSize());
                        addFile(game,path,bounded,seen,cd);
                        budget[1]+=entry.getSize();
                    }
                }
            }
        }else for(Uri uri:plan.sources){
            String label=legacy.name(uri);
            try(InputStream input=context.getContentResolver().openInputStream(uri)){
                if(input==null || ++budget[0]>512)throw new IOException("磁盘无法读取或数量超限");
                int before=game.media.size();
                budget[1]+=addFile(game,label,input,seen,cd);
                if(game.media.size()==before && !cd.accepts(label))throw new IOException("未识别的磁盘或 CUE 未引用的 BIN · "+label);
                if(budget[1]>8L<<30)throw new IOException("游戏镜像总大小超过 8 GiB");
            }
        }
        cd.finish(directory(game),game);
    }
    private void walk(Game game, Uri tree, String document, String parent, Set<String> seen, long[] budget, int depth,
                      CdRom.Plan cd,boolean append) throws Exception {
        if (depth > 6) throw new IOException("游戏文件夹层级过深");
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, document);
        try (Cursor cursor = context.getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cursor == null) throw new IOException("无法读取游戏文件夹");
            while (cursor.moveToNext()) {
                if (++budget[0] > 512) throw new IOException("请选择单个游戏的文件夹");
                String id = cursor.getString(0), name = cursor.getString(1), mime = cursor.getString(2);
                String path=parent+name;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) { walk(game, tree, id,path+"/",seen,budget,depth+1,cd,append); continue; }
                if(append && !image(name) && !cd.accepts(path))continue;
                try (InputStream input = context.getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))) {
                    if (input == null) throw new IOException("无法读取：" + name);
                    budget[1] += addFile(game,path,input,seen,cd);
                    if (budget[1] > 8L * 1024 * 1024 * 1024) throw new IOException("游戏文件夹过大");
                }
            }
        }
    }
    private static void copyFirmware(InputStream input, File target) throws IOException {
        AtomicFile storage = new AtomicFile(target);
        FileOutputStream output = storage.startWrite();
        try {
            if (Library.copy(input, output, 16 * 1024 * 1024) == 0)
                throw new IOException("固件文件为空：" + target.getName());
            storage.finishWrite(output);
        } catch (IOException | RuntimeException error) {
            storage.failWrite(output);
            throw error;
        }
    }
    private boolean incompleteSystemBios(String name, File file) {
        return platform == 98 && "bios.rom".equalsIgnoreCase(name) && file.length() < 96 * 1024;
    }
    private void prepareFirmware(File dest) throws IOException {
        if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("无法准备游戏固件目录");
        // Mark installed defaults so a later user import can replace them safely.
        File defaults = new File(dest, ".bundled-firmware");
        File[] base = legacy.roms.listFiles(file -> file.isFile() && resource(file.getName().toLowerCase(Locale.ROOT)));
        if (base == null) base = new File[0];
        for (File file : base) {
            String name = file.getName().toLowerCase(Locale.ROOT);
            if (platform == 98 && FontResources.name(name)) continue;
            File target = new File(dest, name), marker = new File(defaults, name);
            boolean soundBios = platform == 98 && Library.soundBiosName(name);
            if (file.length() == 0 || incompleteSystemBios(name, file) ||
                (soundBios && file.length() != Library.SOUND_BIOS_BYTES)) continue;
            boolean repairSoundBios = soundBios && target.length() != Library.SOUND_BIOS_BYTES;
            if (target.isFile() && !marker.isFile() && !repairSoundBios) continue;
            try (InputStream input = new FileInputStream(file)) { copyFirmware(input, target); }
            if (marker.isFile() && !marker.delete()) throw new IOException("无法更新固件来源：" + name);
        }
        File oldRim = new File(dest, "2608_rym.wav"), rim = new File(dest, "2608_rim.wav");
        File rimDefault = new File(defaults, "2608_rim.wav");
        if (oldRim.isFile() && (!rim.isFile() || rimDefault.isFile())) {
            try (InputStream input = new FileInputStream(oldRim)) { copyFirmware(input, rim); }
            if (rimDefault.isFile() && !rimDefault.delete()) throw new IOException("无法保存边鼓采样来源");
        }
        String assetDirectory = "firmware/pc" + platform;
        String[] assets = context.getAssets().list(assetDirectory);
        if (assets == null || assets.length == 0) throw new IOException("安装包缺少内置固件");
        for (String name : assets) {
            File target = new File(dest, name);
            boolean soundBios = platform == 98 && Library.soundBiosName(name);
            File marker = new File(defaults, name);
            boolean repairDefault = incompleteSystemBios(name, target) && marker.isFile();
            if (target.isFile() && target.length() > 0 && !repairDefault &&
                (!soundBios || target.length() == Library.SOUND_BIOS_BYTES)) continue;
            if (!defaults.isDirectory() && !defaults.mkdirs()) throw new IOException("无法记录内置固件来源");
            marker.createNewFile();
            try (InputStream input = context.getAssets().open(assetDirectory + "/" + name)) { copyFirmware(input, target); }
        }
    }
    void prepare(Game game) throws Exception { prepare(game, LaunchMedia.defaults(game)); }
    PreparedLaunch prepare(Game game, LaunchMedia launchMedia) throws Exception {
        return prepare(game, launchMedia, false);
    }
    PreparedLaunch prepare(Game game, LaunchMedia launchMedia, boolean resume) throws Exception {
        launchMedia.validate(game, platform, resume);
        if (platform == 98 && !resume) new BootEnvironment(context, this).upgradeInstalled(game, launchMedia.hardDisk);
        if (platform == 88) {
            for (LaunchMedia.Ref ref : new LaunchMedia.Ref[]{launchMedia.floppyA, launchMedia.floppyB})
                if (ref != null && ref.index >= D88.titles(game.disk(ref.file).file).size())
                    throw new IOException("内嵌盘号已变化，请重新选择磁盘");
        }
        FontResources fonts = platform == 98 ? new FontResources(context, directory(game)) : null;
        if (fonts != null) fonts.retainLegacy();
        prepareFirmware(resources(game));
        String resourceWarning = fonts != null ? fonts.prepare(game.fontSelection) : "";
        AtomicFile settings = new AtomicFile(new File(directory(game),"machine.cfg"));
        String configuration=MachineOptions.encode(platform,game.machineOptions,game.mode);
        configuration += HostAudio.encode(context);
        if (platform == 98) {
            configuration += "startup_floppy_a=" + mediaPath(game, launchMedia.floppyA) + "\n";
            configuration += "startup_floppy_b=" + mediaPath(game, launchMedia.floppyB) + "\n";
            configuration += "startup_hard_disk=" + mediaPath(game, launchMedia.hardDisk) + "\n";
            if(!launchMedia.cd.isEmpty()){
                game.disc(launchMedia.cd).validate(directory(game));
                configuration+="startup_cd_rom=cd/"+launchMedia.cd+"\n";
            }
            configuration += "startup_boot_device=" + launchMedia.bootDevice + "\n";
            configuration += "startup_font=" + game.fontSelection + "\n";
        }
        if (!game.firmwareRevision.isEmpty()) configuration += "firmware_revision=" + game.firmwareRevision + "\n";
        if (configuration.contains("midi_enabled=ON\n")) {
            configuration+="midi_soundfont="+GameBackup.soundFont(context,directory(game))+"\n";
        }
        FileOutputStream output=settings.startWrite();
        try { output.write(configuration.getBytes(StandardCharsets.UTF_8)); settings.finishWrite(output); }
        catch (Exception error) { settings.failWrite(output); throw error; }
        return new PreparedLaunch(game, platform, directory(game), launchMedia, resourceWarning);
    }
    private String mediaPath(Game game, LaunchMedia.Ref ref) {
        return ref == null ? "" : game.disk(ref.file).file.getAbsolutePath();
    }
    void saveLaunchDefaults(String id, LaunchMedia media) throws Exception {
        updateGame(id, current -> {
            media.validate(current, platform); media.applyDefaults(current);
            current.startupReady = true;
        });
    }
    Game prepareStartup(String id, String system) throws Exception {
        Game game = find(id);
        if (game == null) throw new IOException("找不到本游戏记录");
        return prepareStartup(id, system, game.startupMemory, game.startupSource, game.startupEntry);
    }
    Game prepareStartup(String id, String system, String memory, String source, String entry) throws Exception {
        return prepareStartup(id, system, memory, source, entry, null,true);
    }
    Game refreshStartup(String id) throws Exception {
        Game game = find(id);
        if (game == null) throw new IOException("找不到本游戏记录");
        return prepareStartup(id, game.startupSystem, game.startupMemory, game.startupSource, game.startupEntry, null,false);
    }
    Game prepareStartup(String id, String system, String memory, String source, String entry, String auxiliary, boolean force) throws Exception {
        Game work = find(id);
        if (work == null) throw new IOException("找不到本游戏记录");
        if (platform != 98) throw new IOException("DOS 启动环境用于 PC-98");
        if (!Arrays.asList(BootEnvironment.SYSTEMS).contains(system)) throw new IOException("启动环境无效");
        work.startupPolicy = system.equals("existing") ? "existing" : "auto";
        work.startupSystem = system.equals("existing") ? "auto" : system;
        work.startupMemory = memory; work.startupSource = source; work.startupEntry = entry.trim();
        if(auxiliary!=null) {
            if(!Arrays.asList("auto","on","off").contains(auxiliary))throw new IOException("无效的辅助盘选择");
            work.auxiliaryDrive=auxiliary;
        }
        Set<String> previous = new HashSet<>();
        for (Library.Disk disk : work.media) previous.add(disk.file.getName());
        try {
        if (system.equals("existing")) {
            work.startupReady = !work.first.isEmpty() || !work.hardDisk.isEmpty();
            work.startupHint="使用现有盘位";
        }
        else try {
            new BootEnvironment(context, this).prepare(work, force);
            if(force && !work.startupReady)throw new IOException(work.startupHint);
        } catch(Exception failure) {
            if(force)throw failure;
            work.startupReady=false; work.startupHint=failure.getMessage();
        }
        updateGame(id, current -> {
            for (Library.Disk disk : work.media) if (!previous.contains(disk.file.getName()) && work.generatedMedia.containsKey(disk.file.getName()) && current.disk(disk.file.getName()) == null)
                current.media.add(disk);
            for (Library.Disk disk : current.media) {
                GeneratedMedia generated = work.generatedMedia.get(disk.file.getName());
                if (generated != null) current.generatedMedia.put(disk.file.getName(), generated);
            }
            current.first = work.first; current.second = work.second;
            current.hardDisk = work.hardDisk; current.bootDevice = work.bootDevice;
            current.cd=work.cd;
            current.firstIndex = work.firstIndex; current.secondIndex = work.secondIndex;
            current.startupPolicy = work.startupPolicy; current.startupSystem = work.startupSystem;
            current.startupEntry = work.startupEntry; current.startupInstance = work.startupInstance;
            current.startupHint = work.startupHint; current.startupReady = work.startupReady;
            current.startupSource = work.startupSource; current.startupMemory = work.startupMemory;
            current.startupPlanVersion = work.startupPlanVersion;
            current.auxiliaryDrive=work.auxiliaryDrive;
            copyInventory(work,current);
            if (current.startupReady) LaunchMedia.defaults(current).validate(current, platform);
        }); } catch (Exception error) {
            for (Library.Disk disk : work.media) if (!previous.contains(disk.file.getName())) disk.file.delete();
            throw error;
        }
        return find(id);
    }
    private static void copyInventory(Game from,Game to){
        to.roles.clear();to.roles.putAll(from.roles);
        to.memoryMb=from.memoryMb;to.memoryReason=from.memoryReason;
        to.diagnostic=from.diagnostic;to.userDisk=from.userDisk;to.suggestMouse=from.suggestMouse;
    }
    Library.Disk createSaveDisk(String id, String name) throws Exception {
        Game game = find(id);
        if (game == null) throw new IOException("找不到本游戏记录");
        if (platform != 98) throw new IOException("请选择 PC-98 存档盘格式");
        return new BootEnvironment(context, this).createSave(game, name);
    }
    Library.Disk createToolDisk(String id) throws Exception {
        Game game = find(id);
        if (game == null) throw new IOException("找不到本游戏记录");
        if (platform != 98) throw new IOException("DOS 工具盘用于 PC-98");
        for (Library.Disk disk : game.media) {
            GeneratedMedia generated = game.generatedMedia.get(disk.file.getName());
            if (generated != null && generated.role.equals("tools") && disk.file.isFile()) return disk;
        }
        return new BootEnvironment(context, this).createTools(game);
    }
    void repairDiskNames(String id, Map<String, String> selected) throws Exception {
        updateGame(id, game -> {
            for (int i = 0; i < game.media.size(); i++) {
                Library.Disk disk = game.media.get(i);
                String name = selected.get(disk.file.getName());
                if (name != null && name.equals(FilenameEncoding.fromGbkToSjis(disk.name)))
                    game.media.set(i, new Library.Disk(name, disk.file, disk.titles));
            }
        });
    }
    void recordStarted(String id, LaunchMedia media, boolean remember, String info) throws Exception {
        updateGame(id, current -> {
            if (remember) {
                media.validate(current, platform); media.applyDefaults(current);
                current.startupReady = true;
            }
            current.lastMachineInfo = info == null ? "" : info;
            current.played = System.currentTimeMillis();
        });
    }
    void recordPlayTime(String id, String session, long elapsed) throws Exception {
        if (elapsed <= 0) return;
        updateGame(id, game -> {
            long previous = session.equals(game.playSession) ? game.sessionPlayMillis : 0;
            game.playTimeMillis += Math.max(0, elapsed - previous);
            game.playSession = session;
            game.sessionPlayMillis = Math.max(previous, elapsed);
        });
    }
    void importGameResource(Game game, Uri uri) throws Exception {
        String name = legacy.name(uri).toLowerCase(Locale.ROOT);
        if (!resource(name)) throw new IOException("请选择以标准文件名保存的 ROM、FNT 或字库文件");
        if (platform == 98 && FontResources.name(name)) throw new IOException("PC-98 字库请使用“导入并手选字库”");
        File target = new File(resources(game), name); target.getParentFile().mkdirs();
        File staged = File.createTempFile("firmware-", ".pending", target.getParentFile());
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(staged)) {
                if (input == null) throw new IOException("无法读取固件");
                boolean soundBios = platform == 98 && Library.soundBiosName(name);
                long size = Library.copy(input, output, soundBios ? Library.SOUND_BIOS_BYTES : 16 * 1024 * 1024);
                if (size == 0) throw new IOException("固件文件为空：" + name);
                if (soundBios && size != Library.SOUND_BIOS_BYTES) throw new IOException("声卡 BIOS 必须为 16 KB");
                output.getFD().sync();
            }
            // Invalidate old states before publishing each ROM, even if a later import fails.
            if (name.endsWith(".rom") && !name.startsWith("kanji") && !name.equals("font.rom"))
                updateGame(game.id, current -> current.firmwareRevision = UUID.randomUUID().toString());
            android.system.Os.rename(staged.getAbsolutePath(), target.getAbsolutePath());
            new File(resources(game), ".bundled-firmware/" + name).delete();
        } finally { staged.delete(); }
    }
    boolean remove(Game game) throws Exception {
        return stored(() -> {
        List<Game> games = readGames();
        Game removed = null;
        for (Game entry : games) if (entry.id.equals(game.id)) { removed = entry; break; }
        if (removed == null) return true;
        games.remove(removed); write(games);
        Set<String> kept = new HashSet<>();
        for (Game other : games) for (Library.Disk disk : other.media) kept.add(disk.file.getCanonicalPath());
        boolean cleaned = true;
        for (Library.Disk disk : removed.media) if (!kept.contains(disk.file.getCanonicalPath()) && disk.file.exists()) cleaned &= disk.file.delete();
        cleaned &= deleteTree(directory(removed)); return cleaned;
        });
    }
    boolean removeDisk(Game game, Library.Disk disk) throws Exception {
        return stored(() -> {
        List<Game> games = readGames();
        Game owner = null;
        int position = -1;
        GeneratedMedia generated = null;
        for (Game current : games) if (current.id.equals(game.id)) {
            String file = disk.file.getName();
            if (file.equals(current.first) || file.equals(current.second) || file.equals(current.hardDisk)) throw new IOException("这张盘正在用于启动，请先更换默认盘位，再移除文件。");
            if (new StateSlots(directory(current)).references(current, platform, disk.file)) throw new IOException("即时档仍在使用这张盘，请先删除引用它的存档槽。");
            for (int i=0;i<current.media.size();i++) if (current.media.get(i).file.equals(disk.file)) {
                owner=current; position=i; current.media.remove(i); generated=current.generatedMedia.remove(file); break;
            }
        }
        if (owner == null) throw new IOException("这张盘已从游戏库移除，请刷新后再操作");
        write(games);
        for (Game other : games) for (Library.Disk kept : other.media)
            if (kept.file.getCanonicalFile().equals(disk.file.getCanonicalFile())) return true;
        if (!disk.file.exists() || disk.file.delete()) return true;
        owner.media.add(position,disk);
        if (generated!=null) owner.generatedMedia.put(disk.file.getName(),generated);
        write(games);
        return false;
        });
    }
    private boolean deleteTree(File file) throws IOException {
        File actual = file.getCanonicalFile();
        File allowed = new File(legacy.root, "games").getCanonicalFile();
        if (!actual.getPath().startsWith(allowed.getPath() + File.separator)) throw new IOException("清理范围无效");
        boolean ok = true;
        if (actual.isDirectory()) {
            File[] files = actual.listFiles();
            if (files == null) return false;
            for (File child : files) ok &= deleteTree(child);
        }
        return (!actual.exists() || actual.delete()) && ok;
    }
}
