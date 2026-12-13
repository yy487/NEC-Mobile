package org.necmobile;

import android.graphics.Bitmap;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/** Run after the regular CoreFeatureCheck on a disposable game directory. */
final class HistoryCheck {
    private static void check(boolean ok, String detail) throws IOException {
        if (!ok) throw new IOException("History: "+detail);
    }
    static String run(StateSlots slots) throws Exception {
        for (int id=StateSlots.BEFORE_RESTART+1;id<=StateSlots.LAST_SLOT;id++)
            check(slots.folder(id)==null,"use a fresh disposable directory without existing history");
        File first=slots.folder(1);
        check(first!=null,"missing fixture");
        Bitmap thumbnail=slots.thumbnail(1);
        check(thumbnail!=null && thumbnail.getWidth()<=320 && thumbnail.getHeight()<=240,"slot thumbnail");
        thumbnail.recycle();
        for (int n=0;n<4;n++) slots.loadWithUndo(1);
        int[] undo=slots.history(false);
        check(undo.length==3,"undo depth");
        File oldest=slots.folder(undo[2]);
        try (RandomAccessFile broken=new RandomAccessFile(new File(slots.folder(2),"machine.bin.gz"),"rw")) {
            broken.setLength(12);
        }
        boolean rejected=false;
        try { slots.loadWithUndo(2); } catch (IOException error) { rejected=true; }
        check(rejected && Arrays.equals(undo,slots.history(false)) &&
                oldest.equals(slots.folder(undo[2])),"failed load evicted valid history");
        for (int n=0;n<undo.length;n++) {
            check(slots.history(false)[0]==undo[n],"unexpected undo order");
            slots.loadWithUndo(undo[n]);
        }
        check(slots.history(false).length==0,"undo points were not consumed");
        Native.pause(false);
        try {
            for (int n=0;n<7;n++) slots.checkpoint();
        } finally { Native.pause(true); }
        int[] rewind=slots.history(true);
        check(rewind.length==6,"rewind depth");
        slots.loadWithUndo(rewind[2]);
        check(Arrays.equals(slots.history(true),Arrays.copyOfRange(rewind,3,6)),"rewind branch");
        check(slots.history(false).length==1,"rewind was not undoable");
        slots.loadWithUndo(slots.history(false)[0]);
        check(slots.folder(1).equals(first) && slots.unused().isEmpty(),"manual slot or orphan folders");
        for (int id:slots.history(true)) slots.remove(id);
        return "PASS thumbnail, three undo points, failed-load rollback, six live checkpoints, rewind and undo\n";
    }
}
