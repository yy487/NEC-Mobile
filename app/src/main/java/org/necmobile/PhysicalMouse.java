package org.necmobile;

import android.graphics.Rect;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/** Android 8+ pointer capture. Touch gestures keep their independent button state. */
final class PhysicalMouse {
    interface Sink { void send(int dx,int dy); }
    private final View surface;
    private final BooleanSupplier allowed;
    private final IntSupplier speed;
    private final Sink sink;
    private final Rect bounds=new Rect();
    private final Runnable timeout=this::unavailable;
    private boolean requested, fallback, shortcut;
    private int ignored, buttons;
    private float remainderX,remainderY;

    PhysicalMouse(View surface,BooleanSupplier allowed,IntSupplier speed,Sink sink){
        this.surface=surface;
        this.allowed=allowed;
        this.speed=speed;
        this.sink=sink;
        surface.setOnCapturedPointerListener((view,event)->captured(event));
    }
    static float sensitivity(int speed){return speed==0 ? .6f : speed==2 ? 1.6f : 1f;}
    int buttons(){return buttons;}

    // Only the game rectangle can acquire the pointer. Consume the whole
    // initiating click, including an up arriving before the capture callback.
    boolean pointer(MotionEvent e){
        if(fallback || !e.isFromSource(InputDevice.SOURCE_MOUSE))return false;
        int action=e.getActionMasked();
        if(requested){
            if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_BUTTON_RELEASE)
                ignored&=e.getButtonState();
        }else if(action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_BUTTON_PRESS){
            surface.getHitRect(bounds);
            if(bounds.contains((int)e.getX(),(int)e.getY()) && allowed.getAsBoolean() &&
                    (e.getButtonState()&MotionEvent.BUTTON_TERTIARY)==0) request(e.getButtonState());
        }
        return true;
    }
    private void request(int held){
        if(!surface.hasWindowFocus() || !surface.requestFocus())return;
        fallback=false;
        requested=true;
        ignored=held;
        surface.requestPointerCapture();
        surface.postDelayed(timeout,1000);
    }
    private void unavailable(){
        if(requested && !surface.hasPointerCapture()){
            release();
            fallback=true;
            Toast.makeText(surface.getContext(),"系统未允许捕获，仍可按住拖动或使用触控板",Toast.LENGTH_SHORT).show();
        }
    }
    void captureChanged(boolean captured){
        surface.removeCallbacks(timeout);
        if(!captured) clear();
        else if(!requested || !allowed.getAsBoolean()) release();
        else Toast.makeText(surface.getContext(),"已捕获鼠标 · 中键、返回或 Ctrl+H 释放",Toast.LENGTH_SHORT).show();
    }
    private void clear(){
        requested=false;
        ignored=0;
        remainderX=remainderY=0;
        if(buttons!=0){buttons=0;sink.send(0,0);}
    }
    boolean release(){
        if(!requested && !surface.hasPointerCapture())return false;
        surface.removeCallbacks(timeout);
        clear();
        surface.releasePointerCapture();
        return true;
    }
    boolean key(KeyEvent event){
        if(event.getKeyCode()!=KeyEvent.KEYCODE_H)return false;
        if(event.getAction()==KeyEvent.ACTION_UP && shortcut){shortcut=false;return true;}
        if(event.getAction()!=KeyEvent.ACTION_DOWN || !event.isCtrlPressed() || !allowed.getAsBoolean())return false;
        shortcut=true;
        if(event.getRepeatCount()==0 && !release())request(0);
        return true;
    }
    private boolean captured(MotionEvent e){
        int action=e.getActionMasked();
        int held=e.getButtonState();
        if(!requested || !allowed.getAsBoolean() || action==MotionEvent.ACTION_CANCEL ||
                (held&MotionEvent.BUTTON_TERTIARY)!=0){release();return true;}
        ignored&=held;
        int mask=held&~ignored&(MotionEvent.BUTTON_PRIMARY|MotionEvent.BUTTON_SECONDARY);
        int dx=0,dy=0;
        if(action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_HOVER_MOVE){
            boolean relative=e.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE);
            int xAxis=relative ? MotionEvent.AXIS_X : MotionEvent.AXIS_RELATIVE_X;
            int yAxis=relative ? MotionEvent.AXIS_Y : MotionEvent.AXIS_RELATIVE_Y;
            float x=e.getAxisValue(xAxis),y=e.getAxisValue(yAxis);
            for(int i=0;i<e.getHistorySize();i++){
                x+=e.getHistoricalAxisValue(xAxis,i);
                y+=e.getHistoricalAxisValue(yAxis,i);
            }
            float rate=sensitivity(speed.getAsInt());
            remainderX+=x*rate*640f/Math.max(1,surface.getWidth()*surface.getScaleX());
            remainderY+=y*rate*400f/Math.max(1,surface.getHeight()*surface.getScaleY());
            dx=(int)remainderX; dy=(int)remainderY;
            remainderX-=dx; remainderY-=dy;
        }
        if(dx!=0 || dy!=0 || buttons!=mask){
            buttons=mask;
            sink.send(dx,dy);
        }
        return true;
    }
}
