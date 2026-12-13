package org.necmobile;

import android.view.*;

/** Pinch and pan in parent coordinates. A stationary two-finger tap remains a right click. */
final class ScreenZoom {
    private final View surface;
    private float startDistance,lastDistance,lastX,lastY;
    private boolean zooming;
    ScreenZoom(View view){surface=view;}
    void reset(){
        surface.setScaleX(1);surface.setScaleY(1);
        surface.setTranslationX(0);surface.setTranslationY(0);
        zooming=false;
    }
    private float bounded(float x,float range){return Math.max(-range,Math.min(range,x));}
    boolean touch(MotionEvent e,Runnable cancel){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN)zooming=false;
        if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_UP){
            boolean consume=zooming;zooming=false;return consume;
        }
        if(e.getPointerCount()==2 && action!=MotionEvent.ACTION_POINTER_UP){
            float dist=(float)Math.hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1));
            float x=(e.getX(0)+e.getX(1))/2-surface.getLeft()-surface.getWidth()/2f;
            float y=(e.getY(0)+e.getY(1))/2-surface.getTop()-surface.getHeight()/2f;
            if(action==MotionEvent.ACTION_POINTER_DOWN){
                startDistance=lastDistance=dist; lastX=x; lastY=y;
            }else if(action==MotionEvent.ACTION_MOVE){
                if(!zooming && (Math.abs(dist-startDistance)>18 ||
                    (surface.getScaleX()>1 && Math.hypot(x-lastX,y-lastY)>20))){
                    cancel.run();zooming=true;
                }
                if(zooming){
                    float scale=surface.getScaleX();
                    float next=Math.min(4,Math.max(1,scale*dist/Math.max(1,lastDistance)));
                    float tx=x+(surface.getTranslationX()-lastX)*next/scale;
                    float ty=y+(surface.getTranslationY()-lastY)*next/scale;
                    surface.setScaleX(next);surface.setScaleY(next);
                    surface.setTranslationX(bounded(tx,(next-1)*surface.getWidth()/2));
                    surface.setTranslationY(bounded(ty,(next-1)*surface.getHeight()/2));
                    lastX=x; lastY=y; lastDistance=dist;
                }
            }
        }
        return zooming;
    }
}
