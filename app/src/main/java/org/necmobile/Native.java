package org.necmobile;

import android.view.Surface;

final class Native {
    static { System.loadLibrary("nec_host"); }
    static native void bindAssets(android.content.res.AssetManager assets);
    static native long pack(java.io.InputStream input, String output, long limit, int level, boolean share) throws java.io.IOException;
    static native long mediaOpen(String path) throws java.io.IOException;
    static native int mediaRead(long handle, byte[] data, int offset, int count) throws java.io.IOException;
    static native long mediaSeek(long handle, long offset, int whence) throws java.io.IOException;
    static native void mediaClose(long handle);
    static native long mediaSize(String path) throws java.io.IOException;
    static native boolean start(int platform, String directory, String disk, String secondDisk, int mode, int firstIndex, int secondIndex, boolean mouseEnabled);
    static native void surface(Surface surface);
    static native void key(int code, boolean down);
    static native void mouse(int dx, int dy, int buttons);
    static native void pause(boolean paused);
    static native void flush();
    static native void audioChanged();
    static native boolean checkSoundFont(String path);
    static native String state(String folder, boolean load);
    static native String checkpoint(String folder);
    static native void speed(int percent);
    static native void crt(int mode);
    static native byte[] debug(int action, int address, int bank);
    // Keep the existing instrumentation's DOS-only view.
    static byte[] dosAccess(){
        byte[] bytes=debug(0,0,-1);
        if(bytes!=null)for(int i=bytes.length-1;i>=0;i--)if(bytes[i]=='\f')
            return java.util.Arrays.copyOfRange(bytes,i+1,bytes.length);
        return new byte[0];
    }
    static native int cdInfo(String cue);
    private static native int[] framePixels();
    static android.graphics.Bitmap frameBitmap(){
        int[] pixels=framePixels();
        return pixels==null ? null : android.graphics.Bitmap.createBitmap(pixels,2,pixels[0],pixels[0],pixels[1],android.graphics.Bitmap.Config.ARGB_8888);
    }
    static native byte[][] snapshotInfo(String folder, String owner, int platform);
    static native boolean hostSetting(String key);
    static native String memory(int action, long[] arguments);
    static native void memorySearch(boolean cancel);
    static native void reset();
    static native void releaseKeys();
    static native String disk(int drive);
    static native int diskIndex(int drive);
    static native void mount(int drive, String path, int index);
    static native String mountResult(int drive, String path, int index);
    static native String status();
    static native String takeStartupWarning();
    static native int startState();
    static native boolean mouseActivity();
    static native String startError();
    static native String machineInfo();
    static native String audioInfo();
    static native int audioDevice();
    static native int videoGeometry();
    static native String hdiInfo(String path) throws java.io.IOException;
    static native String inspectDisk(String path);
    static native String extractDosDisk(String path, String directory) throws java.io.IOException;
    static native void prepareFloppy(String template, String output, byte[] autoexec, byte[] config,
                                     String[] driverFiles, byte[][] driverNames, byte[] label) throws java.io.IOException;
    static native byte[] dosAutoexec(String path) throws java.io.IOException;
    static native void updateInstalledStartup(String disk, byte[] previous, byte[] replacement) throws java.io.IOException;
    static native void buildDosDisk(String template, String output, String[] hostFiles, byte[][] dosNames,
                                    byte[] startup, byte[] autoexec, boolean root, boolean auxiliary) throws java.io.IOException;
    static native void stop();
}
