package org.necmobile;

import android.content.Context;
import android.text.format.Formatter;
import java.io.File;
import java.io.IOException;
import java.util.*;

final class AppStorage {
    static final class Usage {
        final Map<String,Map<String,List<Entry>>> details = new LinkedHashMap<>();
        void add(String category,String owner,String name,long bytes) {
            if (bytes == 0) return;
            details.computeIfAbsent(category, k -> new TreeMap<>()).computeIfAbsent(owner,k -> new ArrayList<>()).add(new Entry(name,bytes));
        }
        long disks, states, resources, temporary, other, cache, available;
        String describe(Context context) {
            return "游戏磁盘  " + size(context, disks) + "\n即时存档  " + size(context, states)
                    + "\n字库、音源与系统模板  " + size(context, resources)
                    + "\n其他应用文件  " + size(context, other)
                    + "\n可清理的导入与存档残留  " + size(context, temporary)
                    + "\n缓存  " + size(context, cache)
                    + "\n\n合计  " + size(context, disks + states + resources + temporary + other + cache);
        }
    }
    static final class Entry {
        final String name; final long bytes;
        Entry(String name,long bytes) { this.name = name; this.bytes = bytes; }
    }
    private static String size(Context context, long bytes) { return Formatter.formatFileSize(context, bytes); }
    private static List<File> temporary(Context context) throws Exception {
        List<File> result = new ArrayList<>();
        for (int platform : new int[]{88, 98}) {
            GameLibrary library = new GameLibrary(context, platform);
            Set<String> ids = new HashSet<>();
            for (GameLibrary.Game game : library.list()) {
                ids.add(game.id);
                File directory = library.directory(game);
                File[] installs = directory.listFiles(file -> file.isDirectory() && file.getName().matches("dos-install-[0-9a-f-]{36}"));
                if (installs != null) result.addAll(Arrays.asList(installs));
                File[] pending = new File(directory, "media").listFiles(file -> file.isFile() && file.getName().matches("[0-9a-f-]{36}\\.pending\\.(hdi|fdi)|[0-9a-f-]{36}\\.hdi\\.startup\\.pending"));
                if (pending != null) result.addAll(Arrays.asList(pending));
                StateSlots slots = new StateSlots(directory);
                result.addAll(slots.unused());
                result.addAll(slots.temporaryFiles());
                if (game.kind.equals("dos-directory") && game.disk("dos-game.hdi") != null && game.disk("dos-game.hdi").file.isFile()) {
                    result.add(new File(directory, "dos-source"));
                    result.add(new File(directory, "import.zip"));
                }
                File recovery = new File(directory, "states/recovery");
                if (recovery.isDirectory()) result.add(recovery);
            }
            File[] imports = new File(library.legacy.root, "games").listFiles();
            if (imports != null) for (File folder : imports)
                if (folder.isDirectory() && folder.getName().matches("[0-9a-f-]{36}") && !ids.contains(folder.getName())) result.add(folder);
        }
        return result;
    }
    static Usage inspect(Context context) throws Exception {
        Usage result = new Usage();
        result.available = new android.os.StatFs(context.getFilesDir().getPath()).getAvailableBytes();
        Map<File,String> owners = new HashMap<>(), labels = new HashMap<>();
        for (int platform : new int[]{88,98}) {
            GameLibrary library = new GameLibrary(context,platform);
            owners.put(library.legacy.root.getCanonicalFile(),"PC-" + platform + " · 公共资源");
            for (GameLibrary.Game game : library.list()) {
                File directory = library.directory(game);
                owners.put(directory.getCanonicalFile(), "PC-" + platform + " · " + game.name);
                for (Library.Disk disk : game.media) {
                    String file = disk.file.getName();
                    String use = (file.equals(game.first) ? " · 默认 A" : "") + (file.equals(game.second) ? " · 默认 B" : "") + (file.equals(game.hardDisk) ? " · 默认硬盘" : "");
                    labels.put(disk.file.getCanonicalFile(), disk.name + use);
                    if (!disk.file.getCanonicalFile().toPath().startsWith(directory.getCanonicalFile().toPath())) owners.putIfAbsent(disk.file.getCanonicalFile(), "历史磁盘目录");
                }
                StateSlots slots = new StateSlots(directory);
                for (int slot=0; slot<=StateSlots.BEFORE_RESTART; slot++) {
                    try {
                        File saved = slots.folder(slot);
                        if (saved != null) labels.put(saved.getCanonicalFile(),slots.label(slot));
                    } catch (IOException damaged) { /* Keep its files visible by path. */ }
                }
                slots.describeMedia(game,platform,labels);
            }
        }
        scan(context.getFilesDir(), new HashSet<>(temporary(context)), result, owners, labels, "应用共用", context);
        result.other += bytes(new File(context.getApplicationInfo().dataDir, "shared_prefs"));
        result.other += bytes(new File(context.getApplicationInfo().dataDir, "databases"));
        result.cache = bytes(context.getCacheDir()) + bytes(context.getCodeCacheDir());
        result.add("其他数据","应用共用","偏好与数据库",bytes(new File(context.getApplicationInfo().dataDir,"shared_prefs"))+bytes(new File(context.getApplicationInfo().dataDir,"databases")));
        result.add("缓存","应用共用","应用与代码缓存",result.cache);
        return result;
    }
    private static void scan(File file, Set<File> temporary, Usage usage, Map<File,String> owners,
                             Map<File,String> labels, String owner, Context context) throws IOException {
        File key = file.getCanonicalFile();
        owner = owners.getOrDefault(key,owner);
        String name = labels.getOrDefault(key,file.getName());
        if (temporary.contains(file)) { long count=bytes(file); usage.temporary += count; usage.add("可清理残留",owner,name,count); return; }
        if (file.isDirectory() && labels.containsKey(key)) {
            long count = bytes(file); usage.states += count; usage.add("即时存档",owner,name,count); return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) scan(child, temporary, usage, owners, labels, owner, context);
            return;
        }
        String path = file.getPath().replace(File.separatorChar, '/');
        long count = file.length();
        String category;
        if (path.contains("/states/")) { usage.states += count; category = "即时存档"; }
        else if (path.contains("/media/") || path.contains("/disks/")) {
            usage.disks += count; category = "游戏磁盘";
            if (!labels.containsKey(key)) name += " · 未在游戏索引登记";
        } else if (path.contains("/dos-templates/") || path.contains("/dos-resources/") || path.contains("/firmware-sources/") || path.contains("/np2kai/") || path.contains("/midi/") || path.matches("(?i).*\\.(rom|fnt|bmp|wav|sf2|fdi|hdi)$")) {
            usage.resources += count; category = "字库、音源与系统模板";
            if (path.endsWith(".sf2")) name = new SoundFonts(context).name(file);
            else name = file.getParentFile().getName() + "/" + name;
        } else { usage.other += count; category = "其他数据"; }
        usage.add(category,owner,name,count);
    }
    static long bytes(File file) {
        if (!file.isDirectory()) return file.length();
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) total += bytes(child);
        return total;
    }
    static long clean(Context context) throws Exception {
        requireStopped(context);
        long removed = 0;
        File allowed = context.getFilesDir().getCanonicalFile();
        for (File file : temporary(context)) {
            long before = bytes(file);
            remove(file, allowed);
            removed += Math.max(0, before - bytes(file));
        }
        return removed;
    }
    static long compressStates(Context context) throws Exception {
        requireStopped(context);
        long removed = 0;
        for (int platform : new int[]{88, 98}) {
            GameLibrary library = new GameLibrary(context, platform);
            for (GameLibrary.Game game : library.list()) removed += new StateSlots(library.directory(game)).compressExisting();
        }
        return removed;
    }
    private static void requireStopped(Context context) throws IOException {
        android.app.ActivityManager manager = (android.app.ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
        List<android.app.ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
        if (processes != null && processes.stream().anyMatch(process -> process.processName.equals(context.getPackageName() + ":emulation")))
            throw new IOException("请先退出正在运行的游戏，再整理存储数据");
    }
    private static void remove(File file, File allowed) throws IOException {
        File actual = file.getCanonicalFile();
        if (!actual.getPath().startsWith(allowed.getPath() + File.separator)) throw new IOException("清理目录超出应用文件范围");
        File[] children = actual.listFiles();
        if (children != null) for (File child : children) remove(child, allowed);
        if (actual.exists() && !actual.delete()) throw new IOException("无法清理临时文件：" + actual.getName());
    }
}
