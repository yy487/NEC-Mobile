package org.necmobile;

import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

final class StateSlots {
    static final int COUNT=6;
    static final int AUTO=0;
    static final int QUICK=COUNT+1;
    static final int BEFORE_RESTART=QUICK+1;
    // Current machines expose at most 120 MB RAM plus device state.
    private static final long MACHINE_LIMIT = 512L * 1024 * 1024;
    private final File root;
    StateSlots(File gameDirectory) { root=new File(gameDirectory,"states"); }
    private AtomicFile pointer(int slot) {
        if (slot<0 || slot>BEFORE_RESTART) throw new IllegalArgumentException("无效存档槽");
        return new AtomicFile(new File(root,slot == AUTO ? "auto.txt" : slot == QUICK ? "quick.txt" : "slot-"+slot+".txt"));
    }
    boolean hasAuto() { return new File(root,"auto.txt").isFile() || new File(root,"auto.txt.bak").isFile(); }
    private static long number(DataInputStream input) throws IOException { return Integer.toUnsignedLong(Integer.reverseBytes(input.readInt())); }
    private static String text(DataInputStream input, int limit) throws IOException {
        long size = number(input); if (size > limit) throw new IOException("会话记录损坏");
        byte[] bytes = new byte[(int)size]; input.readFully(bytes);
        String value = new String(bytes, StandardCharsets.UTF_8);
        if (value.indexOf('\0') >= 0) throw new IOException("会话记录损坏");
        return value;
    }
    private LaunchMedia.Ref media(GameLibrary.Game game, String path, int index) throws IOException {
        if (path.isEmpty()) return null;
        for (Library.Disk disk : game.media) if (disk.file.getCanonicalPath().equals(new File(path).getCanonicalPath()))
            return new LaunchMedia.Ref(disk.file.getName(), index);
        throw new IOException("上次会话使用的磁盘已移除，请恢复文件或正常启动游戏");
    }
    private static final class Snapshot {
        int mode;
        String configuration;
        LaunchMedia media;
    }
    static final class RestartRequired extends IOException {
        RestartRequired() { super("此档需要恢复保存时的机器环境"); }
    }
    private Snapshot snapshot(GameLibrary.Game game, int platform, int slot) throws Exception {
        File folder = folder(slot); if (folder == null) throw new IOException("此槽没有存档");
        return snapshot(game,platform,folder);
    }
    private Snapshot snapshot(GameLibrary.Game game, int platform, File folder) throws Exception {
        try (DataInputStream input = new DataInputStream(new FileInputStream(new File(folder, "host.bin")))) {
            byte[] magic = new byte[11]; input.readFully(magic);
            if (!new String(magic, StandardCharsets.US_ASCII).equals("NECSTATE024") || number(input) != platform)
                throw new IOException("会话不完整或平台不匹配");
            long mode = number(input);
            if (mode > (platform == 88 ? 5 : 2)) throw new IOException("存档机型设置损坏");
            if (!text(input, 4096).equals(root.getParentFile().getAbsolutePath())) throw new IOException("会话不属于当前游戏副本");
            String configuration = text(input, 16384);
            String first = text(input, 4096); int firstIndex = Math.toIntExact(number(input));
            String second = text(input, 4096); int secondIndex = Math.toIntExact(number(input));
            if (input.read() != -1) throw new IOException("会话记录损坏");
            LaunchMedia.Ref hard = null;
            String bootDevice = "auto";
            for (String line : configuration.split("\n")) if (line.startsWith("host_hard_disk=")) hard = media(game, line.substring(15), 0);
            for (String line : configuration.split("\n")) if (line.startsWith("startup_boot_device=")) bootDevice = line.substring(20);
            LaunchMedia result = new LaunchMedia(media(game, first, firstIndex), media(game, second, secondIndex), hard, bootDevice);
            result.validate(game, platform, true);
            Snapshot snapshot = new Snapshot(); snapshot.mode = (int)mode;
            snapshot.configuration = configuration; snapshot.media = result; return snapshot;
        }
    }
    LaunchMedia sessionMedia(GameLibrary.Game game, int platform) throws Exception { return restore(game, platform, AUTO); }
    LaunchMedia restore(GameLibrary.Game game, int platform, int slot) throws Exception {
        Snapshot saved = snapshot(game, platform, slot);
        Map<String,String> settings = new HashMap<>();
        for (String line : saved.configuration.split("\n")) {
            int equals = line.indexOf('=');
            if (equals >= 0) settings.put(line.substring(0, equals), line.substring(equals + 1));
        }
        if (!game.firmwareRevision.equals(settings.getOrDefault("firmware_revision", "")))
            throw new IOException("此档使用的固件版本与当前游戏不同，无法恢复。");
        game.mode = saved.mode;
        for (MachineOptions.Option option : MachineOptions.all(platform)) {
            if (hostSetting(option.key)) continue;
            String value = settings.get(option.key);
            if (option.accepts(value)) game.machineOptions.put(option.key, value);
            else game.machineOptions.remove(option.key);
        }
        return saved.media;
    }
    private static boolean hostSetting(String key) {
        return key.startsWith("display_") || key.startsWith("audio_") || key.startsWith("startup_") ||
                key.equals("host_speed") || key.equals("host_fullspeed") || key.equals("output_volume") ||
                key.equals("midi_volume") || key.equals("midi_soundfont") || key.equals("np2kai_Seek_Vol") ||
                key.startsWith("np2kai_volume_") || key.equals("m88_fm") || key.equals("m88_ssg") ||
                key.equals("m88_adpcm") || key.equals("m88_rhythm");
    }
    boolean references(GameLibrary.Game game, int platform, File file) throws Exception {
        String name = file.getCanonicalPath();
        for (int slot = 0; slot <= BEFORE_RESTART; ++slot) {
            if (folder(slot) == null) continue;
            LaunchMedia saved = snapshot(game, platform, slot).media;
            for (LaunchMedia.Ref ref : new LaunchMedia.Ref[]{saved.floppyA, saved.floppyB, saved.hardDisk})
                if (ref != null && game.disk(ref.file).file.getCanonicalPath().equals(name)) return true;
        }
        return false;
    }
    void describeMedia(GameLibrary.Game game,int platform,int slot,File folder,Map<File,String> labels) throws Exception {
            LaunchMedia media=snapshot(game,platform,folder).media;
            Set<File> files=new HashSet<>();
            for (LaunchMedia.Ref ref:new LaunchMedia.Ref[]{media.floppyA, media.floppyB, media.hardDisk})
                if (ref!=null) files.add(game.disk(ref.file).file.getCanonicalFile());
            String label=title(slot);
            for (File file:files) labels.computeIfPresent(file,(k,v)->v+" · "+label);
    }
    File folder(int slot) throws IOException {
        String value;
        try { value=new String(pointer(slot).readFully(),StandardCharsets.UTF_8); }
        catch (FileNotFoundException error) { return null; }
        String[] fields=value.split("\n");
        if (fields.length!=2 || !fields[0].matches("[0-9a-f-]{36}") || !fields[1].matches("[0-9]{1,16}")) throw new IOException("存档槽记录损坏，可删除此槽后重新保存");
        File folder=new File(root,fields[0]);
        if (!folder.isDirectory()) throw new IOException("存档文件缺失，可删除此槽后重新保存");
        return folder;
    }
    String label(int slot) {
        String title = title(slot);
        try {
            File saved=folder(slot);
            return saved==null?title+" · 空":inventoryLabel(slot,saved);
        } catch (Exception error) { return title+" · 无法读取"; }
    }
    String inventoryLabel(int slot,File folder) {
        try {
            String[] fields=new String(pointer(slot).readFully(),StandardCharsets.UTF_8).split("\n");
            String note=readNote(folder);
            return title(slot)+" · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(Long.parseLong(fields[1])))+(note.isEmpty()?"":"\n"+note);
        } catch(Exception damaged){return title(slot)+" · 无法读取";}
    }
    String note(int slot) throws IOException {
        File saved = folder(slot);
        if (saved == null) return "";
        return readNote(saved);
    }
    private String readNote(File saved) throws IOException {
        try { return new String(new AtomicFile(new File(saved,"note.txt")).readFully(),StandardCharsets.UTF_8); }
        catch (FileNotFoundException absent) { return ""; }
    }
    void note(int slot, File expected, String text) throws IOException {
        File saved = folder(slot);
        if (saved == null || !saved.equals(expected)) throw new IOException("存档已改变，请重新打开此槽");
        if (text.length() > 120) throw new IOException("备注最多 120 个字符");
        AtomicFile file = new AtomicFile(new File(saved,"note.txt"));
        FileOutputStream out = file.startWrite();
        try { out.write(text.trim().getBytes(StandardCharsets.UTF_8)); file.finishWrite(out); }
        catch (IOException failure) { file.failWrite(out); throw failure; }
    }
    static String title(int slot) { return slot == AUTO ? "上次会话" : slot == QUICK ? "快速存档" : slot == BEFORE_RESTART ? "切换前进度" : "槽 " + slot; }
    void save(int slot) throws Exception {
        pointer(slot);
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法创建存档目录");
        File old;
        try { old=folder(slot); } catch (IOException damaged) { old=null; }
        File fresh=new File(root,UUID.randomUUID().toString());
        if (!fresh.mkdir()) throw new IOException("无法创建存档目录");
        try {
            String result=Native.state(fresh.getAbsolutePath(),false);
            if (!result.isEmpty()) throw new IOException(translate(result));
            compressMachine(fresh);
            AtomicFile storage=pointer(slot); FileOutputStream out=storage.startWrite();
            try {
                out.write((fresh.getName()+"\n"+System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8)); storage.finishWrite(out);
            } catch (Exception error) { storage.failWrite(out); throw error; }
        } catch (Exception error) { clean(fresh); throw error; }
        if (old!=null) try { clean(old); } catch (IOException ignored) { }
        prune();
    }
    void load(int slot) throws Exception {
        File selected=folder(slot); if (selected==null) throw new IOException("此槽没有存档");
        File expanded = null;
        String result;
        try {
            File source = selected;
            if (new File(selected, "machine.bin.gz").isFile()) {
                expanded = new File(root, "load-" + UUID.randomUUID());
                if (!expanded.mkdir()) throw new IOException("无法创建读档临时目录");
                for (String name : new String[]{"host.bin", "midi.bin"}) {
                    try (InputStream input = new FileInputStream(new File(selected, name));
                         OutputStream output = new FileOutputStream(new File(expanded, name))) {
                        Library.copy(input, output, MACHINE_LIMIT);
                    }
                }
                try (InputStream compressed = new FileInputStream(new File(selected, "machine.bin.gz"));
                     InputStream input = new GZIPInputStream(compressed, 65536);
                     OutputStream output = new FileOutputStream(new File(expanded, "machine.bin"))) {
                    Library.copy(input, output, MACHINE_LIMIT);
                }
                source = expanded;
            }
            result = Native.state(source.getAbsolutePath(), true);
        } catch (IOException error) {
            throw new IOException("压缩存档读取失败，请检查剩余空间和存档文件。", error);
        } finally { if (expanded != null) clean(expanded); }
        if (result.equals("State machine settings do not match; restore the saved settings first")) throw new RestartRequired();
        if (!result.isEmpty()) throw new IOException(translate(result));
        try { compressMachine(selected); }
        catch (IOException error) { android.util.Log.w("NECMobile", "Loaded state could not be compressed", error); }
    }
    private long compressMachine(File folder) throws IOException { return compressMachine(folder, false); }
    private long compressMachine(File folder, boolean compact) throws IOException {
        File raw = new File(folder, "machine.bin");
        File gz = new File(folder, "machine.bin.gz");
        boolean repack = gz.isFile() && compact;
        if (!repack && !raw.isFile()) return 0;
        long before = AppStorage.bytes(folder);
        File temporary = File.createTempFile("pack-", ".pending", root);
        try {
            try (InputStream source = new FileInputStream(repack ? gz : raw);
                 InputStream input = repack ? new GZIPInputStream(source, 65536) : source;
                 FileOutputStream output = new FileOutputStream(temporary);
                 GZIPOutputStream packed = new GZIPOutputStream(output, 65536) {
                     { def.setLevel(compact ? Deflater.BEST_COMPRESSION : Deflater.BEST_SPEED); }
                 }) {
                Library.copy(input, packed, MACHINE_LIMIT);
                packed.finish(); output.getFD().sync();
            }
            if (!repack || temporary.length() < gz.length())
                android.system.Os.rename(temporary.getAbsolutePath(), gz.getAbsolutePath());
            if (raw.exists() && !raw.delete()) throw new IOException("存档已压缩，原始临时副本暂时无法回收");
            return Math.max(0, before - AppStorage.bytes(folder));
        } catch (android.system.ErrnoException error) { throw new IOException("无法保存压缩存档", error); }
        finally { temporary.delete(); }
    }
    long cleanSelected(int slot, File expected, boolean compress) throws IOException {
        if (!expected.equals(folder(slot))) throw new IOException("此存档已改变，请重新选择");
        if (compress) return compressMachine(expected, true);
        long before = AppStorage.bytes(expected);
        boolean shared=false;
        for (int other=AUTO;other<=BEFORE_RESTART;other++)
            if (other!=slot && expected.equals(folder(other))) shared=true;
        pointer(slot).delete();
        if (folder(slot) != null) throw new IOException("存档槽记录未能移除");
        if(shared) return 0;
        clean(expected);
        if (expected.exists()) throw new IOException("已移除槽位，剩余文件可在残留中查看");
        return before;
    }
    long compressExisting() throws IOException {
        Set<File> folders = new LinkedHashSet<>();
        for (int slot = AUTO; slot <= BEFORE_RESTART; slot++) {
            File saved = folder(slot);
            if (saved != null) folders.add(saved);
        }
        long removed = 0;
        for (File folder : folders) removed += compressMachine(folder, true);
        return removed;
    }
    long uncompressedBytes() {
        Set<File> folders = new HashSet<>();
        try {
            for (int slot = AUTO; slot <= BEFORE_RESTART; slot++) {
                File saved = folder(slot);
                if (saved != null) folders.add(saved);
            }
        } catch (IOException damaged) { return 0; }
        long result = 0;
        for (File folder : folders) result += new File(folder, "machine.bin").length();
        return result;
    }
    List<File> temporaryFiles() {
        File[] files = root.listFiles(file -> (file.isDirectory() && file.getName().matches("load-[0-9a-f-]{36}"))
                || (file.isFile() && file.getName().matches("pack-[0-9-]+\\.pending")));
        return files == null ? Collections.emptyList() : Arrays.asList(files);
    }
    void remove(int slot) throws IOException {
        File folder;
        try { folder=folder(slot); } catch (IOException damaged) { folder=null; }
        pointer(slot).delete(); if (folder!=null) clean(folder);
        prune();
    }
    List<File> unused() {
        Set<String> retained = new HashSet<>();
        try {
            for (int slot = AUTO; slot <= BEFORE_RESTART; slot++) {
                File saved = folder(slot);
                if (saved != null) retained.add(saved.getName());
            }
        } catch (IOException damaged) { return Collections.emptyList(); }
        File[] folders = root.listFiles(file -> file.isDirectory() && file.getName().matches("[0-9a-f-]{36}"));
        List<File> result = new ArrayList<>();
        if (folders != null) for (File folder : folders) if (!retained.contains(folder.getName())) result.add(folder);
        return result;
    }
    void prune() {
        for (File folder : unused()) try { clean(folder); } catch (IOException ignored) { }
    }
    private void clean(File folder) throws IOException {
        if (!folder.getCanonicalFile().getParentFile().equals(root.getCanonicalFile()) || !folder.getName().matches("(?:load-)?[0-9a-f-]{36}")) throw new IOException("存档清理范围无效");
        new AtomicFile(new File(folder,"note.txt")).delete();
        for (String name:new String[]{"machine.bin","machine.bin.gz","host.bin","midi.bin"}) new File(folder,name).delete();
        folder.delete();
    }
    static String translate(String message) {
        switch (message) {
            case "State is incomplete or incompatible": return "存档不完整或与当前内核不兼容，当前进度保留。";
            case "State machine settings do not match; restore the saved settings first": return "此档的机器硬件配置或 MIDI 开关与本次启动不同。请恢复保存时的设置后重新启动，再读取；音量和 SF2 音色库可以不同。";
            case "State disk is missing": return "存档使用的磁盘已被移除，请恢复该游戏的磁盘文件。";
            case "Cannot protect the current session; load cancelled": return "无法暂存当前进度，已取消读档。请检查剩余空间。";
            case "State recovery failed; restart the game": return "读档失败且未能恢复当前会话，请退出后重新启动；原存档槽保留。";
            case "State load failed; current session restored": return "读档失败，已恢复读档前的进度。";
            case "State save failed; previous slot preserved": return "保存失败，旧存档槽已保留。请检查剩余空间和磁盘写入状态。";
            case "Game session has stopped": return "游戏已经停止，请重新启动后操作。";
            default: return "即时存档操作未完成："+message;
        }
    }
}
