package org.necmobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

/**
 * The known TBS installer format, ported from tokyo_twilight_busters_pc98/src/lib.rs.
 * A matching extension alone never authorizes a merge. Validate every member and
 * per-volume path set before applying the installer's last-disk-wins rule.
 */
final class TbsInstaller {
    // SHA-256 over sorted relative paths, joined with LF. Text and graphics may change.
    private static final String[] CATALOGS={
        "3219194e307d973d6ed2083e74cc19cd7389e1ba16c5298dce467647f063c5af",
        "6050afb4609d7000da32cd70cbc495d2c598ddcaea635ea8c386c808c6a3a6fe",
        "b580e196affa9827d2d3a3422437e48ccdd9c7503a054e3a55cbba0c95b1080f",
        "95462183f7eaa2e30d02c58a7afb88971fc9a2f501b5253a131cd888de7ec587",
        "0f7539cc0d053062237ab6fe753aaaf55b0bdb3d2880ff75483f0647c747ce10",
        "8ce8029b5be91969d6ab9441ec59b7876d2fd6fc77e4a5e3f09fd682b25fd4d5",
        "70391e3e93ce894a6c46fbc9510ea89dc2fd93f2a6af2d231eb2298bf132723c",
        "94dd3600c19aefd96dc4e3aafca4c4f5c2cb314251a85bdc907f63c84cbca2dc",
        "1f2f0d5e74bbeca41870aa08f6a1f6851f71d45f8b22f3840773e51eb047b4a9",
        "375ab9113637969e03e9c54c67507305b854149c27ad0e580bd64ef2d9fa37c7"
    };
    static String name(int n){return String.format(Locale.ROOT,"TBS%02d.INS",n);}
    private static void require(boolean valid,String reason)throws IOException{
        if(!valid)throw new IOException("TBS 安装包校验失败 · "+reason);
    }
    private static int readInt(byte[] bytes,int at){
        return (bytes[at]&255)|((bytes[at+1]&255)<<8)|((bytes[at+2]&255)<<16)|(bytes[at+3]<<24);
    }
    private static byte[] decompress(byte[] bytes,int at,int packed,int size)throws IOException{
        byte[] output=new byte[size];
        if(packed==0){ Arrays.fill(output,(byte)0xff);return output; }
        if(packed==size){System.arraycopy(bytes,at,output,0,size);return output;}
        int end=at+packed, written=0, cursor=0xfee;
        byte[] ring=new byte[4096];
        for(int i=0;i<256;i++){
            Arrays.fill(ring,13*i,13*i+13,(byte)i);
            ring[0xd00+i]=(byte)i;ring[0xe00+i]=(byte)(255-i);
        }
        Arrays.fill(ring,0xf80,0xfee,(byte)' ');
        while(written<size){
            require(at<end,"LZSS 标志截断");
            int flags=bytes[at++]&255;
            for(int bit=0;bit<8 && written<size;bit++){
                boolean literal=(flags&(1<<bit))!=0;
                require(end-at>=(literal?1:2),"LZSS 数据截断");
                int low=bytes[at++]&255,high=literal?0:bytes[at++]&255;
                int count=literal?1:(high&15)+3, source=low|((high&0xf0)<<4);
                require(count<=size-written,"LZSS 长度错误");
                for(int k=0;k<count;k++){
                    int pos=(source+k)&4095;
                    require(literal || pos<0xfee+written,"LZSS 字典引用越界");
                    byte value=literal?(byte)low:ring[pos];
                    output[written++]=ring[cursor]=value;
                    cursor=(cursor+1)&4095;
                }
            }
        }
        require(at==end,"LZSS 尾部有未知数据");
        return output;
    }

