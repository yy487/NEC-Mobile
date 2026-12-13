package org.necmobile;

import android.app.Instrumentation;
import android.net.Uri;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

/** Device tests on disposable, application-private media. No external storage access. */
public final class MediaFeatureCheck extends Instrumentation {
    private final StringBuilder report=new StringBuilder();
    private String test;
    private File set;
    private GameLibrary library;
    private BootEnvironment boot;

    @Override public void onCreate(Bundle arguments){
        super.onCreate(arguments);
        test=arguments.getString("test","all");
        start();
    }
    private void check(boolean ok,String label){
        if(!ok)throw new AssertionError(label);
        report.append("PASS ").append(label).append('\n');
    }
    private static String hex(byte[] data){
        StringBuilder out=new StringBuilder();
        for(byte b:data)out.append(String.format(Locale.ROOT,"%02x",b&255));
        return out.toString();
    }
    private Uri fixture(String name)throws IOException{
        File file=new File(set,name);
        if(!file.isFile())throw new IOException("Missing test fixture "+name);
        return Uri.fromFile(file);
    }
    private void launch(GameLibrary.Game game)throws Exception{
        game=library.find(game.id);
        library.prepare(game,LaunchMedia.defaults(game));
        report.append("BOOT ").append(game.name).append(" ").append(library.directory(game)).append(" ")
                .append(game.disk(game.hardDisk.isEmpty()?game.first:game.hardDisk).file).append('\n');
    }
    private void ug()throws Exception{
        List<Uri> list=new ArrayList<>();
        list.add(fixture("ug/user_Disk.fdi"));
        for(int i=5;i>=1;i--)list.add(fixture("ug/ugetukd"+i+".FDI"));
        list.add(fixture("ug/ugetuksy.FDI"));
        GameLibrary.Game g=library.importImages(list,"ug");
        check(g.startupReady && g.bootDevice.equals("floppy") && g.hardDisk.isEmpty(),"native boot · "+g.startupHint);
        check("ugetuksy.FDI".equals(g.disk(g.first).name) && "ugetukd1.FDI".equals(g.disk(g.second).name),"boot and first data disk");
        check(!g.userDisk.isEmpty() && g.disk(g.userDisk).name.equals("user_Disk.fdi") && !g.userDisk.equals(g.second),"recognize zero-byte user marker without mounting as data");
        check(g.suggestMouse && g.roles.size()==7,"mouse driver and all disk roles");
        if(g.fontSelection.isEmpty()){
            String font=new FontResources(getTargetContext(),library.directory(g)).importManual(fixture("ug/font.bmp"));
            library.updateGame(g.id,current->current.fontSelection=font);
        }
        launch(g);
    }

    private void missing()throws Exception{
        for(int n=1;n<=10;n++){
            GameLibrary.Game g=new GameLibrary.Game();
            g.machineOptions.put("np2kai_ExMemory","11");
            for(int i=10;i>=1;i--)if(i!=n){
                File disk=new File(fixture("tbs/TwiBusters_"+i+".fdi").getPath());
                g.media.add(new Library.Disk(disk.getName(),disk));
            }
            String error="";
            try{boot.prepare(g,false);}catch(IOException expected){error=expected.getMessage();}
            check(error.contains(TbsInstaller.name(n)) && !g.startupReady && g.generatedMedia.isEmpty() &&
                    "11".equals(g.machineOptions.get("np2kai_ExMemory")),"missing "+TbsInstaller.name(n)+" rejected, explicit RAM retained");
        }
    }

