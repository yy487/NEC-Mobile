package org.necmobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import java.util.function.IntConsumer;

/** Keep the paused surface visible at its normal brightness during comparison. */
final class CrtPicker {
    private static final String[] modes = {"原画", "柔和", "经典"};

    static int valid(int mode) { return mode>=0 && mode<modes.length ? mode : 0; }
    static String label(int mode) { return modes[valid(mode)]; }

    static void show(Activity activity, AlertDialog.Builder builder, int current, IntConsumer select) {
        LinearLayout row=Ui.row(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int gap=Ui.dp(activity,6);
        row.setPadding(gap*2,gap,gap,gap);
        row.setBackgroundColor(Ui.BG);
        row.addView(Ui.text(activity,"CRT  ",14,Color.WHITE));
        Button[] choices=new Button[modes.length];
        for(int i=0;i<modes.length;i++){
            int mode=i;
            Button choice=Ui.button(activity,modes[i],()->{
                highlight(activity,choices,mode);
                select.accept(mode);
            });
            choice.setPadding(0,0,0,0);
            choices[i]=choice;
            row.addView(choice,new LinearLayout.LayoutParams(0,Ui.dp(activity,46),1));
        }
        highlight(activity,choices,current);
        Button done=Ui.button(activity,"完成",()->{});
        done.setPadding(gap,0,gap,0);
        row.addView(done,new LinearLayout.LayoutParams(0,Ui.dp(activity,46),1));
        AlertDialog dialog=builder.setView(row).show();
        done.setOnClickListener(v->dialog.dismiss());
        Window window=dialog.getWindow();
        window.setGravity(Gravity.BOTTOM);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

    private static void highlight(Activity activity,Button[] choices,int selected) {
        for(int i=0;i<choices.length;i++){
            boolean active=i==selected;
            choices[i].setSelected(active);
            choices[i].setTextColor(active ? Ui.BG : Color.WHITE);
            choices[i].setBackground(Ui.background(active ? Ui.ACCENT : Ui.CARD,Ui.dp(activity,10)));
        }
    }
}
