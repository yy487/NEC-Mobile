package org.necmobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/** Slot order starts at twelve o'clock and runs clockwise, including empty positions. */
final class ToolRing {
    static final String[] DEFAULT={"k13","k27","k32","save","load","keyboard","input","menu"};
    private static final String[] POSITIONS={"上","右上","右","右下","下","左下","左","左上"};
    static final class Binding{
        final String id,label,group;
        final int key;
        Binding(String id,String label,String group,int key){this.id=id;this.label=label;this.group=group;this.key=key;}
        boolean supports(int platform){return !(platform==88 && key>=287 && key<=291);}
    }
    private static final Map<String,Binding> all=new LinkedHashMap<>();
    static {
        for(String[] action:new String[][]{{"save","快存"},{"load","快读"},{"disks","换盘"},{"driveA","软驱 A"},{"driveB","软驱 B"},
                {"states","存读档"},{"keyboard","键盘"},{"input","切换操作"},{"pause","暂停/继续"},{"menu","菜单"},
                {"speed","变速"},{"shot","截图"},{"rewind","倒带"},{"undo","撤销读档"},{"previous","上张盘"},{"user","用户盘"}})
            all.put(action[0],new Binding(action[0],action[1],"模拟器操作",-1));
        keys("常用键","Enter Esc 空格 Tab BS Stop Shift Ctrl Alt Kana",13,27,32,9,8,19,304,306,308,302);
        keys("方向与小键盘","↑ ↓ ← →",273,274,276,275);
        for(int i=0;i<=9;i++)addKey("方向与小键盘","小键盘"+i,256+i);
        for(int i=1;i<=10;i++)addKey("功能键","F"+i,281+i);
        for(char c='a';c<='z';c++)addKey("字母",String.valueOf(Character.toUpperCase(c)),c);
        for(char c:"0123456789@[]\\-^:;,./_".toCharArray())addKey("数字与符号",String.valueOf(c),c);
        all.put("empty",new Binding("empty","留空","",-1));
    }
    private static void keys(String group,String labels,int... codes){
        String[] names=labels.split(" ");for(int i=0;i<codes.length;i++)addKey(group,names[i],codes[i]);
    }
    private static void addKey(String group,String label,int code){String id="k"+code;all.put(id,new Binding(id,label,group,code));}
    static Binding binding(String id){return all.get(id);}
    private static File global(Context ctx){return new File(ctx.getFilesDir(),"tool-ring.txt");}
    private static File local(File game){return new File(game,"tool-ring.txt");}
    private static String[] read(File file){
        try{
            if(!file.isFile() || file.length()>512)return null;
            byte[] bytes=java.nio.file.Files.readAllBytes(file.toPath());
            String[] ids=new String(bytes,StandardCharsets.US_ASCII).split(",",-1);
            if(ids.length==8 && Arrays.stream(ids).allMatch(all::containsKey))return ids;
        }catch(IOException ignored){}
        return null;
    }
    static String[] layout(Context context,File game){
        String[] ids=game==null?null:read(local(game));
        if(ids==null)ids=read(global(context));
        return ids==null?DEFAULT.clone():ids;
    }
    static void edit(Activity activity,File game,int platform,Supplier<AlertDialog.Builder> dialogs,Runnable saved){
        new Editor(activity,game,platform,dialogs,saved).show();
    }
    private static final class Editor{
        final Activity activity;final File game;final int platform;
        final Supplier<AlertDialog.Builder> dialogs;final Runnable saved;
        final Button[] buttons=new Button[8];
        String[] draft;boolean inherit;TextView summary;
        Editor(Activity a,File g,int p,Supplier<AlertDialog.Builder> d,Runnable s){
            activity=a;game=g;platform=p;dialogs=d;saved=s;draft=layout(a,g);inherit=g!=null && read(local(g))==null;
        }
        void show(){
            AlertDialog.Builder parent=dialogs.get();Context style=parent.getContext();
            LinearLayout body=new LinearLayout(style);body.setOrientation(LinearLayout.VERTICAL);
            int pad=Ui.dp(activity,12);body.setPadding(pad,pad,pad,pad);
            summary=new TextView(style);body.addView(summary);
            int[][] grid={{7,0,1},{6,-1,2},{5,4,3}};
            for(int[] line:grid){
                LinearLayout row=new LinearLayout(style);body.addView(row);
                for(int i:line){
                    if(i<0){
                        TextView center=new TextView(style);center.setText("工具球");center.setGravity(Gravity.CENTER);
                        row.addView(center,new LinearLayout.LayoutParams(0,Ui.dp(activity,58),1));
                    }else{
                        Button b=new Button(style);buttons[i]=b;b.setAllCaps(false);b.setTextSize(12);b.setMinWidth(0);b.setPadding(0,0,0,0);
                        b.setOnClickListener(v->choose(i));row.addView(b,new LinearLayout.LayoutParams(0,Ui.dp(activity,58),1));
                    }
                }
            }
            Button reset=new Button(style);reset.setText(game==null?"恢复默认布局":"跟随全局布局");
            reset.setOnClickListener(v->{inherit=game!=null;draft=inherit?layout(activity,null):DEFAULT.clone();refresh();});body.addView(reset);
            refresh();
            ScrollView scroll=new ScrollView(style);scroll.addView(body);
            parent.setTitle(game==null?"自定义工具球 · 全局":"自定义工具球 · 本游戏")
                .setView(scroll).setNegativeButton("取消",null).setPositiveButton("保存",(d,w)->save()).show();
        }
        void refresh(){
            summary.setText((game==null?"所有游戏的默认布局。":inherit?"本游戏当前使用全局布局。":"本游戏使用独立布局。")+"点方位换键，选已有键可交换位置。");
            for(int i=0;i<8;i++)buttons[i].setText(POSITIONS[i]+"\n"+binding(draft[i]).label);
        }
        void put(int slot,String id){
            if(!id.equals("empty"))for(int i=0;i<8;i++)if(i!=slot&&draft[i].equals(id)){draft[i]=draft[slot];break;}
            draft[slot]=id;inherit=false;refresh();
        }
        void choose(int slot){
            String[] groups={"模拟器操作","常用键","方向与小键盘","功能键","字母","数字与符号","留空"};
            dialogs.get().setTitle(POSITIONS[slot]+" · 选择快捷项").setItems(groups,(d,n)->{
                if(n==groups.length-1){put(slot,"empty");return;}
                List<Binding> items=new ArrayList<>();
                for(Binding b:all.values())if(b.group.equals(groups[n]) && (game==null||b.supports(platform)))items.add(b);
                String[] labels=items.stream().map(b->b.label+(game==null&&!b.supports(88)?" · PC-98":"")).toArray(String[]::new);
                dialogs.get().setTitle(groups[n]).setItems(labels,(picker,index)->put(slot,items.get(index).id)).setNegativeButton("取消",null).show();
            }).setNegativeButton("取消",null).show();
        }
        void save(){
            File file=game==null?global(activity):local(game);
            try{
                if(inherit){
                    java.nio.file.Files.deleteIfExists(file.toPath());
                }else{
                    // Both Android processes can edit the global layout. Publish a complete file in one rename.
                    File temp=File.createTempFile("tool-ring-",".pending",file.getParentFile());
                    try{
                        try(FileOutputStream out=new FileOutputStream(temp)){
                            out.write(String.join(",",draft).getBytes(StandardCharsets.US_ASCII));out.getFD().sync();
                        }
                        android.system.Os.rename(temp.getAbsolutePath(),file.getAbsolutePath());
                    }catch(android.system.ErrnoException error){throw new IOException(error);}
                    finally{temp.delete();}
                }
                saved.run();
            }catch(IOException e){Toast.makeText(activity,"布局保存失败："+e.getMessage(),Toast.LENGTH_LONG).show();}
        }
    }
}
