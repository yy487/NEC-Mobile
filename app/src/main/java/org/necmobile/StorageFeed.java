package org.necmobile;

import android.content.Context;
import android.os.FileObserver;
import android.os.Handler;
import java.io.File;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/** Watch the directories in the current inventory only while this screen is visible. */
final class StorageFeed {
    private final Context context;
    private final LibraryUi ui;
    private final Executor io;
    private final Handler main;
    private final Map<File,FileObserver> watches=new HashMap<>();
    private final AtomicBoolean eventQueued=new AtomicBoolean();
    private static final int EVENTS=FileObserver.CREATE | FileObserver.DELETE | FileObserver.MOVED_FROM |
            FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.DELETE_SELF | FileObserver.MOVE_SELF;
    private volatile boolean visible;
    private volatile int generation;
    private boolean reading, dirty, editing;
    private final Runnable changed=()->{eventQueued.set(false); request();};

    StorageFeed(Context context,LibraryUi ui,Executor io,Handler main){
        this.context=context;this.ui=ui;this.io=io;this.main=main;
    }
    void visible(boolean show){
        if(visible==show)return;
        visible=show;generation++;
        if(show){
            request();
        }else{
            io.execute(()->prune(Collections.emptySet()));
            main.removeCallbacks(changed);eventQueued.set(false);dirty=false;
        }
    }
    void beginEdit(){editing=true;generation++;}
    void endEdit(){editing=false;request();}
    void installed(AppStorage.Usage snapshot,String message){
        // The mutation and this snapshot ran together on the library IO executor.
        editing=false;
        ui.showStorage(snapshot,message);
        if(dirty)request();
    }
    private void signal(){
        if(visible && eventQueued.compareAndSet(false,true)) main.postDelayed(changed,250);
    }
    @SuppressWarnings("deprecation") // The File constructor requires API 29; NEC Mobile supports 26.
    private void watch(File dir){
        if(watches.containsKey(dir))return;
        FileObserver observer=new FileObserver(dir.getAbsolutePath(),EVENTS){
            @Override public void onEvent(int event,String name){
                // Reading the game index takes a write-capable lock even for a read.
                if((event & EVENTS)!=0 && !"games.lock".equals(name))signal();
            }
        };
        observer.startWatching();watches.put(dir,observer);
    }
    private void prune(Set<File> directories){
        Iterator<Map.Entry<File,FileObserver>> it=watches.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<File,FileObserver> item=it.next();
            if(!directories.contains(item.getKey())){item.getValue().stopWatching();it.remove();}
        }
    }
    // Called on the single IO executor. Subscribe before enumerating each directory.
    AppStorage.Usage snapshot() throws Exception {
        int ticket=generation;
        AppStorage.Usage result=AppStorage.inspect(context,dir->{if(visible && generation==ticket)watch(dir);});
        if(visible && generation==ticket)prune(result.directories);
        return result;
    }
    void request(){
        if(!visible)return;
        if(reading||editing){dirty=true;return;}
        reading=true;dirty=false;int ticket=generation;
        io.execute(()->{
            try{
                AppStorage.Usage snapshot=snapshot();
                main.post(()->finish(ticket,snapshot,null));
            }catch(Exception failure){main.post(()->finish(ticket,null,failure));}
        });
    }
    private void finish(int ticket,AppStorage.Usage snapshot,Exception failure){
        reading=false;
        if(visible && ticket==generation && !editing){
            if(failure!=null)ui.storageError(failure.getLocalizedMessage());
            else ui.showStorage(snapshot,null);
        }
        if(dirty && !editing)request();
    }
}
