package org.necmobile;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

/** Capture checkpoints on a disposable copy. The caller inspects the resulting frames. */
public final class BootPlaybackCheck extends Instrumentation {
    private String name;
    private File target;
    private final AtomicInteger frames=new AtomicInteger();
    private volatile String capture;
    private volatile Exception failure;
    @Override public void onCreate(Bundle args){
        super.onCreate(args); name=args.getString("game"); start();
    }
    private void frame(ImageReader reader) {
        try(Image image=reader.acquireLatestImage()){
            if(image==null)return;
            frames.incrementAndGet();
            String path=capture;
            if(path==null)return;
            int width=image.getWidth(),height=image.getHeight();
            Image.Plane plane=image.getPlanes()[0];
            ByteBuffer buffer=plane.getBuffer();
            byte[] pixels=new byte[width*height*4];
            for(int i=0;i<height;i++){
                buffer.position(i*plane.getRowStride()); buffer.get(pixels,i*width*4,width*4);
            }
            Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels));
            try(FileOutputStream out=new FileOutputStream(new File(target,path+".png"))){
                if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("capture failed");
            } finally{bitmap.recycle();}
            capture=null;
        }catch(Exception e){failure=e;}
    }
    private void advance(int count) throws Exception {
        int until=frames.get()+count;
        long deadline=SystemClock.elapsedRealtime()+30000+count*100L;
        while(frames.get()<until){
            if(failure!=null)throw failure;
            if(Native.startState()==3 || SystemClock.elapsedRealtime()>deadline)
                throw new IOException(Native.status()+" at "+frames.get());
            SystemClock.sleep(5);
        }
    }
    private void snapshot(String label) throws Exception{
        capture=name+"-"+label;
        while(capture!=null)advance(1);
    }
    private void click(int buttons) throws Exception{
        Native.mouse(0,0,buttons);advance(12); Native.mouse(0,0,0);advance(12);
    }
    @Override public void onStart(){
        HandlerThread thread=new HandlerThread("captures"); thread.start();
        ImageReader reader=ImageReader.newInstance(640,400,PixelFormat.RGBA_8888,3);
        reader.setOnImageAvailableListener(this::frame,new Handler(thread.getLooper()));
        Bundle output=new Bundle();
        int code=1;
        try{
            GameLibrary library=new GameLibrary(getTargetContext(),98);
            target=new File(getTargetContext().getFilesDir(),"testset");
            GameLibrary.Game game=null;
            for(GameLibrary.Game entry:library.list())if(entry.name.equals(name))game=entry;
            if(game==null || !game.startupReady)throw new IOException("fixture not ready");
            LaunchMedia media=LaunchMedia.defaults(game);
            game.machineOptions.put("host_speed","200");
            library.prepare(game,media);
            Native.surface(reader.getSurface());
            if(!Native.start(98,library.directory(game).getAbsolutePath(),game.disk(game.hardDisk).file.getAbsolutePath(),"",game.mode,0,0,true))
                throw new IOException("cannot start");
            Native.pause(false);
            if(name.equals("tbs")){
                advance(1800);snapshot("menu");
                for(int i=0;i<10;i++){Native.mouse(i%2==0?17:18,i<4?12:11,0);advance(2);}
                advance(18);snapshot("pointer");
                click(1);advance(800);click(2);advance(160);
                Native.key(27,true);advance(10);Native.key(27,false);advance(1500);
                click(1);advance(2200);
            }else if(name.equals("chrome")){
                advance(2280); snapshot("menu");
                for(int i=0;i<50;i++){Native.mouse(-20,-20,0);advance(1);}
                for(int i=0;i<10;i++){Native.mouse(10,17,0);advance(1);}
                advance(15);snapshot("hover");click(1);advance(1400);click(1);advance(1450);click(1);advance(2350);
            }else{
                advance(1240);click(2);advance(1050);snapshot("menu");click(2);advance(1930);
            }
            if(name.equals("tbs")){
                snapshot("start");
                for(int i=0;i<8;i++){Native.mouse(17,9,0);advance(3);}
                advance(30);snapshot("new");click(1);advance(1100);snapshot("begin");
                click(1);advance(2600);
            }
            snapshot("story");
            try(FileOutputStream log=new FileOutputStream(new File(target,name+"-dos.txt"))){
                log.write(new String(Native.dosAccess(),DosLibrary.OEM).getBytes("UTF-8"));
            }
            output.putString("stream","PASS "+name+" frames="+frames.get()+" · inspect menu and story captures\n");
            code=0;
        }catch(Throwable e){output.putString("stream","FAIL "+android.util.Log.getStackTraceString(e));}
        finally{Native.stop();Native.surface(null);reader.close();thread.quitSafely();}
        finish(code,output);
    }
}
