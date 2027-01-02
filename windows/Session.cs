using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using static NEC.Desktop.SessionApi;

namespace NEC.Desktop;

// The UI only queues commands. All core calls, including state changes and
// media swaps, execute on the emulation thread in the player process.
internal sealed class Session
{
    readonly Game game;
    readonly Preferences options;
    readonly int initialSlot;
    public Session(Game game,Preferences options,int initialSlot)
    {
        this.game=current=game;
        this.options=options;
        this.initialSlot=initialSlot;
        Drives=game.Boot;
        states=new States(game);
        volume=options.Volume;
    }
    readonly ConcurrentQueue<Action> queue = new();
    readonly AutoResetEvent wake = new(false);
    readonly object frameLock = new();
    readonly HashSet<int> pressed = [];
    readonly Stopwatch played = new();
    States states;
    byte[] pixels = [];
    int width,height;
    int displayedFilter;
    bool dirty,opened,reportedAudio,playedFrame;
    volatile bool ready;
    uint initialMouseReads;
    volatile bool mouseActive;
    int mouseButtons, mousePresses;
    volatile bool stop,paused;
    int volume;
    double speed = 1;
    public Drives Drives { get; private set; }
    public event Action<string>? Notice;
    public event Action<string?>? Closed;
    public event Action? Updated;
    public bool Ready => ready;
    public bool MouseEnabled => current.Machine.Mouse;
    public bool MouseActive => mouseActive;
    public int Platform => current.Platform;
    Game current;
    string? error;

    public void Start() => new Thread(Run) { Name="NEC emulation", IsBackground=true }.Start();
    public void Finish() { stop=true; wake.Set(); }
    void Enqueue(Action fn) { if (!stop) { queue.Enqueue(fn); wake.Set(); } }
    public void Pause(bool pause) => Enqueue(() => {
        paused=pause;
        if (pause) { Release(); played.Stop(); nec_sound(0); }
        else { nec_sound(speed==1?volume:0); played.Start(); }
    });
    public void Volume(int value) => Enqueue(() => { volume=value; nec_sound(paused ? 0 : volume); });
    public void Speed(double value) => Enqueue(() => { speed=value; nec_sound(value==1 && !paused ? volume : 0); });
    public void Key(int key,bool down) => Enqueue(() => {
        if (down && paused) return;
        if (down ? pressed.Add(key) : pressed.Remove(key)) nec_key(key,down ? 1:0);
    });
    public void Mouse(int x,int y,int buttons) => Enqueue(() => {
        if (paused || !MouseEnabled) return;
        // A quick down/up pair can reach the queue between guest polls.
        // Preserve its rising edge until the next frame, even during motion.
        mousePresses|=buttons & ~mouseButtons;
        mouseButtons=buttons;
        nec_mouse(x,y,buttons | mousePresses);
    });
    public void ReleaseKeys() => Enqueue(Release);
    public Task<string[]> Inspect(bool step,bool clear,uint address,int bank)
    {
        if(stop || !ready) return Task.FromException<string[]>(new IOException("请等待游戏启动。"));
        var task=new TaskCompletionSource<string[]>(TaskCreationOptions.RunContinuationsAsynchronously);
        Enqueue(()=>{
            try
            {
                if(step)
                {
                    if(!paused) throw new IOException("暂停后才可以逐帧。");
                    if(nec_step(1,1)==0) throw new IOException("未能执行这一帧。");
                    playedFrame=true;
                    Frame();
                }
                var data=nec_debug(clear?1:0,address,bank,out int length);
                if(data==IntPtr.Zero || length is <=0 or >262144) throw new IOException("调试信息暂不可用。");
                var bytes=new byte[length];
                Marshal.Copy(data,bytes,0,length);
                var pages=System.Text.Encoding.GetEncoding(932).GetString(bytes).Split('\f');
                if(pages.Length!=4) throw new IOException("调试接口版本不匹配。");
                string audio=nec_audio_failed()!=0?"不可用":volume==0 || speed!=1?"静音":"音量 "+volume+"%";
                pages[0]+=$"\n\n画面 {width} × {height}   {speed}×   音频 {audio}\n"+
                    $"软驱 A   {game.Label(Drives.A)}\n软驱 B   {game.Label(Drives.B)}";
                if(current.Platform==98)
                    pages[0]+=$"\n硬盘     {game.Label(Drives.Hdd)}\nCD-ROM   {game.Label(Drives.Cd)}";
                task.TrySetResult(pages);
            }
            catch(Exception e) { task.TrySetException(e); }
        });
        return task.Task.WaitAsync(TimeSpan.FromSeconds(5));
    }
    public Task<string> Memory(int action,long[] values)
    {
        var task=new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
        if(stop || !ready) return Task.FromException<string>(new IOException("请等待游戏启动。"));
        Enqueue(()=>{
            if(!paused) { task.TrySetException(new IOException("请先暂停游戏。"));return; }
            string? result=Marshal.PtrToStringUTF8(nec_memory(action,values,values.Length));
            if(result==null) task.TrySetException(new IOException("内存区域不可用。"));
            else task.TrySetResult(result);
        });
        return task.Task;
    }
    private void Release()
    {
        foreach (int key in pressed) nec_key(key,0);
        pressed.Clear();
        mousePresses=mouseButtons=0;
        nec_mouse(0,0,0);
    }
    public void Reset() => Enqueue(() => {
        states.Save(States.Restart,Drives,Capture());
        Release();
        nec_reset();
        WatchMouse();
        Notice?.Invoke("已重启，可从进度恢复到重启前。");
        Updated?.Invoke();
    });
    public void Mount(int drive, string file) => Enqueue(() => {
        if (file!="" && (drive == 0 ? Drives.B : Drives.A) == file)
            throw new IOException("这张盘正在另一台软驱中，请先弹出。");
        if (file!="" && !game.Disks.Any(d => d.File==file && !d.Hard && (current.Platform!=88 || d.Format is "D88" or "88D")))
            throw new IOException("此磁盘与当前机型不兼容。");
        if (nec_mount(drive,file)==0) throw new IOException("内核未接受这张磁盘，请检查格式。");
        Drives = drive == 0 ? Drives with { A=file } : Drives with { B=file };
        Notice?.Invoke($"软驱 {(drive==0?"A":"B")}  ·  {game.Label(file)}");
        Updated?.Invoke();
    });

