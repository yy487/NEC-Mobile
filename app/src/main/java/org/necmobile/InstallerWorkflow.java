package org.necmobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Files;
import java.util.*;

/** Unknown installer formats are run by DOS only on explicit request.
 * The install target and the playable image are always separate from the sources. */
final class InstallerWorkflow {
    private static final String ENTRY="NECMOB/START.BAT";
    private static final String AUTOEXEC="@ECHO OFF\r\nA:\\NECMOB\\START.BAT\r\n";

    static void prepare(GameLibrary library,GameLibrary.Game game,DiskInventory inventory,File template)throws Exception{
        boolean run=game.startupSystem.equals("installed");
        Library.Disk source;
        String command;
        byte[] oldScript=null;
        if(run){
            source=null;
            for(Library.Disk disk:game.media){
                GameLibrary.GeneratedMedia item=game.generatedMedia.get(disk.file.getName());
                if(item!=null && item.role.equals("installer") &&
                        (game.startupSource.isEmpty() || disk.file.getName().equals(game.startupSource)))source=disk;
            }
            if(source==null || !source.file.isFile())throw new IOException("请先完成硬盘安装，再选择安装目标");
            JSONObject info=new JSONObject(Native.inspectDisk(source.file.getAbsolutePath()));
            if(!info.optBoolean("supported") || !info.optString("boot").equals("ready") || info.optInt("partitions")!=1)
                throw new IOException("安装目标没有可识别的 DOS 系统，原盘保留");
            if(!AUTOEXEC.equals(info.optString("autoexec")))throw new IOException("安装器已更换启动文件，请使用现有盘位从安装硬盘启动");
            JSONArray scripts=info.getJSONArray("batches");
            for(int i=0;i<scripts.length();i++){
                JSONObject script=scripts.getJSONObject(i);
                if(ENTRY.equalsIgnoreCase(script.getString("path")))oldScript=script.getString("text").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
            }
            if(oldScript==null)throw new IOException("安装器已更换启动方式，请使用现有盘位");
            command=select(info,game.startupEntry,false);
            template=source.file;
        }else{
            if(game.startupSource.isEmpty()){
                if(inventory.installers.size()!=1)throw new IOException("请选择包含安装程序的软盘和启动文件");
                source=inventory.installers.keySet().iterator().next();
            }else source=game.disk(game.startupSource);
            JSONObject info=inventory.facts.get(source);
            if(info==null || !info.optBoolean("supported") || !info.optBoolean("floppy") || GameLibrary.hardDisk(source))
                throw new IOException("请选择可读的 DOS 安装软盘");
            command=select(info,game.startupEntry,true);
        }
        File media=new File(library.directory(game),"media");
        if(!media.isDirectory() && !media.mkdirs())throw new IOException("无法创建安装目录");
        if(media.getUsableSpace()<MediaInput.size(template)*(run?2L:1L))throw new IOException("安装硬盘的暂存空间不足");
        String id=UUID.randomUUID().toString();
        File temp=new File(media,id+".pending.hdi"),target=new File(media,id+".hdi");
        String path=command.replace('/','\\');
        String drive=run?"A:":"B:";
        String working=path.indexOf('\\')<0?"":path.substring(0,path.lastIndexOf('\\'));
        String script="@ECHO OFF\r\n"+drive+"\r\nCD \\"+working+"\r\n"+drive+"\\"+path+"\r\n";
        try{
            if(run){
                Files.copy(template.toPath(),temp.toPath());
                Native.updateInstalledStartup(temp.getAbsolutePath(),oldScript,script.getBytes(DosLibrary.OEM));
            }else{
                Native.buildDosDisk(template.getAbsolutePath(),temp.getAbsolutePath(),new String[0],new byte[0][],
                        script.getBytes(DosLibrary.OEM),AUTOEXEC.getBytes(DosLibrary.OEM),false,false);
            }
            JSONObject result=new JSONObject(Native.inspectDisk(temp.getAbsolutePath()));
            JSONArray scripts=result.getJSONArray("batches");
            boolean verified=false;
            for(int i=0;i<scripts.length();i++){
                JSONObject item=scripts.getJSONObject(i);
                if(ENTRY.equalsIgnoreCase(item.getString("path")) &&
                        script.equals(DosLaunchAnalyzer.oem(item.getString("text"))))verified=true;
            }
            if(!verified || !AUTOEXEC.equals(result.optString("autoexec")) || !"ready".equals(result.optString("boot")))
                throw new IOException("启动脚本校验失败，保留原盘");
            MediaInput.convert(temp,MediaInput.level(library.legacy.context));
            Files.move(temp.toPath(),target.toPath());
        }finally{temp.delete();}
        String name=target.getName(), role=run?"游戏硬盘":"安装目标硬盘";
        game.media.add(new Library.Disk(role+" · "+command+" · "+id.substring(0,6),target));
        game.generatedMedia.put(name,new GameLibrary.GeneratedMedia(run?"installed":"installer","freedos",HdiBuildPlan.VERSION,command));
        game.roles.put(name,role);
        game.startupInstance=name;game.startupEntry=command;game.startupSource=source.file.getName();
        game.first=run?"":source.file.getName();game.second="";game.hardDisk=name;
        game.firstIndex=game.secondIndex=0;game.bootDevice="hdd";game.startupReady=true;
        game.startupHint=run?"已校验游戏硬盘 · "+command:
                "请重新启动运行 "+command+"。选择 A: 硬盘为目标，安装盘在第一软驱（B:）。完成后退出，选择“启动已安装程序”。";
    }
    private static String select(JSONObject info,String requested,boolean installer)throws Exception{
        List<String> candidates=new ArrayList<>();
        JSONArray programs=info.getJSONArray("programs");
        String wanted=requested.replace('\\','/');
        for(int i=0;i<programs.length();i++){
            String path=DosLaunchAnalyzer.oem(programs.getString(i));
            if(path.equalsIgnoreCase("COMMAND.COM") || path.equalsIgnoreCase("AUTOEXEC.BAT") || path.equalsIgnoreCase(ENTRY))continue;
            if(!wanted.isEmpty()?wanted.equalsIgnoreCase(path):installer==DiskInventory.installer(path))candidates.add(path);
        }
        if(candidates.isEmpty())throw new IOException(installer?"未找到安装程序，请指定软盘上的入口路径":"未发现游戏程序，请确认已安装完成或手选入口");
        if(candidates.size()!=1)throw new IOException("请指定一个入口 · "+String.join("、",candidates.subList(0,Math.min(10,candidates.size()))));
        String entry=candidates.get(0);
        for(String part:entry.split("/",-1))DosLibrary.component(part);
        return entry;
    }
}
