package org.necmobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class DiskFormats {
    static boolean accepts(int platform, String name) {
        return name.matches(platform == 88 ? "(?i).*\\.(d88|88d)$" : "(?i).*\\.(d88|88d|d98|98d|fdi|nfd|hdi|nhd|hdd|thd|xdf|hdm)$");
    }
    static byte[] prefix(BufferedInputStream input) throws IOException {
        input.mark(64);
        byte[] bytes = new byte[64]; int size = 0, read;
        while (size < bytes.length && (read = input.read(bytes, size, bytes.length - size)) != -1) size += read;
        input.reset();
        return java.util.Arrays.copyOf(bytes, size);
    }
    static String extension(int platform, String name, byte[] prefix) throws IOException {
        String magic = new String(prefix, 0, Math.min(prefix.length, 15), StandardCharsets.US_ASCII);
        if (platform == 98 && magic.startsWith("T98FDDIMAGE.")) {
            if (!magic.equals("T98FDDIMAGE.R0\0") && !magic.equals("T98FDDIMAGE.R1\0"))
                throw new IOException("不支持的 NFD 版本");
            return "nfd";
        }
        if (!accepts(platform, name)) return "";
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (extension.equals("nfd")) throw new IOException("文件不是有效的 NFD 磁盘镜像");
        return extension;
    }
}
