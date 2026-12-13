package org.necmobile;

import android.app.Instrumentation;
import android.net.Uri;
import android.os.Bundle;
import org.json.JSONObject;
import java.io.*;
import java.util.*;

/** Run on a disposable test device with files/testset populated from local game copies. */
public final class BootFeatureCheck extends Instrumentation {
    private final StringBuilder report=new StringBuilder();
    private String test;
    private File set;
    private GameLibrary library;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        test=arguments.getString("test","all");
        start();
    }
    private void check(boolean valid,String message) {
        if(!valid)throw new AssertionError(message);
        report.append("PASS ").append(message).append('\n');
    }
    private JSONObject inspect(File disk) throws Exception {
        return new JSONObject(Native.inspectDisk(disk.getAbsolutePath()));
    }
    private void missing() throws Exception {
        for(int absent=1;absent<=8;absent++){
            GameLibrary.Game game=new GameLibrary.Game();
            for(int n=1;n<=8;n++)if(n!=absent){
                File file=new File(set,"d"+n+".d88");
                game.media.add(new Library.Disk(file.getName(),file));
            }
            String reason="";
            try{new BootEnvironment(getTargetContext(),library).prepare(game,false);}
            catch(IOException expected){reason=expected.getMessage();}
            check(!game.startupReady && game.generatedMedia.isEmpty() && reason.contains(absent==1?"首盘":"DISK."+absent),
                    "missing "+absent+" · "+reason);
        }
    }
    private void sample(String id) throws Exception {
        List<Uri> files=new ArrayList<>();
        if(id.equals("chrome"))for(int i=8;i>0;i--)files.add(Uri.fromFile(new File(set,"d"+i+".d88")));
        else files.add(Uri.fromFile(new File(set,id+".hdi")));
        if(test.equals("fresh")){
            File copy=new File(set,UUID.randomUUID().toString());
            if(!copy.mkdir())throw new IOException("Cannot stage fixture");
            for(int i=0;i<files.size();i++){
                File from=new File(files.get(i).getPath()), to=new File(copy,from.getName());
                java.nio.file.Files.copy(from.toPath(),to.toPath());
                files.set(i,Uri.fromFile(to));
            }
        }
        GameLibrary.Game game=library.importImages(files,id);
        check(game.startupReady && game.bootDevice.equals("hdd"),id+" · "+game.startupHint);
        if(id.equals("before")){
            if(!game.generatedMedia.isEmpty()) game=library.prepareStartup(game.id,"auto","none","","","off",true);
            check(!game.generatedMedia.containsKey(game.hardDisk),"preserve bootable disk");
            game=library.prepareStartup(game.id,"auto","none","","","on",true);
        }
        boolean chrome=id.equals("chrome");
        File hdi=game.disk(game.hardDisk).file;
        JSONObject output=inspect(hdi);
        check(output.getString("boot").equals("ready") && output.getInt("partitions")== (chrome?1:2),id+" verified partition layout");
        if(!id.equals("before")){
            check(game.startupEntry.equals(chrome?"CP.BAT":"HR/MS.EXE"),game.startupEntry);
            if(!chrome)check(output.getString("config").toUpperCase(Locale.ROOT).contains("MS.EXE") && output.getString("autoexec").isEmpty(),"preserved shell");
            int count=game.generatedMedia.size();
            game=library.prepareStartup(game.id,"auto","none","","","auto",true);
            check(game.generatedMedia.size()==count && game.hardDisk.equals(hdi.getName()),"reuse exact plan");
            if(id.equals("hr")){
                GameLibrary.Game alternate=library.prepareStartup(game.id,"auto","none","","","off",true);
                check(!alternate.hardDisk.equals(game.hardDisk) && hdi.isFile() &&
                    inspect(alternate.disk(alternate.hardDisk).file).getInt("partitions")==1,"disable auxiliary without replacing old disk");
                game=library.prepareStartup(game.id,"auto","none","","","auto",true);
                check(game.hardDisk.equals(hdi.getName()),"return to previous writable disk");
            }
        }
        if(id.equals("tr") && game.fontSelection.isEmpty()){
            String font=new FontResources(getTargetContext(),library.directory(game)).importManual(Uri.fromFile(new File(set,"font.bmp")));
            library.updateGame(game.id,current->current.fontSelection=font);
        }
        game=library.find(game.id);
        library.prepare(game,LaunchMedia.defaults(game));
        if(id.equals("tr") && new StateSlots(library.directory(game)).hasAuto()){
            StateSlots slots=new StateSlots(library.directory(game));
            check(slots.references(game,98,hdi),"snapshot pins the correct HDI");
            check(slots.restore(game,98,StateSlots.AUTO).hardDisk.file.equals(game.hardDisk),"decode snapshot metadata");
        }
        report.append("BOOT ").append(id).append(" ").append(library.directory(game)).append(" ").append(hdi).append('\n');
    }
    private void malformed() throws Exception {
        File original=new File(set,"hr.hdi");
        JSONObject facts=inspect(original);
        check(facts.getString("boot").equals("missing-dos") && facts.getInt("sectorSize")==1024 &&
                facts.getString("partitionTypes").equals("0:2081"),"unmodified 20 81, 512 to 1024 byte sectors");
        File probe=File.createTempFile("bad-",".hdi",getTargetContext().getCacheDir());
        try{
            try(FileInputStream input=new FileInputStream(original);FileOutputStream output=new FileOutputStream(probe)){
                Library.copy(input,output,16*1024*1024);
            }
            try(RandomAccessFile edit=new RandomAccessFile(probe,"rw")){
                edit.seek(4608);byte[] partition=new byte[32];edit.readFully(partition);
                edit.write(partition);
                check(!inspect(probe).getBoolean("supported"),"reject duplicate volume start");
                edit.seek(4640);edit.write(new byte[32]);
                edit.seek(4608+14);edit.write(2);
                check(!inspect(probe).getBoolean("supported"),"reject FAT crossing partition end");
                edit.setLength(4608);
                check(!inspect(probe).getBoolean("supported"),"reject truncated HDI");
            }
        }finally{probe.delete();}
        Library.Disk disk=new Library.Disk("test",original);
        Map<Library.Disk,JSONObject> map=new LinkedHashMap<>();
        map.put(disk,facts);
        for(int i=0;i<facts.getJSONArray("files").length();i++)
            if(facts.getJSONArray("files").getString(i).equals("HR/CACHE.SYS"))facts.getJSONArray("files").remove(i);
        boolean refused=false;
        try{new DosLaunchAnalyzer(map).analyze(map,"","");}
        catch(IOException e){refused=e.getMessage().contains("CACHE.SYS");}
        check(refused,"missing shell driver blocks automatic root installation");
        File template=new BootEnvironment(getTargetContext(),library).asset("boot/freedos-v2.hdi","freedos-v2.hdi");
        File output=new File(getTargetContext().getCacheDir(),UUID.randomUUID()+".hdi");
        try{
            refused=false;
            try{Native.buildDosDisk(template.getAbsolutePath(),output.getAbsolutePath(),new String[]{original.getAbsolutePath()},
                    new byte[][]{"COMMAND.COM".getBytes("US-ASCII")},null,null,true,false);}
            catch(IOException e){refused=true;}
            check(refused && !output.exists(),"system file collision leaves no result");
            refused=false;
            try{Native.buildDosDisk(template.getAbsolutePath(),output.getAbsolutePath(),new String[]{original.getAbsolutePath(),original.getAbsolutePath()},
                    new byte[][]{"COPY.EXE".getBytes("US-ASCII"),"copy.exe".getBytes("US-ASCII")},null,null,true,false);}
            catch(IOException e){refused=true;}
            check(refused && !output.exists(),"partial output discarded after duplicate name");
        }finally{output.delete();}
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try{
            library=new GameLibrary(getTargetContext(),98);
            set=new File(getTargetContext().getFilesDir(),"testset");
            if(test.equals("all") || test.equals("missing"))missing();
            if(test.equals("all") || test.equals("malformed"))malformed();
            for(String name:new String[]{"chrome","hr","tr","before"})if(test.equals("all") || test.equals("fresh") || test.equals(name))sample(name);
            result.putString("stream",report.toString()); finish(0,result);
        } catch(Throwable error){
            result.putString("stream",report+"FAIL "+android.util.Log.getStackTraceString(error)); finish(1,result);
        }
    }
}
