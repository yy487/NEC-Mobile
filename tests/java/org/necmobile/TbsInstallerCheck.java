package org.necmobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Supply a folder of TBS01..10.INS from fivec_new and the existing Rust unpacker's result. */
public final class TbsInstallerCheck {
    private static void check(boolean ok,String label) {
        if(!ok)throw new AssertionError(label);
    }
    private static void reject(File stage,Map<String,File> sources)throws Exception{
        try{
            new TbsInstaller(stage).expand(sources);
            throw new AssertionError("accepted malformed package");
        }catch(IOException expected){/* expected */}
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=2)throw new IllegalArgumentException("INS and oracle folders required");
        Path root=Files.createTempDirectory("nec-ttb-");
        try{
            Map<String,File> packages=new LinkedHashMap<>();
            Map<String,Path> reference=new TreeMap<>();
            for(int i=1;i<=10;i++){
                String archive=TbsInstaller.name(i);
                packages.put(archive,Path.of(args[0],archive).toFile());
                Path source=Path.of(args[1],archive.substring(0,5));
                try(var walk=Files.walk(source)){
                    walk.filter(Files::isRegularFile).forEach(file->
                        reference.put(source.relativize(file).toString().replace('\\','/'),file));
                }
            }
            Map<String,File> actual=new TbsInstaller(root.toFile()).expand(packages);
            int placeholders=0;
            MessageDigest tree=MessageDigest.getInstance("SHA-256");
            for(var item:reference.entrySet()){
                String name=item.getKey();
                byte[] data=Files.readAllBytes(actual.get("TBS/"+name).toPath());
                check(Arrays.equals(data,Files.readAllBytes(item.getValue())),name);
                tree.update(name.getBytes(StandardCharsets.US_ASCII));
                tree.update((byte)0);
                tree.update(MessageDigest.getInstance("SHA-256").digest(data));
                boolean blank=data.length>0;
                for(byte b:data) if(b!=-1){blank=false;break;}
                if(blank)placeholders++;
            }
            check(actual.values().stream().filter(File::isFile).count()==reference.size()+2,"unexpected files");
            check(reference.size()==314 && placeholders==23,"expected save placeholders");
            System.out.println("PASS "+reference.size()+" files against Rust, "+placeholders+" FF slots, tree "+HexFormat.of().formatHex(tree.digest()));
            packages.remove("TBS01.INS");reject(root.toFile(),packages);
            byte[] one=Files.readAllBytes(Path.of(args[0],"TBS01.INS"));
            Path bad=root.resolve("test.ins");
            packages.put("TBS01.INS",bad.toFile());
            Files.write(bad,Arrays.copyOf(one,one.length-1));reject(root.toFile(),packages);
            one[0]='/'; Files.write(bad,one);reject(root.toFile(),packages);
            one[0]='B';one[20]=127;Files.write(bad,one);reject(root.toFile(),packages);
            System.out.println("PASS missing, truncated, invalid filename, oversized INS");
        }finally{
            try(var files=Files.list(root)){
                for(Path file:files.toList())Files.delete(file);
            }
            Files.delete(root);
        }
    }
}
