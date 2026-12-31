package org.necmobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** A single game is the transaction unit. Import always creates a new private game. */
final class GameBackup {
    private static final String FORMAT="NEC-GAME-1";
    private static final String INPUT="input-restore.json", FONT="backup.sf2";
    private static final long MIB=1L<<20, MAX_TOTAL=16L<<30, MAX_META=4*MIB;
    private static final int MAX_FILES=12000;
    private final Context context;
    private final GameLibrary library;
    private final int platform;

    private GameBackup(Context context,int platform) throws IOException {
        check(platform==88 || platform==98,"无效平台");
        AppStorage.requireStopped(context);
        this.context=context;
        this.platform=platform;
        library=new GameLibrary(context,platform);
    }

    static String soundFont(Context context,File directory) {
        File custom=new File(directory,FONT);
        return custom.isFile() ? custom.getAbsolutePath() : new SoundFonts(context).selectedPath();
    }

    private static void check(boolean condition,String reason) throws IOException {
        if(!condition)throw new IOException(reason);
    }
    private static String prefix(String id,int platform) { return "input."+id+"."+platform; }

    // The player owns its preferences in :emulation. Install only the new game's
    // values on first launch, never rewrite another process's entire preferences.
    static SharedPreferences applyInput(Context context,File gameDir,String id,int platform){
        SharedPreferences prefs=context.getSharedPreferences("player",Context.MODE_PRIVATE);
        File file=new File(gameDir,INPUT);
        if(id==null || !file.isFile())return prefs;
        try{
            JSONObject data=new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
            SharedPreferences.Editor edit=prefs.edit();
            for(Iterator<String> it=data.keys();it.hasNext();){
                String suffix=it.next();
                String key=prefix(id,platform)+suffix;
                Object value=data.get(suffix);
                if(suffix.equals(".preset"))edit.putString(key,(String)value);
                else if(value instanceof Boolean)edit.putBoolean(key,(Boolean)value);
                else if(value instanceof Number)edit.putInt(key,((Number)value).intValue());
            }
            if(edit.commit())Files.delete(file.toPath());
        }catch(Exception failure){Log.w("NECMobile","Could not restore player preferences",failure);}
        return prefs;
    }

    @SuppressWarnings("deprecation")
    private JSONObject input(GameLibrary.Game game) throws Exception {
        File file=new File(library.directory(game),INPUT);
        if(file.isFile())return new JSONObject(readText(file,65536));
        Map<String,?> prefs=context.getSharedPreferences("player",Context.MODE_PRIVATE|Context.MODE_MULTI_PROCESS).getAll();
        JSONObject selected=new JSONObject();
        String prefix=prefix(game.id,platform);
        for(Map.Entry<String,?> item:prefs.entrySet()){
            if(item.getKey().equals(prefix) || item.getKey().startsWith(prefix+"."))
                selected.put(item.getKey().substring(prefix.length()),item.getValue());
        }
        Object legacy=prefs.get("mouse."+game.id+"."+platform);
        if(!selected.has("") && legacy instanceof Boolean)selected.put("",(Boolean)legacy ? 1 : 2);
        return selected;
    }

