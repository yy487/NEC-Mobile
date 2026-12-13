package org.necmobile;

import java.io.IOException;
import java.util.*;
import java.util.regex.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Analyze DOS launch evidence without executing commands or changing the media. */
final class DosLaunchAnalyzer {
    private static final Pattern MARKER = Pattern.compile(
            "(?im)^\\s*@?IF\\s+NOT\\s+EXIST\\s+([A-Z0-9_~-]{1,8}\\.[0-9]{1,3})\\s+GOTO\\b");
    private static final Pattern CONFIG = Pattern.compile("(?i)^\\s*(SHELL|DEVICE(?:HIGH)?)\\s*=\\s*([^\\s]+).*");
    private static final Pattern LABEL = Pattern.compile("(?i)^(?:IF\\s+(?:NOT\\s+)?ERRORLEVEL\\s+\\d+\\s+)?GOTO\\s+:?([^\\s]+)$");
    private final Map<String,Set<Library.Disk>> owners = new LinkedHashMap<>();
    private final Map<String,String> scripts = new LinkedHashMap<>();
    private final Set<String> markers = new LinkedHashSet<>();
    private final List<String> unavailable = new ArrayList<>();
    private final Set<String> programs = new LinkedHashSet<>();
    private final Set<String> dirs = new HashSet<>();
    private final Set<String> files = new HashSet<>();

