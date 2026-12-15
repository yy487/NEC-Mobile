package org.necmobile;

import java.io.*;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.Locale;

/** One immutable installation decision. Only source media are fingerprinted, never a writable result. */
final class HdiBuildPlan {
    static final int VERSION=3;
    final String entry, root;
    final boolean auxiliary, extendOnly;

    HdiBuildPlan(String entry,String root,boolean auxiliary,boolean extendOnly) {
        this.entry=entry; this.root=root; this.auxiliary=auxiliary; this.extendOnly=extendOnly;
    }
    String describe() {
        return (extendOnly ? "现有系统副本" : root==null ? "游戏目录 · "+entry : "原配置 · "+entry)
                +(auxiliary ? " · 可读 B 盘" : "");
    }
    String destination(String path) throws IOException {
        if (root!=null && !root.isEmpty()) {
            if (path.equalsIgnoreCase(root.substring(0,root.length()-1)))return "";
            if (!path.regionMatches(true,0,root,0,root.length()))throw new IOException("根目录布局不能丢弃其他文件 · "+path);
            path=path.substring(root.length());
        }
        for(String part:path.split("/",-1))DosLibrary.component(part);
        if(root!=null && path.matches("(?i)(COMMAND\\.COM|KERNEL\\.SYS|IO\\.SYS|MSDOS\\.SYS|FDCONFIG\\.SYS)"))
            throw new IOException("与 DOS 系统文件冲突 · "+path);
        return path;
    }
    String signature(Collection<Library.Disk> sources) throws Exception {
        StringBuilder value=new StringBuilder(entry).append("\nv3/freedos-v2/").append(root==null?"subdir":"root/"+root)
                .append('/').append(auxiliary).append('/').append(extendOnly);
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        byte[] buffer=new byte[65536];
        for(Library.Disk disk:sources){
            try(InputStream input=new MediaInput(disk.file)){
                int count;
                while((count=input.read(buffer))!=-1)sha.update(buffer,0,count);
            }
            value.append('\n').append(disk.file.getName()).append(' ');
            for(byte b:sha.digest())value.append(String.format(Locale.ROOT,"%02x",b & 255));
        }
        return value.toString();
    }
    void checkSpace(File directory,Collection<Library.Disk> sources,long templateSize) throws IOException {
        long needed=templateSize+(auxiliary ? 1253376 : 0);
        if(!extendOnly)for(Library.Disk source:sources)needed+=MediaInput.size(source.file);
        if(directory.getUsableSpace()<needed)throw new IOException("存储空间不足，请为暂存文件和游戏硬盘腾出空间");
    }
}
