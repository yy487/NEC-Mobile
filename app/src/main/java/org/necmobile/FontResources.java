package org.necmobile;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class FontResources {
    static final class Candidate {
        final String id, name, source, error;
        Candidate(String id, String name, String source, String error) {
            this.id = id; this.name = name; this.source = source; this.error = error;
        }
    }
    private final Context context;
    private final File gameDirectory, runtime, originals, global;
    FontResources(Context context, File gameDirectory) {
        this.context = context; this.gameDirectory = gameDirectory;
        runtime = new File(gameDirectory, "np2kai");
        originals = new File(gameDirectory, "firmware-sources");
        global = new Library(context, 98).roms;
    }
    static boolean name(String name) { return name.equalsIgnoreCase("font.bmp") || name.equalsIgnoreCase("freecg98.bmp") || name.equalsIgnoreCase("font.rom"); }
    static boolean bitmapHeader(byte[] data) {
        if (data.length < 54 || data[0] != 'B' || data[1] != 'M') return false;
        ByteBuffer header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        long dib = Integer.toUnsignedLong(header.getInt(14)), pixels = Integer.toUnsignedLong(header.getInt(10));
        return dib >= 40 && pixels >= 14 + dib + 8 && header.getInt(18) == 2048 && header.getInt(22) == 2048 &&
                header.getShort(26) == 1 && header.getShort(28) == 1 && header.getInt(30) == 0;
    }
    static boolean bitmap(File file) throws IOException {
        try (BufferedInputStream input = new BufferedInputStream(new FileInputStream(file))) {
            return bitmapHeader(DiskFormats.prefix(input));
        }
    }
    void retainLegacy() throws IOException {
        File[] files = runtime.listFiles(File::isFile);
        if (files == null) return;
        for (File file : files) {
            String name = file.getName();
            if (new File(runtime, ".bundled-firmware/" + name).isFile() || new File(runtime, ".prepared-fonts/" + name).isFile()) continue;
            boolean bmp = bitmap(file);
            if (!bmp && !name.equalsIgnoreCase("font.rom")) continue;
            String stored = bmp && !name.toLowerCase(Locale.ROOT).endsWith(".bmp") ? name + ".bmp" : name;
            File saved = new File(originals, "legacy/" + stored);
            if (!saved.isFile()) {
                saved.getParentFile().mkdirs();
                try (InputStream input = new FileInputStream(file)) { write(input, saved); }
                try (OutputStream out = new FileOutputStream(new File(saved + ".label"))) { out.write(name.getBytes(StandardCharsets.UTF_8)); }
            }
        }
    }
    List<Candidate> list() throws IOException {
        retainLegacy();
        List<Candidate> result = new ArrayList<>();
        for (String source : new String[]{"manual", "game", "legacy", "global", "bundled"})
            for (Candidate item : candidates(source, true)) {
                String error = null;
                try { normalized(item.id); } catch (IOException failure) { error = failure.getMessage(); }
                result.add(new Candidate(item.id, item.name, item.source, error));
            }
        return result;
    }
    private List<Candidate> candidates(String source, boolean labels) throws IOException {
        List<Candidate> result = new ArrayList<>();
        if (source.equals("bundled")) {
            result.add(new Candidate("bundled/font.rom", "font.rom", "内置字库", null));
        } else if (!source.equals("global")) {
            File folder = new File(originals, source);
            File[] files = folder.listFiles(file -> file.isFile() && file.getName().matches("(?i).+\\.(bmp|rom)"));
            if (files == null) return result;
            Arrays.sort(files, Comparator.comparingInt((File file) -> file.getName().equalsIgnoreCase("freecg98.bmp") ? 0 : file.getName().equalsIgnoreCase("font.bmp") ? 1 : 2).thenComparing(File::getName));
            for (File file : files) {
                String display = file.getName();
                File label = new File(file + ".label");
                if (labels && label.isFile() && label.length() <= 1024) display = new String(read(label), StandardCharsets.UTF_8);
                result.add(new Candidate(source + "/" + file.getName(), display,
                        source.equals("manual") ? "游戏手选" : source.equals("game") ? "游戏包自带" : "已有游戏字库", null));
            }
        } else {
            File[] globals = global.listFiles(File::isFile);
            if (globals == null) return result;
            Arrays.sort(globals, Comparator.comparing(File::getName));
            for (File file : globals) if (file.getName().equalsIgnoreCase("font.rom") || bitmap(file)) {
                File label = new File(file + ".label");
                String display = labels && label.isFile() && label.length() <= 1024 ? new String(read(label), StandardCharsets.UTF_8) : file.getName();
                result.add(new Candidate("global/" + file.getName(), display, "全局导入", null));
            }
        }
        return result;
    }
    private static byte[] read(File file) throws IOException {
        try (InputStream input = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Library.copy(input, out, 16 * 1024 * 1024); return out.toByteArray();
        }
    }
    private byte[] bytes(String id) throws IOException {
        if (id.equals("bundled/font.rom")) {
            try (InputStream input = context.getAssets().open("firmware/pc98/font.rom"); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                Library.copy(input, out, 16 * 1024 * 1024); return out.toByteArray();
            }
        }
        File file;
        if (id.startsWith("global/")) file = new File(global, id.substring(7));
        else file = new File(originals, id);
        File allowed = id.startsWith("global/") ? global : originals;
        if (!file.getCanonicalPath().startsWith(allowed.getCanonicalPath() + File.separator)) throw new IOException("字库路径无效");
        return read(file);
    }
    private byte[] normalized(String id) throws IOException {
        return normalize(bytes(id), id.toLowerCase(Locale.ROOT).endsWith(".rom"));
    }
    static byte[] normalize(byte[] data, boolean rawRom) throws IOException {
        if (data.length < 2 || data[0] != 'B' || data[1] != 'M') {
            if (!rawRom) throw new IOException("无法识别字库格式：需使用 ANEX86／NP2 BMP 字库或 FONT.ROM");
            if (data.length < 0x46800) throw new IOException("FONT.ROM 数据不足");
            return data;
        }
        if (data.length < 54) throw new IOException("BMP 字库头不完整");
        ByteBuffer header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        long pixels = Integer.toUnsignedLong(header.getInt(10));
        if (!bitmapHeader(data) || pixels + 524288 > data.length)
            throw new IOException("需使用完整的 2048 × 2048、1 位未压缩 BMP 字库");
        int palette = 14 + header.getInt(14);
        int first = (data[palette] & 255) + (data[palette + 1] & 255) + (data[palette + 2] & 255);
        int second = (data[palette + 4] & 255) + (data[palette + 5] & 255) + (data[palette + 6] & 255);
        if (first == second) throw new IOException("BMP 字库的前景色和背景色无法区分");
        if (first > second) for (int i = (int)pixels; i < pixels + 524288; ++i) data[i] = (byte)~data[i];
        header.putInt(palette, 0); header.putInt(palette + 4, 0x00ffffff);
        header.putInt(34, 524288); header.putInt(2, data.length);
        return data;
    }
    private static void write(InputStream input, File target) throws IOException {
        AtomicFile storage = new AtomicFile(target); FileOutputStream out = storage.startWrite();
        try { Library.copy(input, out, 16 * 1024 * 1024); storage.finishWrite(out); }
        catch (IOException | RuntimeException error) { storage.failWrite(out); throw error; }
    }
    String importManual(Uri uri) throws IOException {
        String label = new Library(context, 98).name(uri);
        String suffix;
        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("无法读取字库");
            BufferedInputStream input = new BufferedInputStream(raw);
            suffix = bitmapHeader(DiskFormats.prefix(input)) ? ".bmp" : ".rom";
            if (suffix.equals(".rom") && !label.toLowerCase(Locale.ROOT).endsWith(".rom"))
                throw new IOException("无法识别字库格式：需使用 2048 × 2048、1 位 BMP 字库或 FONT.ROM");
        }
        String id = "manual/" + UUID.randomUUID() + suffix;
        File file = new File(originals, id); file.getParentFile().mkdirs();
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("无法读取字库");
                write(input, file);
            }
            normalized(id);
            try (FileOutputStream out = new FileOutputStream(new File(file + ".label"))) { out.write(label.getBytes(StandardCharsets.UTF_8)); }
            return id;
        } catch (IOException error) { file.delete(); throw error; }
    }
    String prepare(String selected) throws IOException {
        byte[] data = null;
        String warning = "";
        if (selected != null && !selected.isEmpty()) {
            try { data = normalized(selected); }
            catch (IOException failure) { warning = "所选字库不可用，已使用可用字库：" + failure.getMessage(); }
        }
        for (String source : new String[]{"game", "legacy", "global", "bundled"}) {
            if (data != null) break;
            for (Candidate candidate : candidates(source, false)) {
                if (candidate.id.equals(selected)) continue;
                try { data = normalized(candidate.id); break; }
                catch (IOException invalid) {
                    if(source.equals("game") && warning.isEmpty())
                        warning="配套字库 "+candidate.name+" 无法使用，已回退 · "+invalid.getMessage();
                }
            }
        }
        if (data == null) throw new IOException("没有可用的 PC-98 字库");
        String filename = bitmapHeader(data) ? "font.bmp" : "font.rom";
        if(warning.isEmpty() && (selected==null || selected.isEmpty()) && candidates("game",false).size()>1)
            warning="发现多份游戏字库，若显示异常请在游戏管理手选对应版本";
        if(warning.isEmpty() && filename.equals("font.bmp")){
            int start=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(10);
            boolean blank=true;
            for(int i=start+1;i<start+524288;i++)if(data[i]!=data[start]){blank=false;break;}
            if(blank)warning="当前 BMP 字库的点阵完全重复，请核对汉化字库";
        }
        runtime.mkdirs();
        write(new ByteArrayInputStream(data), new File(runtime, filename));
        File markers = new File(runtime, ".prepared-fonts"); markers.mkdirs();
        new File(markers, filename).createNewFile();
        String other = filename.equals("font.rom") ? "font.bmp" : "font.rom";
        File conflicting = new File(runtime, other);
        if (conflicting.isFile() && !conflicting.delete()) throw new IOException("无法切换运行字库，请重试");
        new File(markers, other).delete();
        return warning;
    }
}
