package org.necmobile;

import android.system.ErrnoException;
import android.system.Os;
import java.io.*;
import java.util.UUID;

/** Logical image bytes, including all in-game writes. Physical paths stay stable for snapshots. */
final class MediaInput extends InputStream {
    private static final long MAGIC=0x4e45435a39383801L; // NECZ988 + version, read by DataInput
    static final long LIMIT=4L<<30;
    static final int NORMAL=9, DEEP=19, RAW=0;
    private RandomAccessFile raw;
    private long handle;
    private final byte[] single=new byte[1];
    static int level(android.content.Context context) {
        int selected=context.getSharedPreferences("storage",0).getInt("diskLevel",NORMAL);
        return selected==RAW || selected==DEEP ? selected : NORMAL;
    }
    static long allocated(File file) {
        try {return android.system.Os.stat(file.getPath()).st_blocks*512L;}
        catch(ErrnoException unavailable){return file.length();}
    }

    MediaInput(File file) throws IOException {
        RandomAccessFile in=new RandomAccessFile(file,"r");
        try {
            if(in.length()>=8 && in.readLong()==MAGIC) handle=Native.mediaOpen(file.getAbsolutePath());
            else { in.seek(0); raw=in; }
        } finally { if(raw==null) in.close(); }
    }
    static boolean packed(File file) throws IOException {
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            return in.length()>=8 && in.readLong()==MAGIC;
        }
    }
    static long size(File file) throws IOException {
        return packed(file) ? Native.mediaSize(file.getAbsolutePath()) : file.length();
    }
    private long active() throws IOException {
        if(handle==0) throw new IOException("磁盘已关闭");
        return handle;
    }
    void seek(long offset) throws IOException {
        if(raw!=null) raw.seek(offset);
        else Native.mediaSeek(active(),offset,0);
    }
    long length() throws IOException {
        if(raw!=null) return raw.length();
        long pos=Native.mediaSeek(active(),0,1);
        long size=Native.mediaSeek(handle,0,2);
        seek(pos);
        return size;
    }
    @Override public int read() throws IOException { return read(single,0,1)<0 ? -1 : single[0]&255; }
    @Override public int read(byte[] b,int off,int len) throws IOException {
        if(off<0 || len<0 || off>b.length-len) throw new IndexOutOfBoundsException();
        if(len==0) return 0;
        return raw!=null ? raw.read(b,off,len) : Native.mediaRead(active(),b,off,len);
    }
    @Override public void close() throws IOException {
        if(raw!=null) {raw.close();raw=null;}
        if(handle!=0) {Native.mediaClose(handle);handle=0;}
    }

    static long create(InputStream in,File target,int level,boolean share) throws IOException {
        return Native.pack(in,target.getAbsolutePath(),LIMIT,level,share);
    }
    // Caller owns either a private staging disk or a stopped game. Never modify the source in place.
    static boolean convert(File file,int level) throws IOException {
        if(level==RAW && !packed(file)) return false;
        File pending=new File(file.getParentFile(),UUID.randomUUID()+".pending.necz");
        long before=file.length(), time=file.lastModified();
        boolean created=false;
        try {
            try(MediaInput source=new MediaInput(file)) {
                long size=source.length();
                long read=create(source,pending,level,file.getName().endsWith(".hdi") && size>=32034816);
                created=true;
                if(read!=size) throw new IOException("磁盘读取不完整");
            }
            if(level!=RAW && (pending.length()>=before || allocated(pending)>allocated(file))) return false;
            if(file.length()!=before || file.lastModified()!=time) throw new IOException("磁盘正在使用");
            Os.rename(pending.getPath(),file.getPath());
            return true;
        } catch(ErrnoException e) { throw new IOException("磁盘替换失败",e); }
        finally { if(created) pending.delete(); }
    }
}