    private static String readText(File file,long limit) throws IOException {
        check(file.isFile() && file.length()<=limit,"备份记录过大或不存在");
        return new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);
    }

    private static String digest(MessageDigest hash){
        StringBuilder result=new StringBuilder(64);
        for(byte b:hash.digest())result.append(Integer.toHexString(0x100+(b&255)).substring(1));
        return result.toString();
    }

    private static long limit(String name) throws IOException {
        check(name.length()<=320 && !name.startsWith("/") && !name.matches("(?s).*[\\p{Cntrl}:\\\\].*"),"备份路径无效");
        String[] parts=name.split("/",-1);
        check(parts.length<=6,"备份路径层级太深");
        for(String part:parts)
            check(!part.isEmpty() && !part.equals(".") && !part.equals("..") && part.getBytes(StandardCharsets.UTF_8).length<=255,"备份包含无效路径");
        if(name.matches("media/[a-zA-Z0-9_.-]+"))return 4L<<30;
        if(name.matches("cd/cd[0-9a-f]{12}\\.cue"))return 65536;
        if(name.matches("cd/cd[0-9a-f]{12}-[1-9][0-9]?\\.bin"))return 1L<<30;
        if(name.matches("states/[0-9a-f-]{36}/machine\\.bin(\\.gz)?"))return 512*MIB;
        if(name.matches("states/[0-9a-f-]{36}/(host\\.bin|midi\\.bin|note\\.txt|preview\\.jpg)"))return MIB;
        if(name.matches("states/(auto|quick|slot-[1-9]\\d?)\\.txt")){
            if(name.startsWith("states/slot-")){
                int slot=Integer.parseInt(name.substring(12,name.length()-4));
                check(slot<=StateSlots.LAST_SLOT && slot!=StateSlots.QUICK,"存档槽无效");
            }
            return 128;
        }
        if(name.startsWith("states/"))throw new IOException("无法识别的即时档文件");
        if(name.equals(FONT))return 64*MIB;
        if(name.equals(INPUT))return 65536;
        if(name.matches("(?i)screenshots/[^/]+\\.(png|jpe?g|webp)"))return 32*MIB;
        if(name.matches("(?i)(firmware-sources/(game|manual|legacy)/|np2kai/)?[^/]+\\.(rom|fnt|bmp|wav|bin|label|png|jpe?g|webp)"))return 16*MIB;
        if(name.matches("[A-Za-z0-9_-]+\\.(json|txt)"))return MAX_META;
        throw new IOException("未知备份文件 · "+name);
    }

    private static void removeTree(File path) throws IOException {
        if(path.isDirectory() && !Files.isSymbolicLink(path.toPath())){
            File[] children=path.listFiles();
            check(children!=null,"清理暂存目录失败");
            for(File file:children)removeTree(file);
        }
        Files.deleteIfExists(path.toPath());
    }
    private static void add(Map<String,File> files,String name,File file) throws IOException {
        check(file.isFile() && !Files.isSymbolicLink(file.toPath()) &&
                (name.startsWith("media/")?MediaInput.size(file):file.length())<=limit(name),"无法备份文件 · "+name);
        check(files.size()<MAX_FILES && files.put(name,file)==null,"文件过多或重名 · "+name);
    }
    private void collect(Map<String,File> files,File dir,String path) throws IOException {
        check(!Files.isSymbolicLink(dir.toPath()),"备份目录不能是链接");
        File[] children=dir.listFiles();
        check(children!=null,"无法读取游戏目录");
        for(File child:children){
            String name=child.getName(), relative=path+name;
            check(!Files.isSymbolicLink(child.toPath()),"游戏目录包含链接");
            if(child.isDirectory()){
                if(relative.matches("np2kai|firmware-sources|firmware-sources/(manual|game|legacy)|screenshots"))
                    collect(files,child,relative+"/");
                continue;
            }
            // Configuration files generated with absolute device paths are recreated by prepare().
            if(relative.equals(INPUT) || name.endsWith(".pending") || name.endsWith(".bak") ||
                name.endsWith(".new") || name.endsWith(".cfg") || name.endsWith(".ini") ||
                name.endsWith(".cmd") || name.equals("import.zip") || name.equals("font.tmp"))continue;
            if(new File(dir,".bundled-firmware/"+name).isFile())continue;
            if(path.equals("np2kai/") && new File(dir,".prepared-fonts/"+name).isFile())continue;
            add(files,relative,child);
        }
    }

    private void states(Map<String,File> files,File dir) throws IOException {
        StateSlots slots=new StateSlots(dir);
        Set<File> copied=new HashSet<>();
        for(int i=0;i<=StateSlots.LAST_SLOT;i++){
            File folder=slots.folder(i);
            if(folder==null)continue;
            String pointer=i==StateSlots.AUTO?"auto.txt":i==StateSlots.QUICK?"quick.txt":"slot-"+i+".txt";
            add(files,"states/"+pointer,new File(dir,"states/"+pointer));
            if(!copied.add(folder))continue;
            check(!Files.isSymbolicLink(folder.toPath()),"存档目录不能是链接");
            for(String name:new String[]{"host.bin","midi.bin","machine.bin","machine.bin.gz","note.txt","preview.jpg"}){
                File child=new File(folder,name);
                if(child.isFile())add(files,"states/"+folder.getName()+"/"+name,child);
            }
            check(new File(folder,"host.bin").isFile() && new File(folder,"midi.bin").isFile() &&
                (new File(folder,"machine.bin").isFile()!=new File(folder,"machine.bin.gz").isFile()),"存档不完整 · "+StateSlots.title(i));
        }
    }

    private JSONObject manifest(GameLibrary.Game game,Map<String,File> files) throws Exception {
        File dir=library.directory(game);
        JSONObject row=library.gameRow(game);
        row.remove("source");
        row.remove("playSession");
        row.remove("sessionPlayMillis");
        if(platform==98 && dir.isDirectory())new FontResources(context,dir).retainLegacy();
        if(dir.isDirectory()){
            collect(files,dir,"");
            states(files,dir);
        }
        for(Library.Disk disk:game.media) add(files,"media/"+disk.file.getName(),disk.file);
        for(CdRom disc:game.cds){
            disc.validate(dir);
            for(String member:disc.members())add(files,"cd/"+member,new File(dir,"cd/"+member));
        }
        if(platform==98){
            String selected=game.fontSelection;
            FontResources fonts=new FontResources(context,dir);
            if(selected.isEmpty()){
                for(FontResources.Candidate item:fonts.list()){
                    if(item.error==null && !item.id.startsWith("manual/")){selected=item.id;break;}
                }
            }
            if(selected.startsWith("global/")){
                String name=selected.substring(7);
                check(!name.contains("/") && !name.contains("\\"),"字库名无效");
                String local="manual/"+UUID.randomUUID()+(name.endsWith(".rom")?".rom":".bmp");
                add(files,"firmware-sources/"+local,new File(library.legacy.roms,name));
                row.put("fontSelection",local);
            }
        }
        if(!files.containsKey(FONT) && "ON".equals(game.machineOptions.get("midi_enabled"))){
            SoundFonts soundFonts=new SoundFonts(context);
            File sf=soundFonts.selected();
            if(!soundFonts.bundled(sf))add(files,FONT,sf);
        }
        return new JSONObject().put("format",FORMAT).put("platform",platform)
                .put("owner",dir.getAbsolutePath()).put("game",row).put("input",input(game));
    }

    private void write(File archive,String id) throws Exception {
        GameLibrary.Game game=library.find(id);
        check(game!=null,"游戏已移除");
        Map<String,File> files=new TreeMap<>();
        JSONObject metadata=manifest(game,files);
        JSONArray entries=new JSONArray();
        long total=0;
        try(FileOutputStream output=new FileOutputStream(archive);
            ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(output))){
            zip.setLevel(Deflater.BEST_SPEED);
            for(Map.Entry<String,File> item:files.entrySet()){
                String name=item.getKey();
                File source=item.getValue();
                boolean disk=name.startsWith("media/");
                long size=disk?MediaInput.size(source):source.length(), time=source.lastModified();
                check(size<=MAX_TOTAL-total,"单款游戏备份超过 16 GiB");
                total+=size;
                MessageDigest hash=MessageDigest.getInstance("SHA-256");
                zip.putNextEntry(new ZipEntry(name));
                try(InputStream input=new java.security.DigestInputStream(disk?new MediaInput(source):new FileInputStream(source),hash)){
                    check(Library.copy(input,zip,size)==size && time==source.lastModified(),"备份时文件已改变，请重试");
                }
                zip.closeEntry();
                entries.put(new JSONObject().put("name",name).put("bytes",size).put("sha256",digest(hash)));
            }
            byte[] bytes=metadata.put("files",entries).toString().getBytes(StandardCharsets.UTF_8);
            check(bytes.length<=MAX_META,"备份清单过大");
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(bytes);
            zip.closeEntry();
            zip.finish();
            zip.flush();
            output.getFD().sync();
        }
        AppStorage.requireStopped(context);
    }

    static void export(Context context,int platform,String gameId,Uri target) throws Exception {
        GameBackup backup=new GameBackup(context,platform);
        File archive=File.createTempFile("backup-",".pending",context.getCacheDir());
        try{
            backup.write(archive,gameId);
            if("file".equals(target.getScheme())){
                File output=new File(target.getPath());
                check(output.createNewFile(),"备份目标已存在");
                try(FileInputStream input=new FileInputStream(archive);FileOutputStream out=new FileOutputStream(output)){
                    check(Library.copy(input,out,archive.length())==archive.length(),"备份写入不完整");
                    out.getFD().sync();
                }catch(Exception failure){Files.deleteIfExists(output.toPath());throw failure;}
                return;
            }
            // "w" may truncate before the size check. The picker supplies a new document.
            try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(target,"rw")){
                check(fd!=null && fd.getStatSize()==0,"请选择可读写的新备份文件");
                try(FileOutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(fd)){
                    try(InputStream in=new FileInputStream(archive)){
                        check(Library.copy(in,out,archive.length())==archive.length(),"备份写入不完整");
                        out.getFD().sync();
                        check(fd.getStatSize()==archive.length(),"备份长度不符");
                    } catch(Exception error){
                        // Invalidate a partial write through the same, initially empty handle.
                        try{out.getChannel().truncate(0);}catch(Exception cleanup){error.addSuppressed(cleanup);}
                        throw error;
                    }
                }
            }
        }finally{Files.deleteIfExists(archive.toPath());}
    }

    private JSONObject extract(File archive,File stage) throws Exception {
        try(ZipFile zip=new ZipFile(archive)){
            check(zip.size()>1 && zip.size()<=MAX_FILES+1,"备份文件数量不正确");
            ZipEntry entry=zip.getEntry("manifest.json");
            check(entry!=null && entry.getSize()>0 && entry.getSize()<=MAX_META,"缺少有效备份清单");
            byte[] bytes;
            try(InputStream input=zip.getInputStream(entry);ByteArrayOutputStream data=new ByteArrayOutputStream()){
                check(Library.copy(input,data,MAX_META)==entry.getSize(),"备份清单不完整");
                bytes=data.toByteArray();
            }
            CRC32 crc=new CRC32();crc.update(bytes);
            check(crc.getValue()==entry.getCrc(),"备份清单校验失败");
            JSONObject metadata=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            check(FORMAT.equals(metadata.getString("format")),"备份版本不受支持");
            check(metadata.getInt("platform")==platform,"请切换到对应的 PC-88 / PC-98 平台再恢复");
            JSONArray list=metadata.getJSONArray("files");
            check(zip.size()==list.length()+1,"备份文件数量不符");
            long total=0;
            for(int i=0;i<list.length();i++){
                JSONObject row=list.getJSONObject(i);
                String name=row.getString("name");
                long size=row.getLong("bytes");
                check(size>=0 && size<=limit(name) && size<=MAX_TOTAL-total,"备份文件大小无效");
                total+=size;
                ZipEntry item=zip.getEntry(name);
                check(!name.equals(INPUT) && !name.equals("manifest.json") && item!=null &&
                    !item.isDirectory() && item.getName().equals(name) && item.getSize()==size,"备份项目无效 · "+name);
                File file=new File(stage,name);
                check(file.getCanonicalPath().startsWith(stage.getCanonicalPath()+File.separator),"备份路径超出目录");
                File parent=file.getParentFile();
                check((parent.isDirectory() || parent.mkdirs()) && file.createNewFile(),"备份文件重复或冲突 · "+name);
                MessageDigest hash=MessageDigest.getInstance("SHA-256");
                try(InputStream input=new java.security.DigestInputStream(zip.getInputStream(item),hash);
                    FileOutputStream out=new FileOutputStream(file)){
                    check(Library.copy(input,out,size)==size && digest(hash).equals(row.getString("sha256")),"文件校验失败 · "+name);
                    out.getFD().sync();
                }
            }
            return metadata;
        }
    }

    private void restoreInput(File stage,JSONObject prefs) throws Exception {
        if(prefs.length()==0)return;
        for(Iterator<String> it=prefs.keys();it.hasNext();){
            String suffix=it.next();
            Object value=prefs.get(suffix);
            check(suffix.matches("(\\.[a-zA-Z0-9_.-]{1,64})?"),"操作偏好键名无效");
            boolean valid;
            switch(suffix){
                case ".preset": valid=value instanceof String && ((String)value).length()<64;break;
                case ".keypad":case ".fullKeyboard":case ".rewind":case ".mouseOffer":valid=value instanceof Boolean;break;
                case "":case ".tap":case ".last":case ".crt":valid=value instanceof Integer;break;
                default: valid=value instanceof Boolean || value instanceof Integer;
            }
            check(valid,"操作偏好格式不受支持 · "+suffix);
        }
        byte[] bytes=prefs.toString().getBytes(StandardCharsets.UTF_8);
        check(bytes.length<=65536,"操作偏好过大");
        try(FileOutputStream out=new FileOutputStream(new File(stage,INPUT))){
            out.write(bytes);out.getFD().sync();
        }
    }

    private GameLibrary.Game publish(File stage,JSONObject metadata) throws Exception {
        JSONObject row=metadata.getJSONObject("game");
        String id=UUID.randomUUID().toString(), oldId=row.getString("id"), owner=metadata.getString("owner");
        String oldRoot="/pc"+platform+"/games/"+oldId;
        check(oldId.matches("[a-f0-9-]{36}") && owner.endsWith(oldRoot),"备份来源不正确");
        String base=owner.substring(0,owner.length()-("/games/"+oldId).length());
        String font=row.optString("fontSelection","");
        check(font.isEmpty() || font.equals("bundled/font.rom") ||
                (font.matches("(?:manual|game|legacy)/[^/\\\\\\p{Cntrl}]+") &&
                 new File(stage,"firmware-sources/"+font).isFile()),"备份缺少选定字库");
        check(!row.optString("firmwareRevision").matches("(?s).*\\p{Cntrl}.*"),"固件版本无效");
        File sf=new File(stage,FONT);
        if(sf.exists())check(sf.isFile() && Native.checkSoundFont(sf.getAbsolutePath()),"备份中的音色库不可用");
        String name=row.getString("name");
        check(!name.trim().isEmpty() && name.length()<=128,"备份游戏名称无效");
        if(library.list().stream().anyMatch(g->g.name.equals(name)))
            row.put("name",name.substring(0,Math.min(name.length(),74))+" · 恢复");
        row.put("id",id).put("source","backup/"+id).put("playSession","").put("sessionPlayMillis",0);

        Map<String,String> media=new HashMap<>();
        Set<String> names=new HashSet<>();
        JSONArray disks=row.getJSONArray("media");
        check(disks.length()>0 && disks.length()<=2048,"磁盘数量无效");
        for(int i=0;i<disks.length();i++){
            JSONObject item=disks.getJSONObject(i);
            String path=item.getString("path"), leaf=new File(path).getName();
            check(path.equals("games/"+oldId+"/media/"+leaf) || path.equals("disks/"+leaf),"磁盘路径不属于此游戏");
            File image=new File(stage,"media/"+leaf);
            check(leaf.matches("[a-zA-Z0-9_.-]+") && DiskFormats.accepts(platform,leaf) && names.add(leaf) &&
                    image.isFile() && image.length()>0,"备份磁盘丢失或冲突 · "+leaf);
            if(platform==88)item.put("titles",new JSONArray(D88.titles(image)));
            else item.remove("titles");
            MediaInput.convert(image,MediaInput.level(context));
            media.put(SnapshotRelocator.canonical(base+"/"+path),leaf);
            item.put("path","games/"+id+"/media/"+leaf);
        }
        File[] actual=new File(stage,"media").listFiles();
        check(actual!=null && actual.length==names.size(),"备份中存在未登记磁盘");
        GameLibrary.Game game=library.readGame(row);
        int cdFiles=0;
        for(CdRom disc:game.cds){
            disc.validate(stage);
            cdFiles+=disc.parts+1;
            media.put("cd/"+disc.cue,"cd/"+disc.cue);
        }
        File[] optical=new File(stage,"cd").listFiles();
        check((optical==null?0:optical.length)==cdFiles,"备份中存在未登记光盘");
        File target=library.directory(game);
        check(!target.exists() && library.find(id)==null,"恢复目标已存在");
        restoreInput(stage,metadata.getJSONObject("input"));

        SnapshotRelocator relocator=new SnapshotRelocator(platform,owner,target,media);
        StateSlots staged=new StateSlots(stage);
        Set<File> seen=new HashSet<>();
        for(int i=0;i<=StateSlots.LAST_SLOT;i++){
            File folder=staged.folder(i);
            if(folder!=null && seen.add(folder))relocator.relocate(folder);
        }
        check(staged.unused().isEmpty(),"备份含有未登记的即时档");
        AppStorage.requireStopped(context);
        Files.move(stage.toPath(),target.toPath());
        boolean committed=false;
        try{
            LaunchMedia.defaults(game).validate(game,platform,!game.startupReady);
            StateSlots slots=new StateSlots(target);
            for(int i=0;i<=StateSlots.LAST_SLOT;i++){
                File folder=slots.folder(i);
                if(folder!=null)slots.describeMedia(game,platform,i,folder,new HashMap<>());
            }
            library.save(game);
            committed=true;
            return game;
        }finally{if(!committed)removeTree(target);}
    }

    static GameLibrary.Game restore(Context context,int platform,Uri source) throws Exception {
        GameBackup backup=new GameBackup(context,platform);
        File games=new File(backup.library.legacy.root,"games");
        check(games.isDirectory() || games.mkdirs(),"无法准备游戏目录");
        File stage=Files.createTempDirectory(games.toPath(),".restore-").toFile();
        try{
            File archive=File.createTempFile("restore-",".pending",context.getCacheDir());
            JSONObject metadata;
            try{
                try(InputStream input=context.getContentResolver().openInputStream(source); FileOutputStream out=new FileOutputStream(archive)){
                    check(input!=null && Library.copy(input,out,MAX_TOTAL+(64*MIB))>0,"无法打开备份");
                }
                metadata=backup.extract(archive,stage);
            }finally{Files.deleteIfExists(archive.toPath());}
            return backup.publish(stage,metadata);
        }finally{if(stage.exists())removeTree(stage);}
    }
}
