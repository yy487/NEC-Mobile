using System.Runtime.InteropServices;

namespace NEC.Desktop;

internal static class SessionApi
{
    const string Module = "nec_session.dll";
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl, CharSet=CharSet.Ansi)]
    internal static extern int nec_start(int platform,int mode,string a,string b,int mouse,int midi,int volume);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern IntPtr nec_message();
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern IntPtr nec_debug(int clear,uint address,int bank,out int bytes);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern double nec_fps();
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern int nec_step(int display,int quiet);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern IntPtr nec_pixels(out int width, out int height, int force);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern void nec_key(int key,int down);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern void nec_mouse(int dx,int dy,int buttons);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern uint nec_mouse_reads();
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern void nec_crt([In] byte[] pixels,int width,int height,IntPtr output,int stride,int mode);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern void nec_sound(int volume);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern int nec_audio_failed();
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl, CharSet=CharSet.Ansi)]
    internal static extern int nec_mount(int drive,string file);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl, CharSet=CharSet.Ansi)]
    internal static extern int nec_attached(int drive,string file);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern void nec_reset();
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern int nec_flush();
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl, CharSet=CharSet.Ansi)]
    internal static extern int nec_save(string path);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl, CharSet=CharSet.Ansi)]
    internal static extern int nec_check(string path);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl, CharSet=CharSet.Ansi)]
    internal static extern int nec_restore(string path);
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern void nec_stop();
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    [DllImport(Module, ExactSpelling=true, CallingConvention=CallingConvention.Cdecl)]
    internal static extern IntPtr nec_memory(int action,[In] long[] values,int count);
}
