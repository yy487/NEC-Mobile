package org.necmobile;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Run on a disposable test device with an imported game. No original disk is booted. */
public final class BackupFeatureCheck extends Instrumentation {
    private int platform;
    private String name;
    private Context context;
    private GameLibrary library;
    private final StringBuilder report=new StringBuilder();

    @Override public void onCreate(Bundle args){
        super.onCreate(args);
        platform=Integer.parseInt(args.getString("platform","98"));
        name=args.getString("game","tr");
        start();
    }

    private void check(boolean ok,String test) {
        if(!ok)throw new AssertionError(test);
        report.append("PASS ").append(test).append('\n');
    }
    private byte[] hash(File file) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){
            byte[] buffer=new byte[65536]; int count;
            while((count=in.read(buffer))!=-1)digest.update(buffer,0,count);
        }
        return digest.digest();
    }
    private void boot(GameLibrary.Game game,boolean load) throws Exception {
        StateSlots slots=new StateSlots(library.directory(game));
        LaunchMedia launch=load ? slots.restore(game,platform,1) : LaunchMedia.defaults(game);
        Intent intent=library.prepare(game,launch,load).intent(context);
        try{
            check(Native.start(platform,library.directory(game).getAbsolutePath(),intent.getStringExtra("disk"),
                    intent.getStringExtra("secondDisk"),game.mode,intent.getIntExtra("firstIndex",0),
                    intent.getIntExtra("secondIndex",0),true),"start isolated copy");
            long deadline=SystemClock.uptimeMillis()+30000;
            while(Native.startState()==1 && SystemClock.uptimeMillis()<deadline)SystemClock.sleep(50);
            check(Native.startState()==2,"boot copied machine · "+Native.startError());
            if(load){
                slots.load(1);
                check(slots.note(1).equals("backup check"),"load copied machine and keep note");
                slots.save(2);
                if(launch.hardDisk!=null)check(slots.references(game,platform,game.disk(launch.hardDisk.file).file),"restored HDI referenced");
            }else{
                Native.pause(false);
                SystemClock.sleep(1400);
                Native.pause(true);
                slots.save(1);
                slots.note(1,slots.folder(1),"backup check");
            }
        }finally{Native.stop();}
    }
    private void rejected(File file) throws Exception {
        int count=library.list().size();
        boolean refused=false;
        try{GameBackup.restore(context,platform,Uri.fromFile(file));}
        catch(Exception invalid){refused=true;}
        check(refused && library.list().size()==count,"bad archive rejected without game entry");
    }
    private void runCheck(File folder) throws Exception {
        GameLibrary.Game source=null;
        for(GameLibrary.Game game:library.list())if(game.name.equals(name))source=game;
        check(source!=null,"find "+name);
        List<byte[]> before=new ArrayList<>();
        for(Library.Disk item:source.media)before.add(hash(item.file));
        File backup=new File(folder,"first.necsave");
        GameBackup.export(context,platform,source.id,Uri.fromFile(backup));
        byte[] archiveHash=hash(backup);
        boolean refused=false;
        try{GameBackup.export(context,platform,source.id,Uri.fromFile(backup));}
        catch(IOException existing){refused=true;}
        check(refused && Arrays.equals(archiveHash,hash(backup)),"nonempty backup preserved");
        GameLibrary.Game first=GameBackup.restore(context,platform,Uri.fromFile(backup));
        try{
            check(!first.id.equals(source.id) && first.media.size()==source.media.size(),"new game ID and all disks");
            for(int i=0;i<source.media.size();i++)
                check(!source.media.get(i).file.equals(first.media.get(i).file) &&
                    Arrays.equals(before.get(i),hash(first.media.get(i).file)),"private matching disk "+i);
            boot(first,false);
            File second=new File(folder,"second.necsave");
            GameBackup.export(context,platform,first.id,Uri.fromFile(second));
            GameLibrary.Game restored=GameBackup.restore(context,platform,Uri.fromFile(second));
            try{
                check(restored.machineOptions.equals(first.machineOptions) && restored.fontSelection.equals(first.fontSelection) &&
                    restored.favorite==first.favorite && restored.category.equals(first.category),"preserve game configuration");
                StateSlots slots=new StateSlots(library.directory(restored));
                check(!slots.references(restored,platform,first.media.get(0).file),"snapshot detached from previous game");
                boot(restored,true);
            }finally{library.remove(restored);}
            for(int i=0;i<before.size();i++)check(Arrays.equals(before.get(i),hash(source.media.get(i).file)),"original unchanged "+i);
            File bad=new File(folder,"truncated.necsave");
            try(RandomAccessFile file=new RandomAccessFile(bad,"rw")){
                file.write(0x50);
                file.write(0x4b);
            }
            rejected(bad);
            File invalid=new File(folder,"outside.necsave");
            try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(invalid))){
                zip.putNextEntry(new ZipEntry("manifest.json"));
                String body="{\"format\":\"NEC-GAME-1\",\"platform\":"+platform+",\"files\":[{\"name\":\"../outside\",\"bytes\":0}]}";
                zip.write(body.getBytes("UTF-8"));zip.closeEntry();
                zip.putNextEntry(new ZipEntry("data.txt"));zip.closeEntry();
            }
            rejected(invalid);
            File corrupt=new File(folder,"digest.necsave");
            try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(corrupt))){
                zip.putNextEntry(new ZipEntry("manifest.json"));
                String body="{\"format\":\"NEC-GAME-1\",\"platform\":"+platform+",\"files\":[{\"name\":\"cover.png\",\"bytes\":1,\"sha256\":\"wrong\"}]}";
                zip.write(body.getBytes("UTF-8"));zip.closeEntry();
                zip.putNextEntry(new ZipEntry("cover.png"));zip.write(0);zip.closeEntry();
            }
            rejected(corrupt);
        }finally{library.remove(first);}
    }
    @Override public void onStart(){
        Bundle result=new Bundle();
        int code=1;
        try{
            context=getTargetContext();library=new GameLibrary(context,platform);
            File test=Files.createTempDirectory(context.getCacheDir().toPath(),"backup-test-").toFile();
            try{runCheck(test);}
            finally{
                File[] files=test.listFiles();
                if(files!=null)for(File file:files)if(file.isFile())Files.delete(file.toPath());
                Files.delete(test.toPath());
            }
            code=0;
        }catch(Throwable error){
            report.append("FAIL ").append(android.util.Log.getStackTraceString(error));
        }
        result.putString("stream",report.toString());
        finish(code,result);
    }
}