    public void RemoveState(int slot,string key) => Enqueue(()=>{
        states.Remove(slot,key);
        Updated?.Invoke();
        Notice?.Invoke("已移到回收站，可在游戏详情的进度列表恢复。");
    });
    public void Save(int slot) => Enqueue(() => {
        states.Save(slot,Drives,Capture());
        Updated?.Invoke();
        Notice?.Invoke(States.Label(slot)+" 已保存");
    });
    public void Load(int slot) => Enqueue(() => {
        var target=states.At(slot);
        var next=game with { Platform=target.Platform, Machine=target.Machine };
        target.Drives.Validate(next);
        // Save a rollback point before changing any device. Loading an undo
        // point itself also stays reversible without invalidating the target.
        int backup = slot is >=States.Undo and <States.Rewind ? States.Restart : States.Undo;
        states.Save(backup,Drives,Capture());
        Release();
        try { SwitchTo(target); }
        catch(Exception original)
        {
            try { SwitchTo(states.At(backup)); }
            catch { ready=false; error="恢复失败，已停止会话。上一次进度保留在"+States.Label(backup)+"。"; stop=true; }
            throw new IOException(original.Message);
        }
        Updated?.Invoke();
        Notice?.Invoke("已恢复"+States.Label(slot));
    });
    public void Screenshot() => Enqueue(() => {
        var bitmap=Capture() ?? throw new IOException("尚未收到画面。");
        string album=Path.Combine(game.Folder,"album");
        Directory.CreateDirectory(album);
        States.Png(bitmap,Path.Combine(album,DateTime.Now.ToString("yyyyMMdd-HHmmss-fff")+".png"));
        Notice?.Invoke("截图已保存到资料页");
    });
    private void SwitchTo(StateInfo state)
    {
        if (opened && current.Machine == state.Machine && current.Platform == state.Platform && Drives==state.Drives)
        {
            if (nec_restore(state.Relative)==0) throw new IOException("这个存档和当前内核不兼容。");
            WatchMouse();
        }
        else
        {
            CloseCore();
            Open(state);
        }
    }

