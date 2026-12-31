package org.necmobile;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import android.util.Log;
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
    // Each history point uses the existing UUID + pointer format. Rotating a history
    // never renames another slot, which keeps disk references and backups stable.
    private static final int UNDO_FIRST=BEFORE_RESTART+1, REWIND_FIRST=UNDO_FIRST+3;
    static final int LAST_SLOT=REWIND_FIRST+5;
    private static final long REWIND_MAX_BYTES=16L << 20, REWIND_RESERVE=64L << 20;
    private static final String PREVIEW="preview.jpg";
    // Current machines expose at most 120 MB RAM plus device state.
    private static final long MACHINE_LIMIT = 512L * 1024 * 1024;
    private final File root;
    StateSlots(File gameDirectory) { root=new File(gameDirectory,"states"); }
    private AtomicFile pointer(int slot) {
        if (slot<0 || slot>LAST_SLOT) throw new IllegalArgumentException("无效存档槽");
        return new AtomicFile(new File(root,slot == AUTO ? "auto.txt" : slot == QUICK ? "quick.txt" : "slot-"+slot+".txt"));
    }
    boolean hasAuto() { return new File(root,"auto.txt").isFile() || new File(root,"auto.txt.bak").isFile(); }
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
        byte[][] raw=Native.snapshotInfo(folder.getAbsolutePath(),root.getParentFile().getAbsolutePath(),platform);
        if(raw==null || raw.length!=8)throw new IOException("会话不完整、平台不匹配或不属于当前游戏副本");
        String[] fields=new String[raw.length];
        for(int i=0;i<fields.length;i++)fields[i]=new String(raw[i],StandardCharsets.UTF_8);
        Snapshot snapshot=new Snapshot();
        snapshot.mode=Integer.parseInt(fields[0]); snapshot.configuration=fields[1];
        snapshot.media=new LaunchMedia(media(game,fields[2],Integer.parseInt(fields[3])),
                media(game,fields[4],Integer.parseInt(fields[5])),media(game,fields[6],0),fields[7],CdRom.configured(fields[1]));
        snapshot.media.validate(game,platform,true);
        return snapshot;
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
            if (Native.hostSetting(option.key)) continue;
            String value = settings.get(option.key);
            if (option.accepts(value)) game.machineOptions.put(option.key, value);
            else game.machineOptions.remove(option.key);
        }
        return saved.media;
    }
    boolean references(GameLibrary.Game game, int platform, File file) throws Exception {
        String name = file.getCanonicalPath();
        for (int slot = 0; slot <= LAST_SLOT; ++slot) {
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
            if(!media.cd.isEmpty())for(String member:game.disc(media.cd).members())
                files.add(new File(root.getParentFile(),"cd/"+member).getCanonicalFile());
            String label=title(slot);
            for (File file:files) labels.computeIfPresent(file,(k,v)->v+" · "+label);
    }
    private static final class Point {
        final int slot;
        final File folder;
        final long time;
        Point(int slot, File folder, long time) { this.slot=slot; this.folder=folder; this.time=time; }
    }
    private Point point(int slot) throws IOException {
        AtomicFile link=pointer(slot);
        File file=link.getBaseFile();
        File backup=new File(file+".bak");
        if (file.length()>128 || backup.length()>128) throw new IOException("存档槽记录过大");
        String value;
        try { value=new String(link.readFully(),StandardCharsets.UTF_8); }
        catch (FileNotFoundException error) {
            if (file.exists() || backup.exists()) throw error;
            return null;
        }
        String[] fields=value.split("\n");
        if (fields.length!=2 || !fields[0].matches("[0-9a-f-]{36}") || !fields[1].matches("[0-9]{1,16}")) throw new IOException("存档槽记录损坏，可删除此槽后重新保存");
        File folder=new File(root,fields[0]);
        if (!folder.isDirectory()) throw new IOException("存档文件缺失，可删除此槽后重新保存");
        return new Point(slot,folder,Long.parseLong(fields[1]));
    }
    File folder(int slot) throws IOException {
        Point saved=point(slot);
        return saved==null ? null : saved.folder;
    }
    static boolean isRewind(int slot) { return slot>=REWIND_FIRST && slot<=LAST_SLOT; }
    private static boolean isUndo(int slot) { return slot>=UNDO_FIRST && slot<REWIND_FIRST; }
    private List<Point> points(boolean rewind) {
        List<Point> saved=new ArrayList<>();
        int start=rewind ? REWIND_FIRST : UNDO_FIRST;
        int end=rewind ? LAST_SLOT : REWIND_FIRST-1;
        for (int i=start;i<=end;i++) {
            try {
                Point item=point(i);
                if (item!=null) saved.add(item);
            } catch (IOException damaged) { /* Keep intact pointers available. */ }
        }
        saved.sort((a,b)->Long.compare(b.time,a.time));
        return saved;
    }
    int[] history(boolean rewind) {
        return points(rewind).stream().mapToInt(p->p.slot).toArray();
    }
    private int nextSlot(boolean rewind) throws IOException {
        int start=rewind ? REWIND_FIRST : UNDO_FIRST;
        int end=rewind ? LAST_SLOT : REWIND_FIRST-1;
        Point oldest=null;
        for (int i=start;i<=end;i++) {
            Point item;
            try { item=point(i); } catch (IOException damaged) { continue; }
            if (item==null) return i;
            if (oldest==null || item.time<oldest.time) oldest=item;
        }
        if (oldest==null) throw new IOException("历史存档损坏，无法保存新进度");
        return oldest.slot;
    }
    Bitmap thumbnail(int slot) {
        try {
            File saved=folder(slot);
            if (saved==null) return null;
            File file=new File(saved,PREVIEW);
            if (!file.isFile() || file.length()>512*1024) return null;
            BitmapFactory.Options bounds=new BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.getPath(),bounds);
            if (bounds.outWidth<1 || bounds.outWidth>320 || bounds.outHeight<1 || bounds.outHeight>240)
                return null;
            return BitmapFactory.decodeFile(file.getPath());
        } catch (IOException | RuntimeException | OutOfMemoryError damaged) { return null; }
    }
    private static void saveThumbnail(File folder) {
        // Lack of a surface (e.g. onPause) must never prevent an automatic save.
        Bitmap frame=null, small=null;
        File file=new File(folder,PREVIEW);
        try {
            frame=Native.frameBitmap();
            if (frame==null) return;
            double scale=Math.min(1,Math.min(320.0/frame.getWidth(),240.0/frame.getHeight()));
            small=Bitmap.createScaledBitmap(frame,Math.max(1,(int)(frame.getWidth()*scale)),
                    Math.max(1,(int)(frame.getHeight()*scale)),true);
            try (FileOutputStream output=new FileOutputStream(file)) {
                if (!small.compress(Bitmap.CompressFormat.JPEG,84,output)) throw new IOException("无法生成存档预览");
            }
        } catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
            file.delete();
            Log.w("NECMobile","Snapshot saved without preview",unavailable);
        } finally {
            if (small!=null && small!=frame) small.recycle();
            if (frame!=null) frame.recycle();
        }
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
            Point item=point(slot);
            if (item==null || !folder.equals(item.folder)) throw new IOException("存档已改变");
            String note=readNote(folder);
            int precision=(isRewind(slot) || isUndo(slot)) ? DateFormat.MEDIUM : DateFormat.SHORT;
            return title(slot)+" · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,precision).format(new Date(item.time))+(note.isEmpty()?"":"\n"+note);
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
    static String title(int slot) {
        if (isUndo(slot)) return "读档前进度";
        if (isRewind(slot)) return "倒带";
        return slot == AUTO ? "上次会话" : slot == QUICK ? "快速存档" : slot == BEFORE_RESTART ? "切换前进度" : "槽 " + slot;
    }
    private void publish(Point item) throws IOException {
        AtomicFile storage=pointer(item.slot);
        FileOutputStream out=storage.startWrite();
        try {
            out.write((item.folder.getName()+"\n"+item.time).getBytes(StandardCharsets.UTF_8));
            storage.finishWrite(out);
        } catch (IOException error) { storage.failWrite(out); throw error; }
        if (!item.folder.equals(folder(item.slot))) throw new IOException("存档槽提交失败");
    }
    private void capture(int slot) throws Exception {
        pointer(slot);
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法创建存档目录");
        boolean rewind=isRewind(slot);
        if (rewind && root.getUsableSpace()<REWIND_RESERVE)
            throw new IOException("可用空间不足 64 MB，请先释放空间");
        long time=System.currentTimeMillis();
        if (rewind || isUndo(slot)) {
            List<Point> previous=points(rewind);
            // Keep a stable order for rapid saves, even after a clock adjustment.
            if (!previous.isEmpty()) time=Math.max(time,previous.get(0).time+1);
            if (time>=10000000000000000L) throw new IOException("历史存档时间无效");
        }
        File fresh=new File(root,UUID.randomUUID().toString());
        if (!fresh.mkdir()) throw new IOException("无法创建存档目录");
        try {
            String result=rewind ? Native.checkpoint(fresh.getAbsolutePath()) : Native.state(fresh.getAbsolutePath(),false);
            if (!result.isEmpty()) throw new IOException(translate(result));
            saveThumbnail(fresh);
            if (rewind && root.getUsableSpace()<REWIND_RESERVE+new File(fresh,"machine.bin").length())
                throw new IOException("空间不足，无法为倒带保留存档余量");
            compressMachine(fresh);
            if (rewind && AppStorage.bytes(fresh)>REWIND_MAX_BYTES)
                throw new IOException("单次倒带快照超过 16 MB，请降低扩展内存或关闭倒带");
        } catch (Exception error) { clean(fresh); throw error; }
        // If the platform cannot confirm publication, keep both folders until the
        // next verified prune. A failed read-back must not delete the active one.
        try { publish(new Point(slot,fresh,time)); }
        catch (IOException error) { prune(); throw error; }
    }
    void save(int slot) throws Exception {
        capture(slot);
        prune();
    }
    void checkpoint() throws Exception {
        // A damaged pointer deliberately disables pruning. Do not accumulate
        // unbounded orphaned checkpoint folders while that problem persists.
        for (int slot=AUTO;slot<=LAST_SLOT;slot++) point(slot);
        save(nextSlot(true));
    }
    void loadWithUndo(int slot) throws Exception {
        if (isUndo(slot)) { load(slot); return; }
        if (folder(slot)==null) throw new IOException("此槽没有存档");
        int undo=nextSlot(false);
        Point previous=point(undo);
        try { capture(undo); }
        catch (Exception failure) { throw new IOException("未能保护读档前进度，本次读档已取消。"+failure.getMessage(),failure); }
        try { load(slot); }
        catch (RestartRequired restart) { throw restart; }
        catch (Exception failure) {
            // Keep the fresh point if native recovery itself failed. Otherwise a
            // rejected target must not displace a valid older undo point.
            if (!(failure instanceof RecoveryFailed)) {
                try {
                    if (previous==null) pointer(undo).delete();
                    else publish(previous);
                } catch (IOException rollback) { failure.addSuppressed(rollback); }
            }
            throw failure;
        } finally { prune(); }
    }
    private static final class RecoveryFailed extends IOException {
        RecoveryFailed(String message) { super(message); }
    }
    private void consume(int slot) {
        if (isUndo(slot)) pointer(slot).delete();
        else if (isRewind(slot)) {
            int[] timeline=history(true);
            int last=0;
            while (last<timeline.length && timeline[last]!=slot) last++;
            if (last==timeline.length) return;
            for (int i=0;i<=last;i++) pointer(timeline[i]).delete();
        } else return;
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
        if (result.equals("STATE_RESTART_REQUIRED")) throw new RestartRequired();
        if (result.equals("State recovery failed; restart the game")) throw new RecoveryFailed(translate(result));
        if (!result.isEmpty()) throw new IOException(translate(result));
        if (isUndo(slot) || isRewind(slot)) { consume(slot); return; }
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
        for (int other=AUTO;other<=LAST_SLOT;other++)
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
        for (int slot = AUTO; slot <= LAST_SLOT; slot++) {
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
            for (int slot = AUTO; slot <= LAST_SLOT; slot++) {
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
        pointer(slot).delete();
        if (folder(slot)!=null) throw new IOException("存档槽记录未能移除");
        prune();
    }
    List<File> unused() {
        Set<String> retained = new HashSet<>();
        try {
            for (int slot = AUTO; slot <= LAST_SLOT; slot++) {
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
        for (String name:new String[]{"machine.bin","machine.bin.gz","host.bin","midi.bin",PREVIEW}) new File(folder,name).delete();
        folder.delete();
    }
    static String translate(String message) {
        switch (message) {
            case "State is incomplete or incompatible": return "存档不完整或与当前内核不兼容，当前进度保留。";
            case "STATE_RESTART_REQUIRED": return "此档的机器硬件配置或 MIDI 开关与本次启动不同。请恢复保存时的设置后重新启动，再读取；音量和 SF2 音色库可以不同。";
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
