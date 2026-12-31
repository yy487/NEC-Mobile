using System.Buffers.Binary;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

namespace NEC.Desktop;

internal static class MediaProbe
{
    public const string Filter = "*.d88;*.88d;*.d98;*.98d;*.fdi;*.nfd;*.xdf;*.hdm;*.hdi;*.nhd;*.hdd;*.thd";
    private static readonly HashSet<string> Types = new(Filter.Split(';').Select(s => s[1..]), StringComparer.OrdinalIgnoreCase);
    public static bool IsDisk(string file) => Types.Contains(Path.GetExtension(file));

    [DllImport("nec_media.dll", CharSet = CharSet.Unicode, ExactSpelling = true, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int nec_probe_v1(string path, out long size, out int packed, out int count);

    [DllImport("nec_media.dll", CharSet = CharSet.Unicode, ExactSpelling = true, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int nec_convert_v1(string input, string output, int level, long offset, long length);

    public static (long Size, bool Packed, int Count) Inspect(string path)
    {
        int rc = nec_probe_v1(path, out long size, out int packed, out int count);
        return rc switch
        {
            0 when size <= 4L << 30 => (size, packed != 0, count),
            0 => throw new IOException("单张磁盘超过 4 GiB。"),
            2 => throw new IOException("镜像头或分盘信息无效。"),
            3 => throw new IOException("需要完整的 FreeDOS v2 模板。"),
            _ => throw new IOException("无法读取磁盘，请检查文件或压缩格式。")
        };
    }

    public static void Convert(string source, string destination, int level = 0, long offset = 0, long bytes = 0)
    {
        int rc = nec_convert_v1(source, destination, level, offset, bytes);
        if (rc != 0) throw new IOException(rc switch
        {
            1 => "无法打开原盘或磁盘范围无效。",
            2 => "无法新建磁盘，请检查目标位置。",
            _ => "转换失败，请检查镜像、模板或可用空间。"
        });
    }

    public static void Export(string source, string dest)
    {
        if (string.Equals(Path.GetFullPath(source), Path.GetFullPath(dest), StringComparison.OrdinalIgnoreCase))
            throw new IOException("请选择新的导出位置。");
        string temp = dest + "." + Files.Key() + ".part";
        try { Convert(source, temp); File.Move(temp, dest, false); }
        finally { File.Delete(temp); }
    }

    // Split D88 containers into independent working files so both cores can
    // mount any embedded disk. The original archive or image remains intact.
    public static List<Disk> Prepare(string file, string label, string dir, int level)
    {
        var (size, packed, count) = Inspect(file);
        string ext = Path.GetExtension(file).ToLowerInvariant();
        bool d88 = ext is ".d88" or ".88d" or ".d98" or ".98d";
        string plain = file;
        if (packed)
        {
            plain = Path.Combine(dir, Files.Key() + ".raw");
            Convert(file, plain);
        }
        var result = new List<Disk>();
        using var reader = File.OpenRead(plain);
        long offset = 0;
        byte[] header = new byte[32];
        for (int i = 0; i < count; i++)
        {
            reader.Position = offset;
            reader.ReadExactly(header);
            if (header.AsSpan().StartsWith("T98FDDIMAGE."u8)) ext = ".nfd";
            if (ext == ".nfd" && !header.AsSpan().StartsWith("T98FDDIMAGE.R0\0"u8) &&
                !header.AsSpan().StartsWith("T98FDDIMAGE.R1\0"u8)) throw new IOException("不支持的 NFD 格式。");
            long bytes = count > 1 ? BinaryPrimitives.ReadUInt32LittleEndian(header.AsSpan(28)) : size;
            int hint = (ext is ".d88" or ".88d") && header[27] != 0x20 ? 88 : 98;
            string name = label, title = "";
            if (d88 && !header.AsSpan().StartsWith("M88 RawDiskImage"u8))
            {
                int end = Array.IndexOf(header, (byte)0, 0, 17);
                title = Encoding.GetEncoding(932).GetString(header, 0, end < 0 ? 17 : end).Trim();
                title = new string(title.Where(c=>!char.IsControl(c)).ToArray());
            }
            if (d88 && count > 1)
            {
                name = $"{Path.GetFileNameWithoutExtension(label)} · {i + 1:00}" +
                       (title.Length == 0 ? "" : " " + title) + ext;
            }
            if(d88 && header.AsSpan().StartsWith("M88 RawDiskImage"u8)) { title="M88 RawDiskImage"; hint=88; }
            string key = "d" + Files.Key()[..12] + ext;
            string dest = Path.Combine(dir, key);
            Convert(plain, dest, level, offset, bytes);
            bool compressed = level != 0;
            if (compressed && new FileInfo(dest).Length >= bytes)
            {
                File.Delete(dest);
                Convert(plain, dest, 0, offset, bytes);
                compressed = false;
            }
            result.Add(new(key, name, bytes, compressed, hint) { DiskTitle=title });
            offset += bytes;
        }
        reader.Dispose();
        if (plain != file) File.Delete(plain);
        return result;
    }
}
