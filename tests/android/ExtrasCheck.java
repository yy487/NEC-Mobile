package org.necmobile;

import android.app.Instrumentation;
import android.os.Bundle;
import android.os.SystemClock;
import android.net.Uri;
import android.graphics.BitmapFactory;
import android.view.MotionEvent;
import android.view.View;
import org.json.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

public final class ExtrasCheck extends Instrumentation {
    private final StringBuilder report=new StringBuilder();
    private File set;
    private GameLibrary library;
    private String which;
    private void check(boolean value,String name) throws IOException {
        if(!value)throw new IOException(name);
        report.append("PASS ").append(name).append('\n');
    }
    @Override public void onCreate(Bundle args){super.onCreate(args);which=args.getString("test","all");start();}
    private void survey()throws Exception{
        File[] disks=new File(set,"samples").listFiles();
        check(disks!=null && disks.length>0,"samples available");
        JSONObject summary=new JSONObject();
        int n=0;
        for(File disk:disks){
            JSONObject info=new JSONObject(Native.inspectDisk(disk.getAbsolutePath()));
            if(info.optBoolean("supported"))n++;
            summary.put(disk.getName(),new JSONObject().put("boot",info.optString("boot","unrecognized"))
                .put("format",info.optString("format")).put("inferred",info.optBoolean("inferred"))
                .put("reason",info.optString("reason")).put("files",info.has("files")?info.getJSONArray("files").length():0));
        }
        Files.write(new File(set,"sample-results.json").toPath(),summary.toString().getBytes("UTF-8"));
        check(n>0,"disk inspection completed "+n+" directory probes / "+disks.length);
    }
    private void append()throws Exception{
        List<Uri> list=new ArrayList<>();
        for(int i=1;i<=8;i++)if(i!=6 && i!=8)list.add(Uri.fromFile(new File(set,"d"+i+".d88")));
        GameLibrary.Game g=library.importImages(list,"append test");
        File zip=new File(set,"append.zip");
        try{
            check(!g.startupReady && g.startupHint.contains("DISK.6"),"incomplete game held");
            library.updateGame(g.id,v->{v.favorite=true;v.category="推理";});
            g=library.append(g.id,Collections.singletonList(Uri.fromFile(new File(set,"d6.d88"))),false);
            check(!g.startupReady && g.startupHint.contains("DISK.8"),"single disk accepted and missing hint updated");
            try(ZipOutputStream output=new ZipOutputStream(new FileOutputStream(zip))){
                for(int i:new int[]{6,8}){
                    output.putNextEntry(new ZipEntry("more/d"+i+".d88"));
                    Files.copy(new File(set,"d"+i+".d88").toPath(),output);
                    output.closeEntry();
                }
            }
            g=library.append(g.id,Collections.singletonList(Uri.fromFile(zip)),false);
            check(g.startupReady && g.media.size()==9 && g.generatedMedia.size()==1 && g.favorite &&
                    g.category.equals("推理"),"ZIP supplement deduplicated and boot disk built; metadata retained");
            boolean rejected=false;
            try{library.append(g.id,Collections.singletonList(Uri.fromFile(zip)),false);}
            catch(IOException expected){rejected=true;}
            check(rejected && library.find(g.id).media.size()==9,"repeated supplement preserved current game");
        }finally{zip.delete();library.remove(g);}
    }
    private void play()throws Exception{
        GameLibrary.Game g=library.list().stream().filter(item->"tbs".equals(item.name)).findFirst().get();
        File dir=library.directory(g);
        library.prepare(g,LaunchMedia.defaults(g));
        try{
            check(Native.start(98,dir.getAbsolutePath(),g.disk(g.hardDisk).file.getAbsolutePath(),"",g.mode,0,0,true),"boot private installed disk");
            Native.speed(0);Native.pause(false);
            long deadline=SystemClock.elapsedRealtime()+45000;
            String log="";
            while(SystemClock.elapsedRealtime()<deadline){
                SystemClock.sleep(125);
                log=new String(Native.dosAccess(),DosLibrary.OEM);
                if(log.contains("IPL.BIN [OK]"))break;
            }
            check(log.contains("TBS.EXE") && log.contains("IPL.BIN [OK]"),"real DOS open result and EXEC");
            Native.speed(100);
            // The emulator thread applies the speed change and then Android
            // opens a new audio route. A fixed delay races the route callback.
            long audioDeadline=SystemClock.elapsedRealtime()+5000;
            while((Native.audioDevice()==0 || !Native.audioInfo().contains("Actual:")) &&
                    SystemClock.elapsedRealtime()<audioDeadline)SystemClock.sleep(50);
            check(Native.audioDevice()!=0 && Native.audioInfo().contains("Actual:"),"speed switch restored audio");
            File shot=GameAlbum.save(dir);
            android.graphics.Bitmap bmp=BitmapFactory.decodeFile(shot.getPath());
            check(bmp!=null && bmp.getWidth()>0 && bmp.getHeight()>0,"PNG screenshot");
            bmp.recycle();Native.pause(true);
            StateSlots states=new StateSlots(dir);states.save(1);
            check(states.thumbnail(1)!=null,"thumbnail created");
        }finally{Native.stop();}
    }
    private void zoom() throws Exception {
        View v=new View(getTargetContext());v.layout(0,0,640,400);
        ScreenZoom zoom=new ScreenZoom(v);
        MotionEvent.PointerProperties[] ids={new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()};
        ids[1].id=1;
        MotionEvent.PointerCoords[] xy={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};
        xy[0].x=280;xy[1].x=360;xy[0].y=xy[1].y=200;
        int[] cancelled={0};
        for(int action:new int[]{MotionEvent.ACTION_POINTER_DOWN|256,MotionEvent.ACTION_MOVE}){
            if(action==MotionEvent.ACTION_MOVE){xy[0].x=210;xy[1].x=430;}
            MotionEvent event=MotionEvent.obtain(0,10,action,2,ids,xy,0,0,1,1,0,0,0,0);
            zoom.touch(event,()->cancelled[0]++);event.recycle();
        }
        check(cancelled[0]==1 && v.getScaleX()>2 && v.getScaleX()==v.getScaleY(),"pinch consumes two-finger click and scales");
        zoom.reset();check(v.getScaleX()==1 && v.getTranslationX()==0,"zoom reset");
    }
    @Override public void onStart(){
        Bundle result=new Bundle();int code=1;
        try{
            set=new File(getTargetContext().getFilesDir(),"testset");
            library=new GameLibrary(getTargetContext(),98);
            if(which.equals("survey"))survey();
            else if(which.equals("pending")){
                // Leave one incomplete game for the UI walkthrough on a disposable emulator.
                List<Uri> disks=new ArrayList<>();
                for(int i=1;i<=8;i++)if(i!=6)disks.add(Uri.fromFile(new File(set,"d"+i+".d88")));
                GameLibrary.Game game=library.importImages(disks,"银白色的乐园");
                check(!game.startupReady && game.startupHint.contains("DISK.6"),"pending game for navigation check");
            }
            else{append();zoom();play();}
            code=0;
        }catch(Throwable problem){report.append("FAIL ").append(android.util.Log.getStackTraceString(problem));}
        result.putString("stream",report.toString());finish(code,result);
    }
}