    private void tbs()throws Exception{
        // An installed game updates its own DAT files. On reruns use distinct
        // import URIs so the pristine installer check never touches those saves.
        if(library.list().stream().anyMatch(game->"tbs".equals(game.name))){
            File source=Files.createTempDirectory(getTargetContext().getCacheDir().toPath(),"tbs-check-").toFile();
            GameLibrary.Game fresh=null;
            try{
                List<Uri> copies=new ArrayList<>();
                for(int i=10;i>=1;i--){
                    File from=new File(fixture("tbs/TwiBusters_"+i+".fdi").getPath());
                    File to=new File(source,from.getName());
                    Files.copy(from.toPath(),to.toPath());
                    copies.add(Uri.fromFile(to));
                }
                fresh=library.importImages(copies,"tbs-clean");
                verifyTbs(fresh);
            }finally{
                if(fresh!=null)library.remove(fresh);
                cleanStage(source);
            }
            return;
        }
        List<Uri> list=new ArrayList<>();
        for(int i=10;i>=1;i--)list.add(fixture("tbs/TwiBusters_"+i+".fdi"));
        verifyTbs(library.importImages(list,"tbs"));
    }
    private void verifyTbs(GameLibrary.Game g)throws Exception{
        check(g.startupReady && "hdd".equals(g.bootDevice) && "TBS/TBS.EXE".equals(g.startupEntry),g.startupHint);
        check("7".equals(g.machineOptions.get("np2kai_ExMemory")) && "ON".equals(g.machineOptions.get("np2kai_FastMC")),"new installer RAM and fast memory check");
        File file=g.disk(g.hardDisk).file;
        JSONObject inspection=new JSONObject(Native.inspectDisk(file.getAbsolutePath()));
        check(inspection.getString("config").contains("TBSBOOT.COM") && inspection.getString("boot").equals("ready"),"standalone TBS shell");
        File stage=Files.createTempDirectory(getTargetContext().getCacheDir().toPath(),"readback-").toFile();
        try{
            JSONArray members=new JSONArray(Native.extractDosDisk(file.getAbsolutePath(),stage.getAbsolutePath()));
            Map<String,File> tree=new TreeMap<>();
            for(int j=0;j<members.length();j++){
                JSONObject item=members.getJSONObject(j);String path=item.getString("path");
                if(!item.getBoolean("directory") && path.startsWith("TBS/"))
                    tree.put(path.substring(4),new File(item.getString("host")));
            }
            int slots=0;
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            for(Map.Entry<String,File> item:tree.entrySet()){
                byte[] bytes=Files.readAllBytes(item.getValue().toPath());
                digest.update(item.getKey().getBytes(StandardCharsets.US_ASCII));
                digest.update((byte)0);
                digest.update(MessageDigest.getInstance("SHA-256").digest(bytes));
                boolean blank=bytes.length!=0;
                for(byte b:bytes)if(b!=-1){blank=false;break;}
                if(blank)slots++;
            }
            String hash=hex(digest.digest());
            check(tree.size()==314 && slots==23 && "cc4a54785f46bb382f733d82261d04c230ccf2d67e5b9cb98eb2987e1335f474".equals(hash),
                    "installed HDI vs Rust oracle · "+tree.size()+" files / "+slots+" FF saves · "+hash);
        }finally{cleanStage(stage);}
        GameLibrary.Game repeat=library.prepareStartup(g.id,"auto","none","","","auto",true);
        check(repeat.generatedMedia.size()==1 && repeat.hardDisk.equals(g.hardDisk),"reused installed TBS");
        launch(repeat);
    }
    private static void cleanStage(File stage){
        File[] files=stage.listFiles();
        if(files!=null)for(File f:files)if(f.isFile())f.delete();
        stage.delete();
    }

    private void manual()throws Exception{
        File stage=Files.createTempDirectory(getTargetContext().getCacheDir().toPath(),"install-check-").toFile();
        GameLibrary.Game game=null;
        try{
            File script=new File(stage,"INSTALL.BAT");
            Files.write(script.toPath(),"@ECHO OFF\r\nCOPY B:\\NECMOB\\INSTALL.BAT A:\\NECMOB\\PLAY.BAT\r\n".getBytes(StandardCharsets.US_ASCII));
            File source=new File(stage,"custom.fdi");
            File blank=boot.asset("blank/fat12-1200-v2.fdi","fat12-1200-v2.fdi");
            Native.prepareFloppy(blank.getAbsolutePath(),source.getAbsolutePath(),null,null,new String[]{script.getAbsolutePath()},
                    new byte[][]{"INSTALL.BAT".getBytes(StandardCharsets.US_ASCII)},null);
            game=library.importImages(Collections.singletonList(Uri.fromFile(source)),"Manual installer fixture");
            check(!game.startupReady && game.generatedMedia.isEmpty(),"installer requires explicit selection");
            game=library.prepareStartup(game.id,"install","none","","","auto",true);
            File target=game.disk(game.hardDisk).file;
            check(game.startupReady && !game.first.isEmpty() && game.bootDevice.equals("hdd") &&
                    game.generatedMedia.get(game.hardDisk).role.equals("installer"),"installation target and installer floppy");
            boolean refused=false;
            try{library.prepareStartup(game.id,"installed","none","","NECMOB/PLAY.BAT","auto",true);}
            catch(IOException expected){refused=true;}
            check(refused && library.find(game.id).hardDisk.equals(target.getName()),"refuse missing installed executable without replacing target");
            // Simulate the guest's file copy only; this case exercises the transition to post-install mode.
            File copy=new File(stage,"copied.hdi");
            Native.prepareFloppy(target.getAbsolutePath(),copy.getAbsolutePath(),null,null,new String[]{script.getAbsolutePath()},
                    new byte[][]{"PLAY.BAT".getBytes(StandardCharsets.US_ASCII)},null);
            android.system.Os.rename(copy.getAbsolutePath(),target.getAbsolutePath());
            game=library.prepareStartup(game.id,"installed","none","","NECMOB/PLAY.BAT","auto",true);
            check(game.startupReady && game.first.isEmpty() && !game.hardDisk.equals(target.getName()) && target.exists(),
                    "launch copy of completed installation, target preserved");
        }finally{
            if(game!=null)library.remove(game);
            cleanStage(stage);
        }
    }
    private boolean run(String name){return "all".equals(test) || name.equals(test);}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            library=new GameLibrary(getTargetContext(),98);
            boot=new BootEnvironment(getTargetContext(),library);
            set=new File(getTargetContext().getFilesDir(),"testset");
            if(run("missing"))missing();
            if(run("tbs"))tbs();
            if(run("ug"))ug();
            if(run("manual"))manual();
            if(report.length()==0)throw new IOException("Unknown selection");
            result.putString("stream",report.toString());finish(0,result);
        }catch(Throwable error){
            result.putString("stream",report+"FAIL "+android.util.Log.getStackTraceString(error));finish(1,result);
        }
    }
}
