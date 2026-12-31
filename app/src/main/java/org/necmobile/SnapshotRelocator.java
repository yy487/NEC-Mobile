package org.necmobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

/** Rebase only the two formats that actually store host paths. Never scan or edit guest RAM. */
final class SnapshotRelocator {
    private final int platform;
    private final String oldDirectory;
    private final File newDirectory;
    private final Map<String,String> media;
    private static final long MACHINE_LIMIT=512L<<20;

    SnapshotRelocator(int platform,String oldDirectory,File newDirectory,Map<String,String> media) {
        this.platform=platform;
        this.oldDirectory=oldDirectory;
        this.newDirectory=newDirectory;
        this.media=media;
    }

    // Android exposes the same private directory under two names for the primary user.
    static String canonical(String path) {
        return path.startsWith("/data/data/") ? "/data/user/0/"+path.substring(11) : path;
    }

    private String disk(String path) throws IOException {
        if(path.isEmpty())return "";
        String name=media.get(canonical(path));
        if(name==null)throw new IOException("备份中的即时档引用了未备份的磁盘");
        if(name.startsWith("cd/"))return name;
        // GameLibrary.resolve() canonicalizes media independently of the host directory.
        return new File(newDirectory,"media/"+name).getCanonicalPath();
    }

    private static void check(boolean ok) throws IOException {
        if(!ok)throw new IOException("即时档结构或盘位与备份不符，未恢复");
    }

    private static void number(DataOutputStream out,int value) throws IOException {
        out.writeInt(Integer.reverseBytes(value));
    }
    private static void text(DataOutputStream out,String value,int limit) throws IOException {
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
        check(bytes.length<=limit);
        number(out,bytes.length);
        out.write(bytes);
    }

