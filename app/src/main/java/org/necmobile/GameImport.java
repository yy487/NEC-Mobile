package org.necmobile;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Describes a user's selection before choosing the existing disk or DOS importer. */
final class GameImport {
    final List<Uri> sources;
    final String title;
    final boolean folder, zip;
    int images, programs;
    final CdRom.Plan optical=new CdRom.Plan();
    private int inspected;
    GameImport(List<Uri> sources,String title,boolean folder,boolean zip){
        this.sources=new ArrayList<>(sources);this.title=title.isEmpty()?"游戏":title.substring(0,Math.min(80,title.length()));
        this.folder=folder;this.zip=zip;
    }
    boolean mixed(){return images>0 && programs>0 && !optical.present();}
    static List<GameImport> inspect(Context context,GameLibrary library,int platform,List<Uri> selection,boolean folder) throws Exception {
        if(selection.isEmpty()||selection.size()>512)throw new IOException("请选择一款游戏的磁盘，或一个或多个游戏 ZIP");
        List<GameImport> plans=new ArrayList<>();
        List<Uri> loose=new ArrayList<>();List<String> names=new ArrayList<>();
        Set<Uri> bins=new HashSet<>();
        for(Uri uri:new LinkedHashSet<>(selection)){
            if(folder){
                String id=DocumentsContract.getTreeDocumentId(uri);
                String label=library.legacy.name(DocumentsContract.buildDocumentUriUsingTree(uri,id));
                GameImport plan=new GameImport(Collections.singletonList(uri),label,true,false);
                plan.walk(context,platform,uri,id,"",0);plans.add(plan);continue;
            }
            String name=library.legacy.name(uri);
            byte[] prefix=prefix(context,uri);
            boolean packed=prefix.length>=4 && prefix[0]=='P' && prefix[1]=='K' &&
                    ((prefix[2]==3 && prefix[3]==4)||(prefix[2]==5 && prefix[3]==6));
            if(!packed && !name.toLowerCase(Locale.ROOT).endsWith(".zip")){
                String extension=DiskFormats.extension(platform,name,prefix);
                if(platform==98 && extension.isEmpty() && name.matches("(?i).+\\.bin"))bins.add(uri);
                if(!bins.contains(uri) && !(platform==98 && name.matches("(?i).+\\.cue")) && extension.isEmpty())
                    throw new IOException("PC-"+platform+" 无法直接导入 "+name+"。请选择磁盘镜像、游戏 ZIP 或游戏文件夹");
                loose.add(uri);names.add(name);continue;
            }
            GameImport plan=new GameImport(Collections.singletonList(uri),stem(name),false,true);
            try(ZipFile archive=openArchive(context,uri,8L<<30)){
                if(archive.size()>2048)throw new IOException("ZIP 项目过多，请选择单款游戏");
                Enumeration<? extends ZipEntry> entries=archive.entries();
                while(entries.hasMoreElements()){
                    ZipEntry e=entries.nextElement();if(e.isDirectory())continue;
                    String path=e.getName().replace('\\','/');
                    plan.count(platform,path,()->archive.getInputStream(e));
                }
            }catch(ZipException invalid){throw new IOException(name+" 不是可读取的游戏 ZIP",invalid);}
            plans.add(plan);
        }
        if(!loose.isEmpty()){
            String title=stem(names.get(0));
            if(loose.size()>1){
                String parent=null;
                for(Uri uri:loose){
                    if(!"com.android.externalstorage.documents".equals(uri.getAuthority())){parent=null;break;}
                    String id=DocumentsContract.getDocumentId(uri);int slash=id.lastIndexOf('/');
                    if(slash<0){parent=null;break;}
                    String p=id.substring(0,slash);
                    if(parent!=null&&!parent.equals(p)){parent=null;break;}
                    parent=p;
                }
                if(parent!=null)title=parent.substring(Math.max(parent.lastIndexOf(':'),parent.lastIndexOf('/'))+1);
            }
            GameImport plan=new GameImport(loose,title,false,false);
            for(int i=0;i<loose.size();i++){
                Uri file=loose.get(i);
                String name=names.get(i);
                if(platform==98 && name.matches("(?i).+\\.cue"))
                    plan.count(platform,name,()->context.getContentResolver().openInputStream(file));
                else if(!bins.contains(file))plan.images++;
            }
            if(!plan.optical.present() && plan.images<loose.size())throw new IOException("光盘 BIN 需要一起选择配套的 CUE 和引导盘");
            plans.add(0,plan);
        }
        for(GameImport plan:plans) if(plan.images+plan.programs==0)
            throw new IOException(plan.title+" 中没有找到 PC-"+platform+" 磁盘镜像"+(platform==98?"或 DOS 启动文件":""));
        return plans;
    }
    private static String stem(String name){int dot=name.lastIndexOf('.');return dot>0?name.substring(0,dot):name;}
    private static byte[] prefix(Context context,Uri uri) throws IOException{
        try(InputStream raw=context.getContentResolver().openInputStream(uri)){
            if(raw==null)throw new IOException("无法读取所选文件");
            return DiskFormats.prefix(new BufferedInputStream(raw,64));
        }
    }
    private interface Open {InputStream get() throws IOException;}
    private void count(int platform,String path,Open open) throws IOException{
        String leaf=path.substring(path.lastIndexOf('/')+1);
        if(DiskFormats.accepts(platform,leaf)){images++;return;}
        if(platform!=98)return;
        if(leaf.matches("(?i).+\\.cue")){
            try(InputStream input=open.get()){optical.add(path,input);}
            images++;return;
        }
        if(leaf.matches("(?i).+\\.(bat|exe|com)")){programs++;return;}
        // Some old NFD dumps have lost their extension.
        try(InputStream input=open.get()){
            if(input==null)throw new IOException("无法读取 "+leaf);
            if(!DiskFormats.extension(platform,leaf,DiskFormats.prefix(new BufferedInputStream(input,64))).isEmpty())images++;
        }
    }
    private void walk(Context context,int platform,Uri tree,String document,String parent,int depth) throws Exception{
        if(depth>12)throw new IOException("游戏目录层级过深");
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,document);
        String[] columns={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE};
        try(Cursor cursor=context.getContentResolver().query(children,columns,null,null,null)){
            if(cursor==null)throw new IOException("无法读取游戏文件夹");
            while(cursor.moveToNext()){
                if(++inspected>2048)throw new IOException("请选择单款游戏的文件夹");
                String id=cursor.getString(0);
                String path=parent+cursor.getString(1);
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2)))walk(context,platform,tree,id,path+"/",depth+1);
                else count(platform,path,()->context.getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree,id)));
            }
        }
    }
    static ZipFile openArchive(Context context,Uri uri,long limit) throws IOException{
        // Local SAF files can expose the ZIP central directory without a full copy.
        try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(uri,"r")){
            if(fd==null)throw new IOException("无法打开游戏 ZIP");
            if(fd.getStatSize()>limit)throw new IOException("游戏 ZIP 超过 "+(limit>>30)+" GiB");
            try{
                Os.lseek(fd.getFileDescriptor(),0,OsConstants.SEEK_CUR);
                return new ZipFile("/proc/self/fd/"+fd.getFd(),DosLibrary.OEM);
            }catch(ErrnoException pipe){if(pipe.errno!=OsConstants.ESPIPE)throw new IOException(pipe);}
            catch(FileNotFoundException unavailable){/* Providers may disable reopening file descriptors. */}
        }
        File temp=File.createTempFile("game-import-",".zip",context.getCacheDir());
        try{
            try(InputStream raw=context.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temp)){
                if(raw==null)throw new IOException("无法读取游戏 ZIP");Library.copy(raw,out,limit);
            }
            return new ZipFile(temp,DosLibrary.OEM);
        }finally{temp.delete();} // Android retains an opened archive until ZipFile.close().
    }
}