    static final class Plan {
        final Library.Disk disk;
        final String entry, root;
        final boolean crossDisk, driveB;
        Plan(Library.Disk disk, String entry, String root, boolean crossDisk, boolean driveB) {
            this.disk=disk; this.entry=entry; this.root=root; this.crossDisk=crossDisk; this.driveB=driveB;
        }
        boolean rootLayout() { return root!=null; }
    }
    static String oem(String text) throws IOException {
        byte[] bytes=text.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        String value=new String(bytes,DosLibrary.OEM);
        if (!Arrays.equals(bytes,value.getBytes(DosLibrary.OEM))) throw new IOException("DOS 文件名或脚本无法按 CP932 还原");
        return value;
    }
    private static String key(String path) { return path.replace('\\','/').toUpperCase(Locale.ROOT); }
    private static String parent(String path) { return path.substring(0,path.lastIndexOf('/')+1); }
    private static String[] lines(String script) {
        int end=script.indexOf(26);
        return (end<0 ? script : script.substring(0,end)).split("[\\r\\n]+");
    }
    DosLaunchAnalyzer(Map<Library.Disk,JSONObject> facts) throws Exception {
        for (Map.Entry<Library.Disk,JSONObject> item:facts.entrySet()) {
            JSONObject info=item.getValue();
            if (!info.optBoolean("supported")) {
                unavailable.add(item.getKey().name+" · "+info.optString("reason"));
                continue;
            }
            JSONArray paths=info.getJSONArray("paths");
            for(int i=0;i<paths.length();i++) {
                String path=key(oem(paths.getString(i)));
                owners.computeIfAbsent(path,k->new LinkedHashSet<>()).add(item.getKey());
                dirs.add(parent(path));
            }
            JSONArray executables=info.getJSONArray("programs");
            JSONArray nonempty=info.getJSONArray("files");
            for(int i=0;i<nonempty.length();i++) files.add(key(oem(nonempty.getString(i))));
            for(int i=0;i<executables.length();i++) programs.add(key(oem(executables.getString(i))));
            JSONArray batches=info.getJSONArray("batches");
            for(int i=0;i<batches.length();i++) {
                JSONObject bat=batches.getJSONObject(i);
                String text=oem(bat.getString("text"));
                String name=key(oem(bat.getString("path")));
                String previous=scripts.putIfAbsent(name,text);
                if (previous!=null && !previous.equals(text)) throw new IOException("同名启动脚本内容不同，未合并 · "+name);
                Matcher m=MARKER.matcher(text);
                while(m.find()) markers.add(key(m.group(1)));
            }
        }
    }
    private static String local(String directory,String token) {
        String path=key(token.replace("\"",""));
        if (path.startsWith("./")) path=path.substring(2);
        if (path.isEmpty() || path.contains(":") || path.contains("..") || path.contains("%")
                || path.startsWith("/") || path.contains("|") || path.contains("&") || path.contains(">")) return null;
        return directory+path;
    }
    private String resolve(String directory,String token) {
        String name=local(directory,token);
        if(name==null)return null;
        for(String ext: new String[]{"",".COM",".EXE",".BAT"})
            if(programs.contains(name+ext)) return name+ext;
        return null;
    }
    private static final class Trace {
        final Set<String> dependencies=new LinkedHashSet<>(), calls=new LinkedHashSet<>(), missing=new LinkedHashSet<>();
        boolean valid=true;
    }
    private Trace trace(String name) {
        Trace result=new Trace();
        String dir=parent(name);
        List<String> search=new ArrayList<>();
        Set<String> labels=new HashSet<>(), targets=new HashSet<>();
        for(String source:lines(scripts.get(name))) {
            String line=key(source.trim().replaceFirst("^@\\s*",""));
            if(line.isEmpty())continue;
            if(line.startsWith(":")){labels.add(line.substring(1).trim()); continue;}
            String[] words=line.split("\\s+",2);
            String token=words[0];
            if(token.equals("REM") || token.equals("ECHO") || token.equals("ECHO.") || token.equals("CLS") || token.equals("PAUSE"))continue;
            if(line.startsWith("SET PATH=") || line.startsWith("PATH ") || line.startsWith("PATH=")){
                String paths=line.substring(line.startsWith("SET ") ? 9 : 5);
                List<String> next=new ArrayList<>();
                for(String path:paths.split(";")){
                    if(path.equals("%PATH%")){if(!next.containsAll(search))next.addAll(search);continue;}
                    String part=path.equals(".") ? dir : local(dir,path);
                    if(part!=null && !part.isEmpty() && !part.endsWith("/"))part+="/";
                    if(part==null || !dirs.contains(part)){result.valid=false;break;}
                    if(next.size()>=32){result.valid=false;break;}
                    next.add(part);
                }
                search=next;continue;
            }
            if(token.equals("SET") && line.matches("SET [A-Z0-9_]+=[A-Z0-9_. -]*"))continue;
            Matcher jump=LABEL.matcher(line);
            if(jump.matches()){targets.add(jump.group(1));continue;}
            if(token.equals("CD") || token.equals("CHDIR")){
                if(words.length<2){result.valid=false;continue;}
                String target=local(dir,words[1]);
                if(target==null || !dirs.contains(target+"/")) {result.valid=false;continue;}
                dir=target+"/";continue;
            }
            if(token.equals("CALL") && words.length>1)token=words[1].split("\\s+",2)[0];
            if(token.matches("COPY|XCOPY|MD|MKDIR|DEL|ERASE|REN|FORMAT|SYS|INSTALL|SETUP|INS|INST|IF|FOR|SET|PATH|GOTO|EXIT")
                    || token.matches("(.*/)?(INST(ALL)?|SETUP|UNINST|FORMAT|SYS)\\.(BAT|COM|EXE)") || line.matches(".*[<>|&].*")) {
                result.valid=false;continue;
            }
            String program=resolve(dir,token);
            if(program==null && !token.contains("/"))for(String folder:search){
                program=resolve(folder,token);
                if(program!=null)break;
            }
            if(program==null){result.missing.add(token);continue;}
            if(program.endsWith(".BAT"))result.calls.add(program);
            else result.dependencies.add(program);
        }
        if(!labels.containsAll(targets))result.valid=false;
        return result;
    }
    private boolean collect(String name,Map<String,Trace> traces,Set<String> seen,Set<String> all,int depth){
        if(depth>12 || !seen.add(name))return false;
        if(all.contains(name)){seen.remove(name);return true;}
        Trace t=traces.get(name);
        if(t==null || !t.valid || !t.missing.isEmpty())return false;
        all.add(name); all.addAll(t.dependencies);
        for(String child:t.calls)if(!collect(child,traces,seen,all,depth+1))return false;
        seen.remove(name);
        return true;
    }
    private Plan shell(Library.Disk disk,JSONObject info) throws Exception {
        JSONArray configs=info.getJSONArray("configs");
        Plan selected=null;
        for(int i=0;i<configs.length();i++){
            JSONObject cfg=configs.getJSONObject(i);
            String path=key(oem(cfg.getString("path"))), dir=parent(path);
            String shell=null;
            List<String> required=new ArrayList<>();
            for(String line:lines(oem(cfg.getString("text")))){
                Matcher m=CONFIG.matcher(line);
                if(!m.matches())continue;
                String file=local(dir,m.group(2));
                if(m.group(1).equalsIgnoreCase("SHELL")){
                    if(shell!=null || file==null)throw new IOException("无法确定启动外壳 · "+path);
                    shell=file;
                }
                required.add(file);
            }
            if(shell==null || shell.equals(dir+"COMMAND.COM"))continue;
            if(selected!=null || !programs.contains(shell) || shell.endsWith(".BAT"))
                throw new IOException("启动外壳不明确或缺失 · "+shell);
            for(String file:required) if(file==null || !files.contains(file))
                throw new IOException("CONFIG.SYS 依赖缺失或路径不明确 · "+(file==null ? path : file));
            if(!dir.isEmpty()){
                if(dir.indexOf('/')!=dir.length()-1 || info.getJSONArray("entries").length()!=1)
                    throw new IOException("存在其他目录，不能自动提升到根目录 · "+dir);
            }
            JSONArray probes=info.getJSONArray("driveBProbes");
            int matching=0;
            for(int j=0;j<probes.length();j++)if(parent(key(oem(probes.getString(j)))).equals(dir)) matching++;
            selected=new Plan(disk,shell,dir,false,matching>=2);
        }
        return selected;
    }
    Plan analyze(Map<Library.Disk,JSONObject> facts,String source,String requested) throws Exception {
        // IF EXIST also accepts a zero-byte volume marker. Driver files below must be nonempty.
        Set<String> missing=new LinkedHashSet<>(markers); missing.removeAll(owners.keySet());
        Map<String,Trace> traces=new LinkedHashMap<>();
        Set<String> unresolved=new LinkedHashSet<>();
        for(String path:scripts.keySet()){
            Trace trace=trace(path); traces.put(path,trace);
            if(trace.valid) unresolved.addAll(trace.missing);
        }
        if(!missing.isEmpty())throw new IOException("缺少安装盘或数据文件 · "+String.join("、",missing)+
                (unresolved.isEmpty() ? "" : "，启动依赖未找到 · "+String.join("、",unresolved)));
        if(!unavailable.isEmpty() && (source.isEmpty() || !markers.isEmpty()))
            throw new IOException("无法确定 DOS 启动布局，已保留原盘。请检查启动诊断或手选盘位直接运行。");
        if(facts.size()==1){
            Library.Disk disk=facts.keySet().iterator().next();
            JSONObject info=facts.get(disk);
            if(!info.optBoolean("supported"))throw new IOException("无法解析 DOS 卷，可使用现有盘位 · "+unavailable.get(0));
            if(info.optInt("partitions")>1 && info.optString("boot").equals("missing-dos"))
                throw new IOException("多分区硬盘保留原盘，请手动确认盘位 · "+info.optString("partitionTypes"));
            if(GameLibrary.hardDisk(disk) && info.optString("boot").equals("missing-dos") &&
                    (requested.isEmpty() || key(requested).endsWith(".EXE"))){
                Plan own=shell(disk,info);
                if(own!=null && (requested.isEmpty() || own.entry.equals(key(requested))))return own;
            }
        }
        Map<String,Plan> candidates=new LinkedHashMap<>();
        Set<String> called=new HashSet<>();
        for(String name:scripts.keySet()){
            Set<String> all=new LinkedHashSet<>();
            if(!collect(name,traces,new HashSet<>(),all,0) || all.stream().allMatch(p->p.endsWith(".BAT")))continue;
            if(all.stream().anyMatch(DiskInventory::installer))continue;
            for(String dep:all) if(!dep.equals(name) && dep.endsWith(".BAT"))called.add(dep);
            for(Library.Disk disk:owners.get(name)){
                if(!source.isEmpty() && !source.equals(disk.file.getName()))continue;
                boolean cross=all.stream().anyMatch(dep->!owners.get(dep).contains(disk));
                candidates.putIfAbsent(name,new Plan(disk,name,null,cross || (!markers.isEmpty() && facts.size()>1),false));
            }
        }
        if(!requested.isEmpty()){
            if(DiskInventory.installer(requested))
                throw new IOException("安装程序需要目标硬盘，请选择“手动安装到新硬盘”");
            Plan plan=candidates.get(key(requested));
            if(plan==null && !markers.isEmpty())throw new IOException("指定入口未通过盘组依赖检查 · "+requested);
            return plan;
        }
        if(candidates.containsKey("AUTOEXEC.BAT"))return candidates.get("AUTOEXEC.BAT");
        if(candidates.isEmpty() && programs.stream().anyMatch(DiskInventory::installer))
            throw new IOException("发现安装程序，未确认直接启动入口。请选“手动安装到新硬盘”，或指定已安装的游戏程序。");
        if(scripts.containsKey("AUTOEXEC.BAT") && source.isEmpty())
            throw new IOException("AUTOEXEC.BAT 依赖不明确，请手选启动入口");
        candidates.keySet().removeAll(called);
        if(candidates.size()==1 && unresolved.isEmpty())return candidates.values().iterator().next();
        if(candidates.size()>1)throw new IOException("有多个启动脚本，请选择 · "+String.join("、",candidates.keySet()));
        if(!unresolved.isEmpty())throw new IOException("无法解析启动依赖，请确认数据盘 · "+String.join("、",unresolved));
        if(!scripts.isEmpty())throw new IOException("启动脚本包含安装或未识别命令，请手选入口 · "+String.join("、",scripts.keySet()));
        if(facts.size()>1 && source.isEmpty())throw new IOException("未找到启动脚本，请检查首盘或手选启动文件");
        if(facts.size()==1 && programs.size()==1){
            String only=programs.iterator().next();
            if(only.matches("(.*/)?(INST(ALL)?|SETUP|UNINST|FORMAT|COMMAND|SYS)\\.(COM|EXE)"))
                throw new IOException("只找到安装或系统程序，请手选入口 · "+only);
            return new Plan(facts.keySet().iterator().next(),only,null,false,false);
        }
        return null;
    }
}
