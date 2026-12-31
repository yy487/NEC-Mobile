package org.necmobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.concurrent.Executor;

/** One observer per dialog. Only the emulation thread reads CPU, RAM or the CD. */
final class PlayerDebug {
    private final Activity owner;
    private final PlayerSession session;
    private final Runnable applyPause;
    private final Executor io;
    private final GameLibrary.Game game;
    private final int platform;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable tick=()->request(0);
    private AlertDialog dialog;
    private Button toggle,step;
    private TextView detail,hint;
    private EditText address;
    private LinearLayout input;
    private CheckBox errors;
    private Spinner page;
    private ScrollView scroll;
    private ImageView preview;
    private String[] pages={"","","",""};
    private boolean busy;
    private int bank=-1,location;

    PlayerDebug(Activity owner,int platform,GameLibrary.Game game,PlayerSession session,Executor io,Runnable applyPause){
        this.owner=owner;this.platform=platform;this.game=game;this.session=session;this.io=io;this.applyPause=applyPause;
    }
    private void button(LinearLayout row,View view){
        row.addView(view,new LinearLayout.LayoutParams(0,Ui.dp(owner,44),1));
    }
    void open(){
        if(session.busy())return;
        LinearLayout root=Ui.column(owner);
        int pad=Ui.dp(owner,12);
        root.setPadding(pad,pad,pad,pad);
        LinearLayout header=Ui.row(owner);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=new TextView(owner);
        title.setText("Debug");title.setTextSize(19);Ui.title(title);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        page=new Spinner(owner);
        String[] names=platform==98 ? new String[]{"机器与寄存器","内存 · 只读","会话事件","DOS 文件访问"} :
            new String[]{"机器与寄存器","内存 · 只读","会话事件"};
        page.setAdapter(new ArrayAdapter<>(owner,android.R.layout.simple_spinner_dropdown_item,names));
        header.addView(page);
        header.addView(Ui.button(owner,"关闭",()->dialog.dismiss()));
        root.addView(header);
        LinearLayout actions=Ui.row(owner);
        toggle=Ui.button(owner,"继续观察",()->{
            session.debugLive=!session.debugLive;
            preview.setImageDrawable(null);
            applyPause.run();
            render();
            request(0);
        });
        step=Ui.button(owner,"单帧",()->request(1));
        button(actions,toggle);button(actions,step);
        button(actions,Ui.button(owner,"刷新",()->request(0)));
        button(actions,Ui.button(owner,"复制报告",this::copy));
        root.addView(actions);
        input=Ui.row(owner);
        address=new EditText(owner);
        address.setSingleLine(true);address.setText("0000");address.setHint("十六进制地址");
        address.setTypeface(Typeface.MONOSPACE);
        input.addView(address,new LinearLayout.LayoutParams(0,-2,1));
        input.addView(Ui.button(owner,"查看",this::jump));
        root.addView(input);
        errors=new CheckBox(owner);errors.setText("只看 DOS 错误");
        errors.setOnCheckedChangeListener((v,on)->render());
        hint=new TextView(owner);hint.setTextSize(12);
        LinearLayout info=Ui.row(owner);info.setGravity(Gravity.CENTER_VERTICAL);
        info.addView(hint,new LinearLayout.LayoutParams(0,-2,1));
        info.addView(Ui.button(owner,"清空记录",()->request(2)));
        root.addView(info);
        scroll=new ScrollView(owner);
        LinearLayout body=Ui.column(owner);
        preview=new ImageView(owner);preview.setAdjustViewBounds(true);
        preview.setMaxHeight(Ui.dp(owner,160));preview.setVisibility(View.GONE);
        body.addView(preview,new LinearLayout.LayoutParams(-1,-2));
        body.addView(errors);
        detail=Ui.text(owner,"正在读取…",12,Ui.ACCENT);
        detail.setTypeface(Typeface.MONOSPACE);detail.setTextIsSelectable(true);
        detail.setPadding(pad,pad,pad,pad);detail.setBackground(Ui.background(Ui.BG,pad));
        body.addView(detail);
        TextView privacy=new TextView(owner);privacy.setTextSize(12);
        privacy.setText("仅本次会话保留。报告包含盘名和 DOS 路径，不含内存数据。");
        body.addView(privacy);
        scroll.addView(body);
        int height=owner.getResources().getDisplayMetrics().heightPixels;
        root.addView(scroll,new LinearLayout.LayoutParams(-1,Math.max(Ui.dp(owner,96),Math.min(height-Ui.dp(owner,218),Ui.dp(owner,470)))));
        page.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> v,View item,int i,long id){render();scroll.scrollTo(0,0);}
            public void onNothingSelected(AdapterView<?> v){}
        });
        dialog=new AlertDialog.Builder(owner).setView(root).create();
        dialog.setOnDismissListener(d->{
            main.removeCallbacks(tick);
            session.debugLive=false;
            session.openDialogs=Math.max(0,session.openDialogs-1);
            applyPause.run();
        });
        session.openDialogs++;applyPause.run();
        dialog.show();
        render();request(0);
    }
    private void jump(){
        String[] fields=address.getText().toString().trim().split(":",-1);
        try{
            if(!fields[fields.length-1].matches("[0-9a-fA-F]{1,8}") || fields.length>2 ||
                (fields.length==2 && !fields[0].matches("[0-9a-fA-F]{1,4}")))throw new NumberFormatException();
            bank=fields.length==2?Integer.parseInt(fields[0],16):-1;
            location=(int)Long.parseLong(fields[fields.length-1],16);
            request(0);
        }catch(NumberFormatException e){message("请填写十六进制地址，例如 0040 或 1:4000");}
    }
    private String drive(int n){
        String path=Native.disk(n);
        if(game==null || path.isEmpty())return "空";
        Library.Disk disk=game.disk(new java.io.File(path).getName());
        return disk==null?"已装入":disk.label(Native.diskIndex(n));
    }
    private String media(){
        int size=Native.videoGeometry();
        String result="\n\n画面 "+(size>>>16)+" × "+(size&65535)+"\n"+Native.audioInfo()+
            "\n软驱 A  "+drive(0)+"\n软驱 B  "+drive(1);
        if(game!=null && platform==98){
            CdRom cd=game.disc(owner.getIntent().getStringExtra("cd"));
            Library.Disk hard=game.disk(owner.getIntent().getStringExtra("bootHard"));
            result+="\n硬盘    "+(hard==null?"空":hard.name)+"\nCD-ROM  "+(cd==null?"空":cd.name);
        }
        return result;
    }
    private void request(int action){
        if(busy || !dialog.isShowing() || owner.isFinishing())return;
        main.removeCallbacks(tick);
        if(action==1){
            if(session.busy() || !session.appliedPause || !session.resumed || session.debugLive)return;
            session.revision++;session.everRunning=true;
        }
        busy=true;step.setEnabled(false);
        int at=location,region=bank;
        io.execute(()->{
            byte[] data=Native.debug(action,at,region);
            String[] views=data==null?null:new String(data,DosLibrary.OEM).split("\f",-1);
            android.graphics.Bitmap image=action==1?Native.frameBitmap():null;
            main.post(()->{
                busy=false;
                if(!dialog.isShowing() || owner.isFinishing() || owner.isDestroyed())return;
                if(views==null || views.length!=4){hint.setText("会话不可用，无法读取调试信息");return;}
                pages=views;
                pages[0]+=media();
                if(image!=null)preview.setImageBitmap(image);
                render();
                if(session.debugLive)main.postDelayed(tick,500);
            });
        });
    }
    private void render(){
        int index=Math.max(0,page.getSelectedItemPosition());
        String state=session.appliedPause?"已暂停":"实时 · 0.5 秒";
        toggle.setText(session.debugLive?"暂停观察":"继续观察");
        step.setEnabled(!session.debugLive && !busy);
        input.setVisibility(index==1?View.VISIBLE:View.GONE);
        errors.setVisibility(index==3?View.VISIBLE:View.GONE);
        preview.setVisibility(!session.debugLive && preview.getDrawable()!=null && index==0?View.VISIBLE:View.GONE);
        hint.setText(state+" · "+new String[]{"单帧会推进游戏","地址或 区域:地址，最多 128 字节","按帧号倒序，最多 96 条","实模式 / VM86，2 缺文件，3 缺路径，5 拒绝访问。空存档也可能返回 2"}[index]);
        String value=pages[index];
        if(index==3 && errors.isChecked()){
            StringBuilder lines=new StringBuilder();
            for(String line:value.split("\n"))if(line.contains("[DOS "))lines.append(line).append('\n');
            value=lines.toString();
        }
        if(index==3 && game!=null && !errors.isChecked())value+="\n"+game.diagnostic;
        detail.setText(value.trim().isEmpty()?"暂无记录":value.trim());
    }
    private void copy(){
        if(pages[0].isEmpty())return;
        ClipboardManager service=owner.getSystemService(ClipboardManager.class);
        if(service!=null){
            service.setPrimaryClip(ClipData.newPlainText("NEC Mobile Debug","NEC Mobile · Android\n"+
                pages[0]+"\n\n"+pages[2]+"\n"+pages[3]));
            message("已复制调试报告");
        }
    }
    private void message(String text){Toast.makeText(owner,text,Toast.LENGTH_SHORT).show();}
}
