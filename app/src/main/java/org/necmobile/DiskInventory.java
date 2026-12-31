package org.necmobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;
import java.util.regex.*;

/** A single read-only pass over the source media. Generated images cannot vote as original disks. */
final class DiskInventory {
    private static final Pattern ID=Pattern.compile("(?:.*/)?DISKID([0-9]{1,2})\\.DAT");
    private static final Pattern NUMBER=Pattern.compile("DISK\\.([0-9]{1,3})");
    private static final Pattern TBS=Pattern.compile("TBS([0-9]{2})\\.INS");
    private static final Pattern USER_NAME=Pattern.compile("(?i).*(?:^|[ _.-])(?:USER|SAVE)(?:[ _.-]?DIS[CK])?[ _.-]*[0-9]*\\.[^.]+$");
    private static final Pattern EMS=Pattern.compile("(?i)(?:^|\\s)/EM[:=]([0-9]{1,6})(?:\\s|$)");
    final Map<Library.Disk,JSONObject> facts=new LinkedHashMap<>();
    final Map<String,String> roles=new LinkedHashMap<>();
    final Map<Integer,Library.Disk> archives=new TreeMap<>();
    final Map<Library.Disk,List<String>> installers=new LinkedHashMap<>();
    private final Map<Library.Disk,Integer> data=new LinkedHashMap<>();
    private final Set<String> users=new LinkedHashSet<>();
    private final Set<Library.Disk> userMarkers=new LinkedHashSet<>();
    private final Set<Integer> systemMarkers=new HashSet<>();
    private final List<String> notes=new ArrayList<>();
    private boolean himem,ems,windows;
    private int emsKb;
    String userDisk="", diagnostic="", memoryReason="";
    boolean suggestMouse;
    int memoryMb;

