package org.necmobile;

import org.json.JSONObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Private, read-only optical media. A CUE and its BINs are one library item. */
final class CdRom {
    final String cue, name;
    final int parts, tracks;
    final long bytes;

    CdRom(String cue,String name,int parts,int tracks,long bytes) throws IOException {
        if(!cue.matches("cd[0-9a-f]{12}\\.cue") || parts<1 || parts>99 || tracks<1 || tracks>99 || bytes<=0)
            throw new IOException("光盘记录无效");
        this.cue=cue;this.name=name;this.parts=parts;this.tracks=tracks;this.bytes=bytes;
    }
    CdRom(JSONObject item) throws Exception {
        this(item.getString("cue"),item.getString("name"),item.getInt("parts"),item.getInt("tracks"),item.getLong("bytes"));
    }
    JSONObject row() throws Exception {
        return new JSONObject().put("cue",cue).put("name",name).put("parts",parts).put("tracks",tracks).put("bytes",bytes);
    }
    String label(){return name+" · "+tracks+" 轨";}
    List<String> members(){
        List<String> list=new ArrayList<>();
        list.add(cue);
        for(int i=1;i<=parts;i++)list.add(cue.substring(0,14)+"-"+i+".bin");
        return list;
    }
    static String configured(String config) throws IOException {
        for(String line:config.split("\n"))if(line.startsWith("startup_cd_rom=")){
            String path=line.substring("startup_cd_rom=".length());
            if(path.isEmpty())return "";
            if(!path.matches("cd/cd[0-9a-f]{12}\\.cue"))throw new IOException("存档光盘路径无效");
            return path.substring(3);
        }
        return "";
    }
    private static int inspect(File dir,String cue) throws IOException {
        int result=Native.cdInfo(new File(dir,cue).getAbsolutePath());
        if(result==-1)throw new IOException("光盘数据无法读取，请补齐 CUE 引用的 BIN");
        if(result==-2)throw new IOException("不支持的轨道格式，请使用 BINARY 的 MODE1/2048、MODE1/2352、MODE2/2352 或 AUDIO");
        if(result<=0)throw new IOException("请检查 CUE 轨号、INDEX、PREGAP 和 BIN 长度，首轨需为数据轨");
        return result;
    }
    void validate(File gameDir) throws IOException {
        File dir=new File(gameDir,"cd");
        long size=0;
        for(String member:members()){
            File file=new File(dir,member);
            if(!file.isFile() || Files.isSymbolicLink(file.toPath()))throw new IOException("光盘文件缺失，请补齐 CUE 和所有 BIN");
            if(!member.equals(cue))size+=file.length();
        }
        if(size!=bytes || inspect(dir,cue)!=tracks)throw new IOException("光盘轨道与记录不符，请检查 CUE 和 BIN");
    }

