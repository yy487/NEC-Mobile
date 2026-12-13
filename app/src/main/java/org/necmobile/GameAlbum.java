package org.necmobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.DateFormat;
import java.util.*;
import java.util.function.Supplier;

/** A private, per-game gallery. Decode a single image at a time. */
final class GameAlbum {
    static File save(File dir) throws IOException {
        File album=new File(dir,"screenshots");
        if(!album.isDirectory() && !album.mkdirs())throw new IOException("无法创建相册");
        Bitmap image=Native.frameBitmap();
        if(image==null)throw new IOException("画面尚未就绪");
        File tmp=null;
        try{
            tmp=File.createTempFile("capture-",".pending",album);
            try(FileOutputStream out=new FileOutputStream(tmp)){
                if(!image.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("截图编码失败");
                out.getFD().sync();
            }
            File saved=new File(album,System.currentTimeMillis()+"-"+UUID.randomUUID()+".png");
            java.nio.file.Files.move(tmp.toPath(),saved.toPath());
            return saved;
        }finally{image.recycle();if(tmp!=null)tmp.delete();}
    }
    static void open(Activity activity,File dir,Supplier<AlertDialog.Builder> dialog){
        File[] list=new File(dir,"screenshots").listFiles(f->f.isFile() && f.getName().endsWith(".png"));
        if(list==null || list.length==0){Toast.makeText(activity,"还没有截图，可在游戏菜单选择截图",Toast.LENGTH_LONG).show();return;}
        Arrays.sort(list,Comparator.comparing(File::getName).reversed());
        show(activity,dialog,list,0);
    }
    private static void show(Activity a,Supplier<AlertDialog.Builder> dialogs,File[] list,int index){
        File file=list[index];
        ImageView picture=new ImageView(a); picture.setAdjustViewBounds(true);
        String title=(index+1)+" / "+list.length+" · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(file.lastModified()));
        AlertDialog.Builder builder=dialogs.get().setTitle(title).setView(picture).setNegativeButton("关闭",null);
        if(index>0)builder.setNeutralButton("上一张",(d,w)->show(a,dialogs,list,index-1));
        if(index+1<list.length)builder.setPositiveButton("下一张",(d,w)->show(a,dialogs,list,index+1));
        AlertDialog viewer=builder.show();
        new Thread(()->{
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.getPath(),options);
            if(options.outWidth<=0 || options.outHeight<=0 || options.outWidth>2048 || options.outHeight>2048)return;
            Bitmap bitmap=BitmapFactory.decodeFile(file.getPath());
            a.runOnUiThread(()->{
                if(viewer.isShowing())picture.setImageBitmap(bitmap);
                else if(bitmap!=null)bitmap.recycle();
            });
        },"screenshot-view").start();
    }
}