    internal static void PrepareSystemBios(string firmware)
    {
        string target=Path.Combine(firmware,"bios.rom");
        if(File.Exists(target)) return;
        using var source=typeof(Session).Assembly.GetManifestResourceStream("NEC.PC98.Bios");
        if(source==null) return;
        if(source.Length!=96*1024) throw new InvalidDataException("内置 PC-98 系统 BIOS 大小不正确。");
        string part=target+"."+Files.Key()+".part";
        try
        {
            using(var output=new FileStream(part,FileMode.CreateNew,FileAccess.Write,FileShare.None))
                source.CopyTo(output);
            File.Move(part,target);
        }
        finally { File.Delete(part); }
    }

    private void Open(StateInfo? state)
    {
        current = state == null ? game : game with { Platform=state.Platform, Machine=state.Machine };
        states = new States(current);
        Drives = state?.Drives ?? game.Boot;
        Drives.Validate(current);
        string firmware = current.Platform==88 ? game.Folder : Path.Combine(game.Folder,"np2kai");
        Directory.CreateDirectory(firmware);
        foreach (var file in Directory.EnumerateFiles(Files.Asset("firmware/pc"+current.Platform)))
        {
            string dest=Path.Combine(firmware,Path.GetFileName(file));
            if (!File.Exists(dest)) File.Copy(file,dest);
        }
        if(current.Platform==98)
        {
            PrepareSystemBios(firmware);
            GameFonts.Prepare(current,firmware);
        }
        else Pc88Fonts.Prepare(current);
        string settings=Path.Combine(game.Folder,"machine.cfg");
        File.WriteAllLines(settings+".part",current.Machine.Lines(current.Platform,Drives),new System.Text.UTF8Encoding(false));
        File.Move(settings+".part",settings,true);
        if (nec_start(current.Platform,current.Machine.Mode,Drives.A,Drives.B,current.Machine.Mouse?1:0,
            current.Machine.Midi?1:0, paused ? 0 : volume)==0)
            throw new IOException("未能启动 PC-"+current.Platform+"。请检查盘位与机型。\n"+Marshal.PtrToStringUTF8(nec_message()));
        opened=true;
        if (state != null && (nec_check(state.Relative)==0 || nec_restore(state.Relative)==0))
            throw new IOException("无法恢复上次进度，原有存档已保留。可从游戏详情选择重新启动。");
        if ((Drives.A!="" && nec_attached(0,Drives.A)==0) || (Drives.B!="" && nec_attached(1,Drives.B)==0))
            throw new IOException("软盘未成功装入，请在磁盘页检查盘位、镜像格式和机型。");
        if (current.Platform==98 && nec_attached(2,Drives.Cd)==0)
            throw new IOException("光盘未能装入，请在磁盘页检查 CUE 和 BIN。");
        WatchMouse();
        ready=true;
        Updated?.Invoke();
    }
    void WatchMouse()
    {
        initialMouseReads=nec_mouse_reads();
        mouseActive=false;
    }
    private void CloseCore()
    {
        ready=false;
        if (!opened) return;
        nec_stop();
        opened=false;
    }
    private void Frame()
    {
        var p=nec_pixels(out int w,out int h,0);
        if (p==IntPtr.Zero) return;
        lock(frameLock)
        {
            width=w; height=h;
            int count=checked(w*h*4);
            if(pixels.Length!=count) pixels=new byte[count];
            Marshal.Copy(p,pixels,0,count);
            dirty=true;
        }
    }
    public WriteableBitmap? Present(WriteableBitmap? target,int filter)
    {
        lock(frameLock)
        {
            if (pixels.Length==0 || (!dirty && filter==displayedFilter && target!=null)) return target;
            // Match the logical resolution even when CRT doubles the physical
            // sample grid. Integer zoom and relative input use Width/Height.
            int scale=filter==0 ? 1 : 2;
            if (target==null || target.PixelWidth!=width*scale || target.PixelHeight!=height*scale || target.DpiX!=96*scale)
                target=new WriteableBitmap(width*scale,height*scale,96*scale,96*scale,PixelFormats.Bgra32,null);
            if(filter==0) target.WritePixels(new Int32Rect(0,0,width,height),pixels,width*4,0);
            else
            {
                target.Lock();
                try
                {
                    nec_crt(pixels,width,height,target.BackBuffer,target.BackBufferStride/4,filter);
                    target.AddDirtyRect(new Int32Rect(0,0,target.PixelWidth,target.PixelHeight));
                }
                finally { target.Unlock(); }
            }
            displayedFilter=filter;
            dirty=false;
            return target;
        }
    }
    private BitmapSource? Capture()
    {
        lock(frameLock)
        {
            if (pixels.Length==0) return null;
            var bitmap=BitmapSource.Create(width,height,96,96,PixelFormats.Bgra32,null,pixels,width*4);
            bitmap.Freeze();
            return bitmap;
        }
    }
    private void Run()
    {
        try
        {
            Open(initialSlot < 0 ? null : states.At(initialSlot));
            played.Start();
            long next=Stopwatch.GetTimestamp();
            long rewind=0;
            int displaySequence=0;
            while(!stop)
            {
                while(queue.TryDequeue(out var work))
                {
                    try { work(); }
                    catch(Exception ex) { Notice?.Invoke(ex.Message); }
                    if(stop) break;
                }
                if(stop) break;
                if(paused) { wake.WaitOne(); next=Stopwatch.GetTimestamp(); continue; }
                long now=Stopwatch.GetTimestamp();
                long wait=(next-now)*1000/Stopwatch.Frequency;
                if (wait>0) { wake.WaitOne((int)Math.Min(wait,50)); continue; }
                if (next<now-Stopwatch.Frequency/8) next=now;
                if (nec_step(++displaySequence % Math.Max(1,(int)speed)==0?1:0,speed==1?0:1)==0)
                    throw new IOException("内核已停止，请检查游戏配置。");
                if ((mousePresses & ~mouseButtons)!=0) nec_mouse(0,0,mouseButtons);
                mousePresses=0;
                if (MouseEnabled && !mouseActive && nec_mouse_reads()!=initialMouseReads)
                    mouseActive=true;
                playedFrame=true;
                Frame();
                next+=(long)(Stopwatch.Frequency/nec_fps()/speed);
                if (!reportedAudio && nec_audio_failed()!=0)
                { reportedAudio=true; Notice?.Invoke("无法打开音频设备，可继续静音运行。"); }
                if (options.RewindSeconds>0 && played.ElapsedMilliseconds-rewind>=options.RewindSeconds*1000L)
                {
                    rewind=played.ElapsedMilliseconds;
                    try { states.Save(States.Rewind,Drives,Capture()); }
                    catch(Exception e) { rewind=long.MaxValue/2; Notice?.Invoke("倒带暂停 · "+e.Message); }
                }
            }
            if (ready && playedFrame && error==null)
            {
                Release();
                states.Save(States.Auto,Drives,Capture(),initialSlot<0);
                if (nec_flush()==0) throw new IOException("磁盘同步失败，请保留游戏目录。");
            }
        }
        catch(Exception ex) { error=ex.Message; }
        finally
        {
            played.Stop();
            CloseCore();
            if (playedFrame)
            {
                try { (game with { LastPlay=DateTimeOffset.Now, Seconds=game.Seconds+(long)played.Elapsed.TotalSeconds }).Save(); }
                catch(Exception ex) { error ??= ex.Message; }
            }
            Closed?.Invoke(error);
        }
    }
}