    static DiskInventory analyze(GameLibrary.Game game) throws Exception {
        DiskInventory result=new DiskInventory();
        for(Library.Disk disk:game.media){
            String file=disk.file.getName();
            GameLibrary.GeneratedMedia generated=game.generatedMedia.get(file);
            if(generated!=null){
                String role;
                switch(generated.role){
                    case "save": role="空白存档盘";break;
                    case "installer": role="安装目标硬盘";break;
                    case "installed": role="游戏硬盘";break;
                    case "tools": role="维护工具盘";break;
                    default: role="启动盘";
                }
                result.roles.put(file,role);
                continue;
            }
            JSONObject info=new JSONObject(Native.inspectDisk(disk.file.getAbsolutePath()));
            result.facts.put(disk,info);
            result.inspect(disk,info);
        }
        for(CdRom disc:game.cds)result.notes.add(disc.label()+" · IDE CD-ROM · "+disc.parts+" 个 BIN · 只读");
        result.finish(!game.cds.isEmpty());
        return result;
    }
    private void inspect(Library.Disk disk,JSONObject info)throws Exception{
        String file=disk.file.getName();
        if(!info.optBoolean("supported")){
            roles.put(file,"原盘候选");
            String reason=info.optString("reason","");
            switch(reason){
                case "N88 FAT8 directory and three matching tables":
                    roles.put(file,"N88 FAT8 原盘");reason="N88 目录、三份 FAT8 和有效簇链，按原盘启动";break;
                case "Matching FAT copies but no nonempty files in inferred directory":
                    reason="双 FAT 匹配，但没有有效数据文件，可能按扇区直读";break;
                case "Duplicate DOS directory entry":reason="DOS 目录含重复文件名，停止自动提取";break;
                case "D88 has irregular tracks":reason="D88 磁道扇区数量不一致";break;
                case "D88 has duplicate sector IDs":reason="D88 扇区号重复";break;
                case "ELF-DOS IPL and resource directory at 0xA0000":
                    roles.put(file,"ELF-DOS 引导候选");reason="ELF-DOS 引导及专用目录 0xA0000";break;
                case "D88 small or mixed physical sectors":reason="D88 小扇区或混合扇区";break;
                case "FDI uses 256-byte physical sectors":reason="FDI 256 字节扇区";break;
                case "Raw 2HD without a recognized DOS BPB":reason="无标准 FDI 头，疑似裸 2HD 盘";break;
                case "D88 contains multiple legacy disks":reason="旧版 D88 串联子盘，需核对拆盘";break;
                case "D88 uses 160 track slots":reason="旧版 160 轨表 D88";break;
                case "Template must contain a readable FAT12 or FAT16 DOS volume":reason="未识别标准 FAT，可能为专用引导或数据盘";break;
            }
            notes.add(disk.name+" · "+reason+"，保留原盘，可手选盘位尝试");
            return;
        }
        boolean boot=bootable(info);
        boolean floppy=info.optBoolean("floppy");
        String role=boot?"系统盘":floppy?"数据盘":"硬盘";
        List<String> candidates=new ArrayList<>();
        JSONArray programs=info.getJSONArray("programs");
        for(int i=0;i<programs.length();i++){
            String program=decode(programs.getString(i));
            if(installer(program) && !boot)candidates.add(program);
            if(program.endsWith("MOUSE.EXE") || program.endsWith("MOUSE.COM"))suggestMouse=true;
            if(program.equals("WINDOWS/WIN.COM"))windows=true;
        }
        if(!candidates.isEmpty()){
            installers.put(disk,candidates);
            if(!boot && floppy)role="安装盘";
        }
        JSONArray paths=info.getJSONArray("paths");
        Set<Integer> ids=new LinkedHashSet<>();
        boolean onlySaves=true;
        for(int i=0;i<paths.length();i++){
            String path=decode(paths.getString(i));
            if(!path.equals("DATA") && !path.equals("DATA/DISKID1.DAT") && !path.matches("DATA/SAVEDAT[1-6]\\.(DAT|GRP)"))onlySaves=false;
            if(path.endsWith("MOUSE.SYS"))suggestMouse=true;
            Matcher id=ID.matcher(path), number=NUMBER.matcher(path), packageId=TBS.matcher(path);
            if(id.matches())ids.add(Integer.parseInt(id.group(1)));
            if(number.matches() && floppy && !boot){
                int n=Integer.parseInt(number.group(1));
                role="数据盘 "+n;
                data.put(disk,n);
            }
            if(packageId.matches() && floppy){
                int n=Integer.parseInt(packageId.group(1));
                role="安装盘 "+n;
                if(archives.put(n,disk)!=null)archives.put(-1,disk);
            }
        }
        if(boot)systemMarkers.addAll(ids);
        if(!boot && floppy && !role.startsWith("安装")){
            // A DISKID number is not a role. In the verified layout it is a zero-byte
            // marker and optional save files, alongside a boot volume 0 and data volume 2.
            if(ids.size()==1 && ids.contains(1) && onlySaves){
                JSONArray files=info.getJSONArray("files");
                boolean empty=true;
                for(int i=0;i<files.length();i++)if(decode(files.getString(i)).equals("DATA/DISKID1.DAT"))empty=false;
                if(empty)userMarkers.add(disk);
            }
            if(USER_NAME.matcher(disk.name).matches() && programs.length()==0){
                users.add(file);role="用户盘候选";
            }else if(ids.size()==1){
                int n=ids.iterator().next();
                data.put(disk,n);role="数据盘 · ID "+n;
            }
        }
        StringBuilder description=new StringBuilder();
        JSONArray configs=info.getJSONArray("configs");
        for(int i=0;i<configs.length();i++){
            String cfg=decode(configs.getJSONObject(i).getString("text"));
            for(String raw:cfg.split("[\\r\\n]+")){
                String line=raw.trim();
                if(!line.matches("(?:DEVICE(?:HIGH)?|SHELL)\\s*=.*"))continue;
                if(description.length()<200)description.append("\n  ").append(line,0,Math.min(96,line.length()));
                himem|=line.contains("HIMEM.SYS");
                ems|=line.contains("EMM386");
                Matcher requested=EMS.matcher(line);
                if(requested.find())emsKb=Math.max(emsKb,Integer.parseInt(requested.group(1)));
                suggestMouse|=line.contains("MOUSE.");
            }
        }
        roles.put(file,role);
        notes.add(disk.name+" · "+role+" · "+info.optString("fat")+" · "+info.optString("boot")+
                (info.optBoolean("inferred")?" · 双 FAT 匹配，缺少 BPB，仅供只读诊断":"")+
                (ids.isEmpty()?"":" · DISKID "+ids)+(candidates.isEmpty()?"":" · "+String.join("、",candidates))+description);
    }
    private static String decode(String name){
        return new String(name.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1),DosLibrary.OEM).toUpperCase(Locale.ROOT);
    }
    static boolean installer(String path){
        return path.matches("(?i)(?:.*/)?(?:INSTALL[0-9]*|INST|SETUP|INS|HDINST|HDINSTAL|HDSETUP|HDCOPY)\\.(EXE|COM|BAT)");
    }
    static boolean bootable(JSONObject info){
        String kind=info.optString("boot");
        return kind.equals("ready") || kind.equals("custom");
    }
    private void finish(boolean optical){
        if(systemMarkers.contains(0) && data.containsValue(2))for(Library.Disk disk:userMarkers){
            data.remove(disk);
            String file=disk.file.getName();
            users.add(file);roles.put(file,"用户盘");
            notes.add(disk.name+" · 用户盘标记 DISKID1，保留原盘");
        }
        if(users.size()==1)userDisk=users.iterator().next();
        if(users.size()>1)notes.add("多张用户盘候选，请手动选择");
        if(!archives.isEmpty()){
            List<String> missing=new ArrayList<>();
            for(int i=1;i<=10;i++)if(!archives.containsKey(i))missing.add(TbsInstaller.name(i));
            if(!missing.isEmpty())notes.add("安装包缺失 · "+String.join("、",missing));
        }
        if(windows || emsKb>6144){
            memoryMb=13;memoryReason=windows?"发现 WINDOWS/WIN.COM":"EMM386 请求 "+emsKb+" KB";
        }else if(optical || himem || ems || !installers.isEmpty() || facts.keySet().stream().anyMatch(GameLibrary::hardDisk)){
            memoryMb=7;memoryReason=ems?"发现 EMM386 内存管理器":himem?"发现 HIMEM.SYS":optical?"CD-ROM":!installers.isEmpty()?"包含安装程序":"硬盘游戏";
        }else{
            memoryMb=3;memoryReason="未发现额外内存需求，沿用软盘兼容配置";
        }
        if(emsKb>12288)notes.add("EMS 请求超过建议容量，请手动核对扩展内存设置");
        notes.add("建议扩展内存 "+memoryMb+" MB · "+memoryReason+"。扩展内存不能替代常规内存或缺失的 DOS 驱动。");
        if(suggestMouse)notes.add("发现鼠标驱动，可试用触控板");
        diagnostic=String.join("\n",notes);
    }
    String describe(){return diagnostic;}
    String role(String fileName){return roles.getOrDefault(fileName,"");}
    boolean isUser(Library.Disk disk){return users.contains(disk.file.getName());}
    private static boolean cdDriver(JSONObject info) throws Exception {
        JSONArray files=info.optJSONArray("files");
        if(files!=null)for(int i=0;i<files.length();i++)
            if(decode(files.getString(i)).matches("(?:.*/)?(?:MSCDEX\\.EXE|SHSUCDX\\.COM|NECCD\\.SYS)"))return true;
        JSONArray scripts=info.optJSONArray("batches");
        if(scripts!=null)for(int i=0;i<scripts.length();i++)
            if(decode(scripts.getJSONObject(i).getString("text")).matches("(?s).*\\b(?:MSCDEX|SHSUCDX)\\b.*"))return true;
        return false;
    }
    private static String stem(Library.Disk disk){return disk.name.replaceFirst("\\.[^.]+$","");}
    private boolean cdUser(Library.Disk disk){
        return !GameLibrary.hardDisk(disk) && !bootable(facts.get(disk)) && (isUser(disk) ||
            USER_NAME.matcher(disk.name).matches() || disk.name.matches(".*(?:用户盘|存档盘|ユーザー).*"));
    }
    // The disk named SYSTEM may only be an installer. A complete USER
    // volume with CD drivers wins over any filename hint. Keep alternatives.
    void arrangeCd(GameLibrary.Game game) throws Exception {
        Library.Disk system=null,backup=null,unknown=null;
        int best=0,unrecognized=0;
        for(Map.Entry<Library.Disk,JSONObject> entry:facts.entrySet()){
            Library.Disk disk=entry.getKey();
            JSONObject info=entry.getValue();
            if(cdUser(disk))continue;
            if(bootable(info)){
                int rank=10+(cdDriver(info)?4:0)+("ready".equals(info.optString("boot"))?2:0)+
                    (disk.file.getName().endsWith(".fdi")?1:0);
                if(rank>best){system=disk;best=rank;}
            }else if(!info.optBoolean("supported")){
                unrecognized++;unknown=disk;
                if(!GameLibrary.hardDisk(disk) && stem(disk).matches("(?i).*(?:^|[ ._\\-])(s|system|boot)(?:$|[ ._\\-].*)|.*(?:系统|系統|启动|起動|システム).*"))
                    backup=disk;
            }
        }
        if(system==null)system=backup!=null?backup:unrecognized==1?unknown:null;
        if(game.disc(game.cd)==null)game.cd=game.cds.get(0).cue;
        if(system==null)throw new java.io.IOException("已识别光盘，请手动选择带 CD-ROM 驱动的引导盘");
        Library.Disk user=null;
        int score=0;
        for(Library.Disk disk:facts.keySet()){
            if(!cdUser(disk) || stem(disk).equalsIgnoreCase(stem(system)))continue;
            String name=disk.file.getName();
            int rank=system.file.getName().endsWith(name.substring(name.lastIndexOf('.')))?3:name.endsWith(".fdi")?2:1;
            if(rank>score){user=disk;score=rank;}
        }
        LaunchMedia.Ref boot=new LaunchMedia.Ref(system.file.getName(),0);
        LaunchMedia.Ref save=user==null?null:new LaunchMedia.Ref(user.file.getName(),0);
        boolean hard=GameLibrary.hardDisk(system);
        new LaunchMedia(hard?save:boot,hard?null:save,hard?boot:null,hard?"hdd":"floppy",game.cd).applyDefaults(game);
        game.userDisk=save==null?"":save.file;
        game.startupInstance=game.startupEntry="";
        game.startupHint="引导盘 "+system.name+" + CD-ROM "+game.disc(game.cd).label()+(user==null?"":" + "+user.name);
        game.startupReady=true;
    }
    void apply(GameLibrary.Game game){
        game.roles.clear();game.roles.putAll(roles);
        game.userDisk=userDisk;game.suggestMouse=suggestMouse;
        game.memoryMb=memoryMb;game.memoryReason=memoryReason;game.diagnostic=diagnostic;
    }
    Library.Disk secondFor(Library.Disk boot,List<Library.Disk> order){
        Library.Disk first=null;int best=Integer.MAX_VALUE;
        for(Library.Disk disk:order){
            if(disk==boot || GameLibrary.hardDisk(disk) || isUser(disk))continue;
            int n=data.getOrDefault(disk,Integer.MAX_VALUE);
            if(first==null || n<best){first=disk;best=n;}
        }
        return first;
    }
}