    // Resolve references during selection, before streaming any potentially
    // large BIN. The order in a ZIP or SAF directory is irrelevant.
    static final class Plan {
        private static final Pattern FILE=Pattern.compile("(?i)^FILE\\s+(?:\"([^\"]+)\"|([^\"]+?))\\s+BINARY$");
        private final Map<String,String> targets=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final List<Sheet> sheets=new ArrayList<>();
        private static final class Sheet {
            final String id="cd"+UUID.randomUUID().toString().replace("-","").substring(0,12);
            final StringBuilder text=new StringBuilder();
            String name;
            int parts;
        }
        boolean present(){return !sheets.isEmpty();}
        int count(){return sheets.size();}
        private static String path(String raw) throws IOException {
            String name=raw.replace('\\','/');
            while(name.startsWith("./"))name=name.substring(2);
            for(String part:name.split("/",-1))
                if(part.isEmpty() || part.equals(".") || part.equals("..") || part.matches("(?s).*[\\p{Cntrl}:].*"))
                    throw new IOException("CUE 中的 BIN 路径无效，请使用同目录或子目录中的相对文件名");
            return name;
        }
        void add(String relative,InputStream input) throws IOException {
            if(input==null || sheets.size()>=32)throw new IOException("无法读取光盘或超过 32 张光盘上限");
            String full=path(relative), parent=full.substring(0,full.lastIndexOf('/')+1);
            Sheet sheet=new Sheet();
            sheet.name=full.substring(parent.length());
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            Library.copy(input,buffer,65536);
            byte[] data=buffer.toByteArray();
            String text;
            try { text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString(); }
            catch(CharacterCodingException legacy){text=new String(data,DosLibrary.OEM);}
            if(text.startsWith("\ufeff"))text=text.substring(1);
            for(String raw:text.split("[\\r\\n]+")){
                String line=raw.trim();
                if(line.isEmpty())continue;
                String op=line.split("[ \\t]",2)[0].toUpperCase(Locale.ROOT);
                switch(op){
                    case "REM":case "TITLE":case "PERFORMER":case "CATALOG":case "ISRC":
                    case "FLAGS":case "SONGWRITER":case "CDTEXTFILE":break;
                    case "FILE":
                        Matcher match=FILE.matcher(line);
                        if(!match.matches() || sheet.parts>=99)throw new IOException("CUE 仅支持 BINARY 格式，最多 99 个 BIN");
                        String ref=path(match.group(1)!=null?match.group(1):match.group(2));
                        if(!ref.toLowerCase(Locale.ROOT).endsWith(".bin"))throw new IOException("CUE 的 FILE 需要引用 BIN 文件");
                        String target=sheet.id+"-"+(++sheet.parts)+".bin";
                        if(targets.put(parent+ref,target)!=null)throw new IOException("CUE 重复引用同一 BIN · "+ref);
                        sheet.text.append("FILE \"").append(target).append("\" BINARY\n");
                        break;
                    case "TRACK":case "INDEX":case "PREGAP":
                        sheet.text.append(line.toUpperCase(Locale.ROOT)).append('\n');break;
                    default:throw new IOException("不支持的 CUE 指令 · "+op);
                }
            }
            if(sheet.parts==0)throw new IOException("CUE 缺少 FILE 引用");
            sheets.add(sheet);
        }
        boolean accepts(String relative) throws IOException {
            if(!present())return false;
            String lower=relative.toLowerCase(Locale.ROOT);
            return lower.endsWith(".cue") || (lower.endsWith(".bin") && targets.containsKey(path(relative)));
        }
        long stage(File gameDir,String relative,InputStream input) throws IOException {
            if(relative.toLowerCase(Locale.ROOT).endsWith(".cue"))return 0;
            File dir=new File(gameDir,"cd");
            if(!dir.isDirectory() && !dir.mkdirs())throw new IOException("无法准备光盘目录");
            File file=new File(dir,targets.get(path(relative)));
            if(!file.createNewFile())throw new IOException("光盘 BIN 有重名，请检查大小写和目录");
            try(FileOutputStream out=new FileOutputStream(file)){
                long size=Library.copy(input,out,1L<<30);
                out.getFD().sync();
                return size;
            }
        }
        void finish(File gameDir,GameLibrary.Game game) throws IOException {
            if(!present())return;
            File dir=new File(gameDir,"cd");
            for(Map.Entry<String,String> entry:targets.entrySet())
                if(!new File(dir,entry.getValue()).isFile())throw new IOException("请一起导入 CUE 引用的 BIN · "+entry.getKey());
            sheets.sort(Comparator.comparing(s->s.name,String.CASE_INSENSITIVE_ORDER));
            for(Sheet sheet:sheets){
                String cue=sheet.id+".cue";
                File dest=new File(dir,cue);
                if(!dest.createNewFile())throw new IOException("光盘名称冲突");
                try(FileOutputStream out=new FileOutputStream(dest)){
                    out.write(sheet.text.toString().getBytes(StandardCharsets.US_ASCII));out.getFD().sync();
                }
                long bytes=0;
                for(int i=1;i<=sheet.parts;i++)bytes+=new File(dir,sheet.id+"-"+i+".bin").length();
                game.cds.add(new CdRom(cue,sheet.name,sheet.parts,inspect(dir,cue),bytes));
            }
            if(game.cd.isEmpty())game.cd=game.cds.get(0).cue;
        }
    }
}