    void relocate(File folder) throws IOException {
        byte[][] raw=Native.snapshotInfo(folder.getAbsolutePath(),oldDirectory,platform);
        check(raw!=null && raw.length==8);
        String[] value=new String[8];
        for(int i=0;i<value.length;i++){
            value[i]=new String(raw[i],StandardCharsets.UTF_8);
            check(Arrays.equals(raw[i],value[i].getBytes(StandardCharsets.UTF_8)));
        }
        String a=disk(value[2]), b=disk(value[4]), hard=disk(value[6]);
        String cue=CdRom.configured(value[1]);
        String cd=cue.isEmpty()?"":disk("cd/"+cue);
        StringBuilder cfg=new StringBuilder();
        for(String line:value[1].split("\n")){
            if(line.isEmpty())continue;
            int eq=line.indexOf('=');
            check(eq>0 && line.indexOf('\r')<0);
            String key=line.substring(0,eq);
            // Startup floppy settings may still point to an ejected (since deleted) disk.
            switch(key){
                case "startup_floppy_a": line=key+"="+a; break;
                case "startup_floppy_b": line=key+"="+b; break;
                case "startup_hard_disk": line=key+"="+hard; break;
                case "midi_soundfont": continue; // Resolved at startup from the local selection.
            }
            cfg.append(line).append('\n');
        }
        if(!hard.isEmpty())cfg.append("host_hard_disk=").append(hard).append('\n');
        if(!value[7].equals("auto"))cfg.append("startup_boot_device=").append(value[7]).append('\n');
        File host=new File(folder,"host.bin");
        try(FileOutputStream stream=new FileOutputStream(host); DataOutputStream out=new DataOutputStream(stream)){
            out.writeBytes("NECSTATE024");
            number(out,platform);
            number(out,Integer.parseInt(value[0]));
            text(out,newDirectory.getAbsolutePath(),4096);
            text(out,cfg.toString(),16384);
            text(out,a,4096);number(out,Integer.parseInt(value[3]));
            text(out,b,4096);number(out,Integer.parseInt(value[5]));
            stream.getFD().sync();
        }
        File compressed=new File(folder,"machine.bin.gz"), plain=new File(folder,"machine.bin");
        check(compressed.isFile()!=plain.isFile() && new File(folder,"midi.bin").length()>0);
        File machine=compressed.isFile() ? compressed : plain;
        check(machine.length()>0 && machine.length()<=MACHINE_LIMIT);
        if(platform==98){
            File target=File.createTempFile("rebase-", ".tmp",folder);
            try(FileInputStream source=new FileInputStream(machine);
                DataInputStream in=new DataInputStream(compressed.isFile() ? new GZIPInputStream(source,65536) : source);
                FileOutputStream output=new FileOutputStream(target);
                GZIPOutputStream out=new GZIPOutputStream(output,65536){{def.setLevel(Deflater.BEST_SPEED);}}){
                rewriteNp2(in,out,a,b,hard,cd);
                out.finish();
                output.getFD().sync();
            }
            Files.move(target.toPath(),compressed.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if(machine.equals(plain))Files.delete(plain.toPath());
        }else if(compressed.isFile()){
            try(InputStream in=new GZIPInputStream(new FileInputStream(compressed),65536)){
                long bytes=Library.copy(in,new OutputStream(){
                    @Override public void write(int ignored){}
                    @Override public void write(byte[] buffer,int start,int size){}
                },16L<<20);
                check(bytes>0);
            }
        }
    }

    // NP2kai statsave.c writes 4 STATPATHs in FDD and 12 device bytes followed
    // by one STATPATH for each populated device in SXSI. Android MAX_PATH=4096.
    private static final int PATH=4096, RECORD=PATH+16;

    private static int le32(byte[] v,int off){
        return (v[off]&255)|((v[off+1]&255)<<8)|((v[off+2]&255)<<16)|(v[off+3]<<24);
    }
    private void pathRecord(DataInputStream in,OutputStream out,String expected) throws IOException {
        byte[] record=new byte[RECORD];in.readFully(record);
        int end=0;
        while(end<PATH && record[end]!=0)end++;
        check(end<PATH);
        String path=new String(record,0,end,StandardCharsets.UTF_8);
        check(disk(path).equals(expected));
        byte[] bytes=expected.getBytes(StandardCharsets.UTF_8);
        check(bytes.length<PATH);
        Arrays.fill(record,0,PATH,(byte)0);
        System.arraycopy(bytes,0,record,0,bytes.length);
        out.write(record);
    }
    private void rewriteNp2(DataInputStream in,OutputStream out,String a,String b,String hard,String cd) throws IOException {
        byte[] header=new byte[48], section=new byte[16], buffer=new byte[65536];
        in.readFully(header);
        check(new String(header,0,16,StandardCharsets.US_ASCII).equals("Neko Project II\0") && le32(header,44)==10850);
        out.write(header);
        long total=header.length;
        boolean fdd=false,sxsi=false,hdd=false;
        for(int n=0;n<256;n++){
            in.readFully(section);
            String name=new String(section,0,10,StandardCharsets.US_ASCII).replace("\0","");
            int size=le32(section,12);
            check(size>=0 && (n!=0 || name.equals("PCCORE")));
            total+=16L+size;
            check(total<=MACHINE_LIMIT);
            out.write(section);
            int left=(size+15)&~15;
            if(name.equals("FDD")){
                check(!fdd && size==4*RECORD);
                fdd=true;
                for(String disk:new String[]{a,b,"",""})pathRecord(in,out,disk);
                left-=size;
            }else if(name.equals("SXSI")){
                check(!sxsi && size>=12);
                sxsi=true;
                byte[] devices=new byte[12];
                in.readFully(devices);
                out.write(devices);
                int used=12;
                if(!cd.isEmpty())check(devices[2]==2);
                for(int i=0;i<devices.length;i++)if(devices[i]!=0){
                    byte type=devices[i];
                    check(type==2 || (type==1 && !hdd && !hard.isEmpty()));
                    if(type==1)hdd=true;
                    used+=RECORD;
                    check(used<=size);
                    pathRecord(in,out,type==1?hard:i==2?cd:"");
                }
                check(used==size);
                left-=size;
            }else if(name.equals("TERMINATE")){
                check(size==0 && fdd && sxsi && hdd==!hard.isEmpty() && in.read()==-1);
                return;
            }
            while(left>0){
                int count=Math.min(left,buffer.length);
                in.readFully(buffer,0,count);out.write(buffer,0,count);
                left-=count;
            }
        }
        throw new IOException("即时档缺少结束标记");
    }
}
