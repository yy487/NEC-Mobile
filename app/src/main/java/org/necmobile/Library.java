package org.necmobile;

import android.content.Context;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class Library {
    final Context context;
    final int platform;
    final File root, roms, disks;
    static final class Disk {
        final String name;
        final File file;
        final List<String> titles;
        Disk(String name, File file) { this(name, file, Collections.singletonList("")); }
        Disk(String name, File file, List<String> titles) {
            this.name = name; this.file = file; this.titles = Collections.unmodifiableList(new ArrayList<>(titles));
        }
        String label(int index) {
            if (titles.size() == 1) return name;
            return name + " · " + (index + 1) + "/" + titles.size() +
                    (index >= 0 && index < titles.size() && !titles.get(index).isEmpty() ? " " + titles.get(index) : " 盘 " + (index + 1));
        }
        public String toString() { return name; }
    }
    Library(Context context, int platform) {
        this.context = context.getApplicationContext();
        this.platform = platform;
        root = new File(context.getFilesDir(), "pc" + platform);
        roms = platform == 98 ? new File(root, "np2kai") : root;
        disks = new File(root, "disks");
        roms.mkdirs(); disks.mkdirs();
    }
    String name(Uri uri) {
        if ("file".equals(uri.getScheme())) return new File(uri.getPath()).getName();
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        }
        return "imported";
    }
    private File index() { return new File(root, "library.json"); }
    List<Disk> list() throws Exception {
        List<Disk> result = new ArrayList<>();
        AtomicFile storage = new AtomicFile(index());
        if (!index().exists() && !new File(index() + ".bak").exists()) return result;
        String content = new String(storage.readFully(), StandardCharsets.UTF_8);
        JSONArray entries = new JSONArray(content);
        for (int i = 0; i < entries.length(); i++) {
            JSONObject item = entries.getJSONObject(i);
            String filename = item.getString("file");
            if (!filename.matches("[a-zA-Z0-9_.-]+")) throw new IOException("磁盘库文件名无效");
            File file = new File(disks, filename);
            if (file.isFile()) result.add(new Disk(item.getString("name"), file));
        }
        return result;
    }
    private void save(List<Disk> entries) throws Exception {
        JSONArray array = new JSONArray();
        for (Disk disk : entries) {
            JSONObject item = new JSONObject();
            item.put("name", disk.name); item.put("file", disk.file.getName());
            array.put(item);
        }
        AtomicFile storage = new AtomicFile(index());
        FileOutputStream output = storage.startWrite();
        try {
            output.write(array.toString(2).getBytes(StandardCharsets.UTF_8));
            storage.finishWrite(output);
        } catch (Exception error) { storage.failWrite(output); throw error; }
    }
    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
    static long copy(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[65536];
        long total = 0;
        int size;
        while ((size = input.read(buffer)) >= 0) {
            total += size;
            if (total > limit) throw new IOException("文件超过此版本的导入上限");
            output.write(buffer, 0, size);
        }
        return total;
    }
    static final class ExpandedInput extends FilterInputStream {
        private final long limit;
        long bytes;
        ExpandedInput(InputStream input, long limit) { super(input); this.limit = limit; }
        @Override public int read() throws IOException {
            int value = in.read(); if (value >= 0) count(1); return value;
        }
        @Override public int read(byte[] data, int offset, int length) throws IOException {
            int size = in.read(data, offset, (int)Math.min(length, Math.max(1, limit - bytes + 1)));
            if (size > 0) count(size); return size;
        }
        private void count(int size) throws IOException {
            bytes += size;
            if (bytes > limit) throw new IOException("ZIP 展开内容超过导入上限");
        }
    }
    static void drain(InputStream input) throws IOException {
        byte[] buffer = new byte[65536]; while (input.read(buffer) >= 0) { }
    }
    Disk importDisk(Uri uri) throws Exception {
        String label = name(uri);
        String ext;
        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("无法读取磁盘");
            ext = DiskFormats.extension(platform, label, DiskFormats.prefix(new BufferedInputStream(raw)));
        }
        if (ext.isEmpty()) throw new IOException("当前平台不接收此文件。游戏 ZIP 请先解压，再导入磁盘镜像。");
        File file = new File(disks, UUID.randomUUID() + "." + ext);
        AtomicFile storage = new AtomicFile(file);
        FileOutputStream output = storage.startWrite();
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null || copy(input, output, 4L * 1024 * 1024 * 1024) == 0) throw new IOException("磁盘文件为空");
            storage.finishWrite(output);
        } catch (Exception error) { storage.failWrite(output); throw error; }
        List<Disk> entries = list();
        Disk disk = new Disk(label, file);
        entries.add(disk);
        try { save(entries); }
        catch (Exception error) { file.delete(); throw error; }
        return disk;
    }
    private boolean romName(String name) {
        return name.matches("[a-z0-9][a-z0-9_.-]{0,95}") && Arrays.asList("rom", "fnt", "bmp", "wav", "bin").contains(extension(name));
    }
    static final int SOUND_BIOS_BYTES = 0x4000;
    static boolean soundBiosName(String name) { return name.matches("sound[0-9a-z]*\\.rom"); }

    private void rom(InputStream input, String name) throws Exception {
        AtomicFile storage = new AtomicFile(new File(roms, name));
        FileOutputStream output = storage.startWrite();
        try {
            long bytes = copy(input, output, 16 * 1024 * 1024);
            if (bytes == 0) throw new IOException("ROM 文件为空");
            if (roms != root && soundBiosName(name) && bytes != SOUND_BIOS_BYTES)
                throw new IOException(name + " 的大小必须为 16 KB");
            storage.finishWrite(output);
        } catch (Exception error) { storage.failWrite(output); throw error; }
    }
    int importRoms(Uri uri) throws Exception {
        String label = name(uri).toLowerCase(Locale.ROOT);
        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("无法读取文件");
            BufferedInputStream input = new BufferedInputStream(raw);
            if (!label.endsWith(".zip")) {
                boolean font = platform == 98 && FontResources.bitmapHeader(DiskFormats.prefix(input));
                if (!romName(label) && !font) throw new IOException("请选择 ROM、FNT、BMP、WAV，或这些文件的 ZIP 包");
                String stored = font && (!romName(label) || !label.endsWith(".bmp")) ? UUID.randomUUID() + ".bmp" : label;
                rom(input, stored);
                if (!stored.equals(label)) try (OutputStream out = new FileOutputStream(new File(roms, stored + ".label"))) { out.write(label.getBytes(StandardCharsets.UTF_8)); }
                return 1;
            }
            int count = 0, inspected = 0;
            long expanded = 0;
            Set<String> seen = new HashSet<>();
            try (ZipInputStream zip = new ZipInputStream(input)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (++inspected > 512) throw new IOException("ZIP 文件项目过多");
                    String path = entry.getName().replace('\\', '/');
                    if (path.startsWith("/") || path.contains("../") || path.contains(":")) throw new IOException("ZIP 内含无效路径");
                    String basename = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
                    ExpandedInput bounded = new ExpandedInput(zip, 512L * 1024 * 1024 - expanded);
                    BufferedInputStream content = new BufferedInputStream(bounded);
                    boolean font = platform == 98 && FontResources.bitmapHeader(DiskFormats.prefix(content));
                    if (!entry.isDirectory() && (romName(basename) || font)) {
                        if (!seen.add(basename)) throw new IOException("ZIP 内有重名 ROM：" + basename);
                        if (++count > 128) throw new IOException("ZIP 内 ROM 文件过多");
                        String stored = font && (!romName(basename) || !basename.endsWith(".bmp")) ? UUID.randomUUID() + ".bmp" : basename;
                        rom(content, stored);
                        if (!stored.equals(basename)) try (OutputStream out = new FileOutputStream(new File(roms, stored + ".label"))) { out.write(basename.getBytes(StandardCharsets.UTF_8)); }
                    }
                    drain(content); expanded += bounded.bytes;
                }
            }
            if (count > 0) return count;
            throw new IOException("ZIP 中没有可导入的 ROM 或字库");
        }
    }
    int romCount() {
        File[] files = roms.listFiles(file -> file.isFile() && romName(file.getName()));
        return files == null ? 0 : files.length;
    }
    void export(Disk disk, Uri uri) throws Exception {
        try (InputStream input = new FileInputStream(disk.file);
             OutputStream output = context.getContentResolver().openOutputStream(uri, "w")) {
            if (output == null) throw new IOException("无法写入导出位置");
            copy(input, output, 4L * 1024 * 1024 * 1024);
        }
    }
}
