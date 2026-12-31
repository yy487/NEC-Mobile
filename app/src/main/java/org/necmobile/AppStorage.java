package org.necmobile;

import android.content.Context;
import android.os.StatFs;
import android.text.format.Formatter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class AppStorage {
    static final String DISKS="游戏磁盘", STATES="即时存档", RESOURCES="字库、音源与系统模板",
            REMAINS="可清理残留", CACHE="缓存", OTHER="其他数据";
    enum Action { VIEW, RESIDUE, CACHE_FILE, DISK, SLOT, FONT, SOUNDFONT, TEMPLATE }
    enum Mode { PACK, RESTORE, DELETE }

    static final class Entry {
        final File file;
        final String category, owner, ownerId, name, reason;
        final long bytes, modified;
        final long logical;
        final boolean packed;
        final Action action;
        final int platform, slot;
        final String gameId;
        Entry(File file, String category, Owner owner, String name, long bytes, Action action, String reason, int slot) {
            this.file=file; this.category=category; this.owner=owner.name; this.ownerId=owner.key;
            this.platform=owner.platform; this.gameId=owner.gameId; this.name=name; this.bytes=bytes;
            this.modified=file.lastModified(); this.action=action; this.reason=reason; this.slot=slot;
            boolean compressed=false;
            long length=bytes;
            if(action==Action.DISK && bytes>0) try {
                compressed=MediaInput.packed(file);
                length=compressed?Native.mediaSize(file.getAbsolutePath()):file.length();
            } catch(IOException unavailable){length=-1;}
            packed=compressed;
            logical=length;
        }
        String key() { return ownerId+"|"+action+"|"+slot+"|"+file.getPath(); }
        boolean selectable() { return action!=Action.VIEW && reason.isEmpty(); }
        boolean supports(Mode mode) {
            if(mode==Mode.DELETE) return selectable();
            if(action==Action.SLOT) return mode==Mode.PACK && selectable();
            return action==Action.DISK && logical>0 && (mode==Mode.PACK || packed);
        }
    }
    private static final class Owner {
        final int platform;
        final String gameId, key, name;
        Owner(int platform, String gameId, String name) {
            this.platform=platform; this.gameId=gameId; this.key=platform+"/"+gameId; this.name=name;
        }
    }
    private static final Owner COMMON=new Owner(0,"","应用共用");
    static final class Usage {
        final List<Entry> rows=new ArrayList<>();
        final Set<File> directories=new HashSet<>();
        long available;
    }
    private final Context context;
    private final java.util.function.Consumer<File> onDirectory;
    private final Usage usage=new Usage();
    private final Map<File,Owner> owners=new HashMap<>();
    private final Map<File,Entry> known=new HashMap<>();
    private final Set<File> temporary=new HashSet<>();
    private final Map<String,List<String>> selectedGlobalFonts=new HashMap<>();
    private final List<String> autoFonts=new ArrayList<>();
    private final List<String> midiGames=new ArrayList<>();
    private final Map<File,List<Entry>> diskEntries=new HashMap<>();

    private AppStorage(Context context,java.util.function.Consumer<File> onDirectory) {
        this.context=context;this.onDirectory=onDirectory;
    }
    private void directory(File dir){
        if(usage.directories.add(dir) && onDirectory!=null)onDirectory.accept(dir);
    }
    static Usage inspect(Context context) throws Exception {
        return inspect(context,null);
    }
    static Usage inspect(Context context,java.util.function.Consumer<File> onDirectory) throws Exception {
        AppStorage scan=new AppStorage(context,onDirectory);
        scan.usage.available=new StatFs(context.getFilesDir().getPath()).getAvailableBytes();
        for (int platform : new int[]{88,98}) scan.index(platform);
        scan.visit(context.getFilesDir(), COMMON, false);
        scan.visit(context.getCacheDir(), COMMON, true);
        scan.readOnly(context.getCodeCacheDir(),CACHE,"系统代码缓存","由 Android 管理");
        for (String dir : new String[]{"shared_prefs","databases"})
            scan.readOnly(new File(context.getApplicationInfo().dataDir, dir),OTHER,
                    dir.equals("databases")?"应用数据库":"设置与偏好","应用管理");
        return scan.usage;
    }
    private void readOnly(File file,String category,String name,String reason) {
        long size=measured(file);
        if (size>0) usage.rows.add(new Entry(file,category,COMMON,name,size,Action.VIEW,reason,-1));
    }
    private void index(int platform) throws Exception {
        GameLibrary library=new GameLibrary(context,platform);
        Owner shared=new Owner(platform,"","PC-"+platform+" · 公共资源");
        owners.put(library.legacy.root,shared);
        if(platform==98) {
            temporary.add(new File(library.legacy.root,"dos-templates/builtin-freedos-v2.hdi"));
            temporary.add(new File(library.legacy.root,"dos-resources/v1/freedos-v2.hdi"));
        }
        if(platform==88) temporary.add(new File(context.getFilesDir(),"midi/timgm6mb-1.3.sf2"));
        Set<String> ids=new HashSet<>();
        for (GameLibrary.Game game : library.list()) {
            ids.add(game.id);
            Owner owner=new Owner(platform,game.id,"PC-"+platform+" · "+game.name);
            File dir=library.directory(game);
            owners.put(dir,owner);
            if (game.fontSelection.startsWith("global/"))
                selectedGlobalFonts.computeIfAbsent(game.fontSelection.substring(7),k->new ArrayList<>()).add(game.name);
            if(platform==98 && game.fontSelection.isEmpty()) autoFonts.add(game.name);
            if ("ON".equalsIgnoreCase(game.machineOptions.get("midi_enabled"))) midiGames.add(game.name);
            StateSlots slots=new StateSlots(dir);
            Map<File,String> references=new HashMap<>();
            for (Library.Disk disk:game.media) references.put(disk.file.getCanonicalFile(),"");
            for(CdRom disc:game.cds)for(String member:disc.members())
                references.put(new File(dir,"cd/"+member).getCanonicalFile(),"");
            Set<String> retained=new HashSet<>();
            boolean healthy=true;
            for(int slot=0;slot<=StateSlots.LAST_SLOT;slot++) {
                try {
                    File saved=slots.folder(slot);
                    if(saved!=null) {
                        retained.add(saved.getName());
                        known.put(saved,new Entry(saved,STATES,owner,slots.inventoryLabel(slot,saved),measured(saved),Action.SLOT,"",slot));
                        slots.describeMedia(game,platform,slot,saved,references);
                    }
                } catch(Exception damaged) { healthy=false; }
            }
            for (Library.Disk disk:game.media) {
                File file=disk.file.getCanonicalFile();
                String name=file.getName(), reason=references.getOrDefault(file,"");
                if(name.equals(game.first)) reason+=" · 默认 A 盘";
                if(name.equals(game.second)) reason+=" · 默认 B 盘";
                if(name.equals(game.hardDisk)) reason+=" · 默认硬盘";
                if(name.equals(game.startupSource)) reason+=" · 启动来源";
                if(!healthy) reason+=" · 存档引用无法核实";
                Entry diskRow=new Entry(file,DISKS,owner,disk.name,MediaInput.allocated(file),Action.DISK,
                        reason.startsWith(" · ")?reason.substring(3):reason,-1);
                diskEntries.computeIfAbsent(file,k->new ArrayList<>()).add(diskRow);
                known.putIfAbsent(file,diskRow);
            }
            for(CdRom disc:game.cds)for(String member:disc.members()){
                File file=new File(dir,"cd/"+member).getCanonicalFile();
                String reason=(disc.cue.equals(game.cd)?"默认 CD-ROM":"备用 CD-ROM")+" · 只读"+references.getOrDefault(file,"");
                String part=member.equals(disc.cue)?"CUE":"BIN "+member.substring(15,member.length()-4);
                known.put(file,new Entry(file,DISKS,owner,disc.name+" · "+part,MediaInput.allocated(file),Action.VIEW,reason,-1));
            }
            File stateDir=new File(dir,"states");
            for(File file:children(stateDir)) if(healthy && uuid(file.getName()) && !retained.contains(file.getName())) temporary.add(file);
            temporary.addAll(slots.temporaryFiles()); temporary.add(new File(stateDir,"recovery"));
            for(File file:children(dir)) if(file.isDirectory() && file.getName().matches("dos-install-[0-9a-f-]{36}")) temporary.add(file);
            for(File file:children(new File(dir,"media"))) if(file.getName().matches("[0-9a-f-]{36}\\.pending\\.(hdi|fdi|necz)|[0-9a-f-]{36}\\.hdi\\.startup\\.pending")) temporary.add(file);
            if(game.kind.equals("dos-directory") && game.disk("dos-game.hdi")!=null && game.disk("dos-game.hdi").file.isFile()) {
                temporary.add(new File(dir,"dos-source")); temporary.add(new File(dir,"import.zip"));
            }
            for(File file:children(new File(dir,"firmware-sources/manual"))) if(file.getName().matches("[0-9a-f-]{36}\\.(bmp|rom)"))
                known.put(file,new Entry(file,RESOURCES,owner,label(file),file.length(),Action.FONT,
                        game.fontSelection.equals("manual/"+file.getName())?"本游戏选用的字库":"",-1));
        }
        for(File dir:children(new File(library.legacy.root,"games")))
            if(dir.isDirectory() && uuid(dir.getName()) && !ids.contains(dir.getName())) temporary.add(dir);
        if(platform==98) for(File file:children(library.legacy.roms)) {
            if(!file.isFile() || !(file.getName().equalsIgnoreCase("font.rom") ||
                    file.getName().toLowerCase(Locale.ROOT).endsWith(".bmp") && FontResources.bitmap(file))) continue;
            List<String> users=selectedGlobalFonts.get(file.getName());
            String reason=users!=null?"选用："+String.join("、",users):autoFonts.isEmpty()?"":"自动字库候选 · "+String.join("、",autoFonts);
            known.put(file,new Entry(file,RESOURCES,shared,label(file),file.length(),Action.FONT,reason,-1));
        }
    }
    private static boolean uuid(String name) { return name.matches("[0-9a-f-]{36}"); }
    private static File[] children(File file) {
        File[] found=file.listFiles(); return found==null?new File[0]:found;
    }
    private static String label(File file) throws IOException {
        File sidecar=new File(file+".label");
        if(sidecar.isFile() && sidecar.length()>0 && sidecar.length()<=1024)
            return new String(java.nio.file.Files.readAllBytes(sidecar.toPath()),StandardCharsets.UTF_8);
        return file.getName();
    }
    private void visit(File file, Owner inherited, boolean cache) throws IOException {
        if(java.nio.file.Files.isSymbolicLink(file.toPath())) return;
        Owner owner=owners.getOrDefault(file,inherited);
        Entry row=known.get(file);
        if(row==null) row=known.get(file.getCanonicalFile());
        if(row!=null) {
            List<Entry> sharing=diskEntries.get(row.file);
            if(sharing!=null && sharing.size()>1) {
                for(int i=0;i<sharing.size();i++){
                    Entry ref=sharing.get(i);
                    String note=i==0?"共用磁盘":"共用引用 · 容量已计入 "+sharing.get(0).owner;
                    usage.rows.add(new Entry(ref.file,DISKS,new Owner(ref.platform,ref.gameId,ref.owner),
                            ref.name+" · "+note,i==0?ref.bytes:0,Action.DISK,ref.reason,-1));
                }
                return;
            }
            usage.rows.add(row); return;
        }
        if(temporary.contains(file)) {
            usage.rows.add(new Entry(file,REMAINS,owner,file.getName(),measured(file),Action.RESIDUE,"",-1)); return;
        }
        if(file.isDirectory()) { directory(file); for(File child:children(file)) visit(child,owner,cache); return; }
        if(!file.isFile() || file.length()==0) return;
        String path=file.getPath(), name=file.getName(), category=OTHER, reason="应用管理";
        Action action=Action.VIEW;
        if(cache) { category=CACHE; action=Action.CACHE_FILE; reason=""; }
        else if(path.contains("/media/") || path.contains("/disks/")) { category=DISKS; reason="未在游戏索引登记"; }
        else if(path.contains("/states/")) { category=STATES; reason="存档元数据"; }
        else if(path.contains("/midi/") && name.endsWith(".sf2")) {
            SoundFonts fonts=new SoundFonts(context);
            category=RESOURCES;
            if(fonts.bundled(file)){
                name=fonts.name(file);reason="内置 MIDI 音色的运行副本";
            }else if(name.matches("[0-9a-f-]{36}\\.sf2")){
                action=Action.SOUNDFONT;name=fonts.name(file);reason="";
            }
            if(file.equals(fonts.selected()))reason=(reason.isEmpty()?"":reason+" · ")+"全局选用"+(midiGames.isEmpty()?"":" · "+String.join("、",midiGames));
        } else if(path.contains("/dos-templates/") && name.matches("[0-9a-f-]{36}\\.hdi")) {
            category=RESOURCES; action=Action.TEMPLATE;
            String preferred=context.getSharedPreferences("dos",0).getString("template","");
            reason=name.equals(preferred)||file.getAbsolutePath().equals(preferred)?"当前 DOS 模板":"";
            name=label(file);
        } else if(path.contains("/dos-templates/")||path.contains("/dos-resources/")||path.contains("/firmware-sources/")||
                path.contains("/np2kai/")||path.contains("/midi/")||name.matches("(?i).*\\.(rom|fnt|bmp|wav|sf2|fdi|hdi)$")) {
            category=RESOURCES;
            if(path.contains("/dos-templates/builtin-") || path.contains("/dos-resources/"))
                reason="内置或启动所需模板";
            else if(path.contains("/firmware-sources/")) reason="游戏专用资源";
            else reason="启动资源或配套文件";
        }
        usage.rows.add(new Entry(file,category,owner,name,file.length(),action,reason,-1));
    }
    static long bytes(File file) {
        return bytes(file,null);
    }
    private long measured(File file){return bytes(file,this::directory);}
    private static long bytes(File file,java.util.function.Consumer<File> directories) {
        if(java.nio.file.Files.isSymbolicLink(file.toPath())) return 0;
        if(!file.isDirectory()) return file.length();
        if(directories!=null) directories.accept(file);
        long total=0; for(File child:children(file)) total+=bytes(child,directories); return total;
    }
    static String apply(Context context,List<Entry> selected,Mode mode) throws Exception {
        requireStopped(context);
        Map<String,Entry> eligible=new HashMap<>();
        for(Entry row:inspect(context).rows) if(row.supports(mode)) eligible.put(row.key(),row);
        long freed=0; int finished=0, unchanged=0; List<String> errors=new ArrayList<>();
        for(Entry original:selected) {
            Entry row=eligible.remove(original.key());
            try {
                if(row==null || row.modified!=original.modified || row.bytes!=original.bytes)
                    throw new IOException("状态已改变");
                long before=row.action==Action.DISK?MediaInput.allocated(row.file):bytes(row.file);
                switch(row.action) {
                    case SLOT:
                        StateSlots slots=new StateSlots(new GameLibrary(context,row.platform).directory(find(context,row)));
                        freed+=slots.cleanSelected(row.slot,row.file,mode==Mode.PACK);
                        break;
                    case DISK:
                        if(mode!=Mode.DELETE) {
                            if(!MediaInput.convert(row.file,mode==Mode.PACK?MediaInput.DEEP:MediaInput.RAW)){
                                unchanged++; continue;
                            }
                            freed+=before-MediaInput.allocated(row.file);
                            break;
                        }
                        GameLibrary library=new GameLibrary(context,row.platform);
                        GameLibrary.Game game=library.find(row.gameId);
                        Library.Disk disk=game==null?null:game.disk(row.file.getName());
                        if(disk==null||!disk.file.getCanonicalFile().equals(row.file)||!library.removeDisk(game,disk)) throw new IOException("磁盘未能移除");
                        freed+=Math.max(0,before-MediaInput.allocated(row.file)); break;
                    case SOUNDFONT:
                        File title=new File(row.file+".txt");
                        long oldTitle=bytes(title);
                        new SoundFonts(context).remove(row.file); freed+=before+oldTitle-bytes(title); break;
                    case FONT: case TEMPLATE:
                        File sidecar=new File(row.file+".label");
                        long oldLabel=bytes(sidecar);
                        remove(row.file,context.getFilesDir());
                        freed+=before;
                        remove(sidecar,context.getFilesDir());
                        freed+=oldLabel; break;
                    case RESIDUE: case CACHE_FILE:
                        remove(row.file,row.action==Action.CACHE_FILE?context.getCacheDir():context.getFilesDir());
                        freed+=Math.max(0,before-bytes(row.file)); break;
                    default: throw new IOException("此项由应用管理");
                }
                finished++;
            } catch(Exception failure) { errors.add(rowName(original)+"："+failure.getMessage()); }
        }
        return (mode==Mode.PACK?"已压缩 ":mode==Mode.RESTORE?"已还原 ":"已处理 ")+finished+" 项，"+
                (freed<0?"增加 ":"释放 ")+Formatter.formatFileSize(context,Math.abs(freed))
                +(unchanged==0?"":"。保留较小原件 "+unchanged+" 项")
                +(errors.isEmpty()?"":"。跳过 "+errors.size()+" 项 · "+String.join("；",errors));
    }
    private static String rowName(Entry row) { return row.name.split("\n",2)[0]; }
    private static GameLibrary.Game find(Context context,Entry row) throws Exception {
        GameLibrary.Game game=new GameLibrary(context,row.platform).find(row.gameId);
        if(game==null) throw new IOException("游戏已移除"); return game;
    }
    static void requireStopped(Context context) throws IOException {
        android.app.ActivityManager manager=(android.app.ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
        List<android.app.ActivityManager.RunningAppProcessInfo> processes=manager.getRunningAppProcesses();
        if(processes==null || processes.stream().anyMatch(p->p.processName.equals(context.getPackageName()+":emulation")))
            throw new IOException("请先退出正在运行的游戏，再整理存储数据");
    }
    private static void remove(File file,File allowed) throws IOException {
        if(!file.getCanonicalPath().startsWith(allowed.getCanonicalPath()+File.separator)||java.nio.file.Files.isSymbolicLink(file.toPath()))
            throw new IOException("清理目录超出范围");
        if(file.isDirectory()) for(File child:children(file)) remove(child,allowed);
        if(file.exists()&&!file.delete()) throw new IOException("无法删除 "+file.getName());
    }
}