    private final File stage;
    private final Map<String,File> tree=new LinkedHashMap<>();
    private long remaining=28L<<20;
    TbsInstaller(File stage){this.stage=stage;tree.put("TBS",stage);}
    private void put(String path,byte[] bytes)throws IOException{
        File file=File.createTempFile("member-",".tmp",stage);
        try(FileOutputStream out=new FileOutputStream(file)){out.write(bytes);}
        tree.put(path,file);
    }
    private void readDisk(int n,File archive)throws Exception{
        require(archive!=null && archive.isFile() && archive.length()<=2*1024*1024,name(n));
        byte[] bytes=Files.readAllBytes(archive.toPath());
        List<String> dirs=new ArrayList<>();
        Set<String> members=new TreeSet<>();
        for(int at=0,rows=0;at<bytes.length;){
            require(++rows<=512 && bytes.length-at>=25,"条目头无效");
            int end=at;
            while(end<at+12 && bytes[end]!=0)end++;
            String part=new String(bytes,at,end-at,StandardCharsets.US_ASCII);
            int attr=bytes[at+12]&255,size=readInt(bytes,at+17),packed=readInt(bytes,at+21);
            at+=25;
            require(size>=0 && size<=remaining && packed>=0 && packed<=bytes.length-at,"条目大小越界");
            if(attr==8){
                require("************".equals(part) && dirs.isEmpty() && size==0 && packed==0 && at==bytes.length,"结束标记错误");
                byte[] hash=MessageDigest.getInstance("SHA-256").digest(String.join("\n",members).getBytes(StandardCharsets.US_ASCII));
                StringBuilder digest=new StringBuilder();
                for(byte b:hash)digest.append(String.format(Locale.ROOT,"%02x",b&255));
                require(CATALOGS[n-1].equals(digest.toString()),name(n)+" 文件目录与已验证版本不符");
                return;
            }
            if(attr==16 && "..".equals(part)){
                require(size==0 && packed==0 && !dirs.isEmpty(),"目录越界");
                dirs.remove(dirs.size()-1);continue;
            }
            require(part.matches("[A-Z0-9_$-]{1,8}(?:\\.[A-Z0-9_$-]{1,3})?"),"无效 DOS 短名");
            require(!part.matches("(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?"),"保留设备名");
            String path=dirs.isEmpty()?part:String.join("/",dirs)+"/"+part;
            if(attr==16){
                require(size==0 && packed==0 && dirs.size()<8,"目录项无效");
                dirs.add(part);
                require(tree.putIfAbsent("TBS/"+path,stage)==null || tree.get("TBS/"+path)==stage,"目录冲突");
                continue;
            }
            require((attr==0 || attr==32) && members.add(path) && tree.get("TBS/"+path)!=stage,"重复或未知文件项");
            remaining-=size;
            byte[] payload=decompress(bytes,at,packed,size);
            if(path.equals("TBS.EXE"))require(payload.length>64 && payload[0]=='M' && payload[1]=='Z',"主程序无效");
            put("TBS/"+path,payload);
            at+=packed;
        }
        throw new IOException(name(n)+" 缺少结束标记");
    }
    Map<String,File> expand(Map<String,File> packages)throws Exception{
        for(int i=1;i<=10;i++)readDisk(i,packages.get(name(i)));
        // TBS requires 560 KiB conventional memory. Use a small DOS shell in place
        // of the resident FreeCOM interpreter. All game files remain unchanged.
        put("CONFIG.SYS","BUFFERS=5\r\nFILES=10\r\nSHELL=A:\\TBSBOOT.COM\r\n".getBytes(StandardCharsets.US_ASCII));
        put("TBSBOOT.COM",bootShell());
        return tree;
    }
    private static byte[] bootShell() {
        // COM base is PSP:0100. Stack ends at +0400; keep 40h paragraphs.
        String code="bc0004 bb4000 b44a cd21 " + // SP=0400, BX=0040, DOS resize
                "ba4001 b43b cd21 " +           // chdir DS:0140 = \TBS
                "8cd8 a35401 a35801 a35c01 " +  // DS into tail and FCB segments
                "bb5001 ba4501 b8004b cd21 " +  // ES:0150 parameters, DS:0145 TBS.EXE
                "b400 cd18 ebfa";               // Wait for keyboard after game exits
        String params="0000 8000 0000 5c00 0000 6c00 0000"; // env, PSP tail, FCBs
        byte[] payload=new byte[94];
        hex(payload,0,code);hex(payload,80,params);
        byte[] names="\\TBS\0TBS.EXE\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(names,0,payload,64,names.length);
        return payload;
    }
    private static void hex(byte[] target,int at,String text){
        String bytes=text.replace(" ","");
        for(int i=0;i<bytes.length();i+=2)target[at++]=(byte)Integer.parseInt(bytes.substring(i,i+2),16);
    }
}
