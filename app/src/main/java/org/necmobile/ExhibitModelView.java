package org.necmobile;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.opengles.GL10;
import static android.opengl.GLES20.*;

/** The GL thread owns all scene and camera state. An idle exhibit draws no new frames. */
final class ExhibitModelView extends GLSurfaceView implements GLSurfaceView.Renderer {
    interface Listener { void changed(int part,String result); }
    private final Listener picked;
    private final float slop;
    private float lastX,lastY,travel,span,focusX,focusY,panX,panY;
    private boolean pinched;
    private int platform=98, selected, width=1,height=1, program, geometry,atlas,wallpaper;
    private int pos,normal,color,part,uv,material,matrix,focus,eyeUniform;
    private boolean completeSet=true,upload=true;
    private boolean power=true,signal=true,dim=false,textDirty=true;
    private String typed="";
    private int pressedKey=-1,textTexture,poseUniform,hingesUniform,keyUniform,screenUniform;
    private long pressedAt;
    private final Slide driveA=new Slide(),driveB=new Slide();
    private static final class Slide{
        float from,to;long start;
        float at(long now){float t=clamp((now-start)/430f,0,1);return from+(to-from)*t*t*(3-2*t);}
        void toggle(long now){from=at(now);to=to==0?1:0;start=now;}
        void reset(){from=to=0;start=0;}
    }
    private MuseumMesh mesh;
    private float yaw=.36f, pitch=.25f, zoom=1;
    private final float[] pv=new float[16], proj=new float[16], view=new float[16], inverse=new float[16];
    ExhibitModelView(Context context,Listener picked) {
        super(context);this.picked=picked;slop=ViewConfiguration.get(context).getScaledTouchSlop();
        setEGLContextClientVersion(2);
        setEGLConfigChooser((egl,display)->{
            EGLConfig[] match=new EGLConfig[1];int[] count=new int[1];
            for(int samples:new int[]{4,2,0}) for(int depth:new int[]{24,16}){
                int[] attributes={EGL10.EGL_RED_SIZE,8,EGL10.EGL_GREEN_SIZE,8,EGL10.EGL_BLUE_SIZE,8,
                        EGL10.EGL_DEPTH_SIZE,depth,EGL10.EGL_SURFACE_TYPE,EGL10.EGL_WINDOW_BIT,
                        0x3040,4,EGL10.EGL_SAMPLE_BUFFERS,samples==0?0:1,EGL10.EGL_SAMPLES,samples,EGL10.EGL_NONE};
                if(egl.eglChooseConfig(display,attributes,match,1,count) && count[0]>0)return match[0];
            }
            throw new IllegalStateException("设备没有可用的 OpenGL ES 2 窗口配置");
        });
        setPreserveEGLContextOnPause(true);setRenderer(this);setRenderMode(RENDERMODE_WHEN_DIRTY);
        setContentDescription("互动实机，单指旋转，双指缩放，点电源、软驱、屏幕或单个键帽操作");
    }
    void configure(int machine,int selectedPart,boolean showMonitor){
        queueEvent(()->{
            if(platform!=machine || completeSet!=showMonitor || mesh==null){
                if(platform!=machine){power=signal=true;dim=false;typed="";textDirty=true;pressedKey=-1;driveA.reset();driveB.reset();}
                platform=machine;completeSet=showMonitor;
                if(mesh!=null)mesh.lettering.recycle();
                mesh=new MuseumMesh(platform,completeSet);upload=true;resetCamera();
            }
            selected=selectedPart;
        });requestRender();
    }
    void home(){queueEvent(this::resetCamera);requestRender();}
    void facePart(int part){
        queueEvent(()->{yaw=part==MuseumMesh.DISPLAY?3.38f:.22f;pitch=part==MuseumMesh.KEYS?.66f:.22f;});requestRender();
    }
    private void resetCamera(){yaw=.36f;pitch=completeSet?.32f:.39f;zoom=1;panX=panY=0;}
    private static float clamp(float v,float min,float max){return Math.max(min,Math.min(max,v));}
    @Override public boolean performClick(){super.performClick();return true;}
    @Override public boolean onTouchEvent(MotionEvent e){
        float x=e.getX(),y=e.getY();
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:lastX=x;lastY=y;travel=0;pinched=false;getParent().requestDisallowInterceptTouchEvent(true);return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                pinched=true;pinch(e,true);return true;
            case MotionEvent.ACTION_MOVE:
                if(e.getPointerCount()>=2){pinched=true;pinch(e,false);return true;}
                float dx=x-lastX,dy=y-lastY;lastX=x;lastY=y;
                if(!pinched && e.getPointerCount()==1){
                    travel+=(float)Math.hypot(dx,dy);
                    if(travel>slop){queueEvent(()->{yaw-=dx*.008f;pitch=clamp(pitch+dy*.008f,.055f,1.32f);});requestRender();}
                }
                return true;
            case MotionEvent.ACTION_UP:
                getParent().requestDisallowInterceptTouchEvent(false);
                if(!pinched && travel<=slop){performClick();queueEvent(()->pick(x,y));}
                return true;
            case MotionEvent.ACTION_CANCEL:getParent().requestDisallowInterceptTouchEvent(false);return true;
            default:return true;
        }
    }
    private void pinch(MotionEvent e,boolean begin){
        float dx=e.getX(1)-e.getX(0),dy=e.getY(1)-e.getY(0);
        float distance=(float)Math.hypot(dx,dy);
        float x=(e.getX(0)+e.getX(1))/Math.max(1,getWidth())-1;
        float y=1-(e.getY(0)+e.getY(1))/Math.max(1,getHeight());
        if(!begin && distance>1 && span>1){
            float factor=distance/span,oldX=focusX,oldY=focusY;
            queueEvent(()->{
                float next=clamp(zoom*factor,.65f,3.6f),ratio=next/zoom;
                panX=clamp(x-(oldX-panX)*ratio,-next,next);panY=clamp(y-(oldY-panY)*ratio,-next,next);zoom=next;
            });requestRender();
        }
        span=distance;focusX=x;focusY=y;
    }
    @Override public void onSurfaceCreated(GL10 unused,EGLConfig config){
        String vs=shaderSource(R.raw.exhibit_vertex),fs=shaderSource(R.raw.exhibit_fragment);
        program=glCreateProgram();int v=shader(GL_VERTEX_SHADER,vs),f=shader(GL_FRAGMENT_SHADER,fs);
        glAttachShader(program,v);glAttachShader(program,f);glLinkProgram(program);glDeleteShader(v);glDeleteShader(f);
        int[] status=new int[1];glGetProgramiv(program,GL_LINK_STATUS,status,0);
        if(status[0]==0)throw new IllegalStateException(glGetProgramInfoLog(program));
        pos=attribute("pos");normal=attribute("norm");color=attribute("col");uv=attribute("tex");part=attribute("part");material=attribute("mat");
        matrix=glGetUniformLocation(program,"pv");focus=glGetUniformLocation(program,"focus");eyeUniform=glGetUniformLocation(program,"eye");
        poseUniform=glGetUniformLocation(program,"pose");hingesUniform=glGetUniformLocation(program,"hinges");
        keyUniform=glGetUniformLocation(program,"keyPose");screenUniform=glGetUniformLocation(program,"screenMode");
        int[] names=new int[3];glGenTextures(3,names,0);atlas=names[0];wallpaper=names[1];textTexture=names[2];textDirty=true;
        glGenBuffers(1,names,0);geometry=names[0];
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inSampleSize=4;
        Bitmap photo=BitmapFactory.decodeResource(getResources(),R.drawable.desktop_coast,opts);
        texture(wallpaper,photo);photo.recycle();glUseProgram(program);
        glUniform1i(glGetUniformLocation(program,"letters"),0);glUniform1i(glGetUniformLocation(program,"scene"),1);
        glUniform1i(glGetUniformLocation(program,"consoleText"),2);
        glEnable(GL_DEPTH_TEST);glEnable(GL_BLEND);glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA);
        glClearColor(.085f,.119f,.144f,1);upload=true;
    }
    private int attribute(String name){return glGetAttribLocation(program,name);}
    private String shaderSource(int resource){
        try(java.io.BufferedReader input=new java.io.BufferedReader(new java.io.InputStreamReader(
                getResources().openRawResource(resource),java.nio.charset.StandardCharsets.UTF_8))){
            StringBuilder source=new StringBuilder();String line;
            while((line=input.readLine())!=null)source.append(line).append('\n');
            return source.toString();
        }catch(java.io.IOException error){throw new IllegalStateException("无法载入展厅着色器",error);}
    }
    private static int shader(int type,String src){
        int s=glCreateShader(type);glShaderSource(s,src);glCompileShader(s);int[] ok=new int[1];glGetShaderiv(s,GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0)throw new IllegalStateException(glGetShaderInfoLog(s));return s;
    }
    private static void texture(int name,Bitmap bmp){
        glBindTexture(GL_TEXTURE_2D,name);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GL_TEXTURE_2D,0,bmp,0);
        if(Integer.bitCount(bmp.getWidth())==1 && Integer.bitCount(bmp.getHeight())==1){
            glGenerateMipmap(GL_TEXTURE_2D);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR_MIPMAP_LINEAR);
        }
    }
    @Override public void onSurfaceChanged(GL10 unused,int w,int h){width=Math.max(1,w);height=Math.max(1,h);glViewport(0,0,width,height);}
    @Override public void onDrawFrame(GL10 unused){
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        if(mesh==null)return;
        float aspect=(float)width/height,distance=(completeSet?9.35f:7.65f)*Math.max(1,1/aspect);
        float y=completeSet?1.28f:.48f,z=completeSet?.62f:.12f,cp=(float)Math.cos(pitch);
        float ex=distance*(float)Math.sin(yaw)*cp,ey=y+distance*(float)Math.sin(pitch),ez=z+distance*(float)Math.cos(yaw)*cp;
        Matrix.perspectiveM(proj,0,29f,aspect,1.8f,48f);proj[0]*=zoom;proj[5]*=zoom;proj[8]=-panX;proj[9]=-panY;
        Matrix.setLookAtM(view,0,ex,ey,ez,0,y,z,0,1,0);
        Matrix.multiplyMM(pv,0,proj,0,view,0);Matrix.invertM(inverse,0,pv,0);
        glUseProgram(program);glUniformMatrix4fv(matrix,1,false,pv,0);glUniform1f(focus,selected);glUniform3f(eyeUniform,ex,ey,ez);
        long now=SystemClock.uptimeMillis();float da=driveA.at(now),db=driveB.at(now),drop=drop(now);
        glUniform4f(poseUniform,da,db,power?1:0,signal?1:0);glUniform4fv(hingesUniform,1,mesh.hinges,0);
        glUniform2f(keyUniform,pressedKey,drop);glUniform3f(screenUniform,dim?1:0,typed.isEmpty()?0:1,completeSet?1:0);
        glBindBuffer(GL_ARRAY_BUFFER,geometry);glActiveTexture(GL_TEXTURE0);
        if(upload){
            glBufferData(GL_ARRAY_BUFFER,mesh.vertices.capacity()*4,mesh.vertices,GL_STATIC_DRAW);
            texture(atlas,mesh.lettering);upload=false;
        }else glBindTexture(GL_TEXTURE_2D,atlas);
        glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,wallpaper);
        glActiveTexture(GL_TEXTURE2);if(textDirty){
            Bitmap line=Bitmap.createBitmap(512,64,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(line);
            Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);pen.setColor(-1);pen.setTypeface(Typeface.MONOSPACE);pen.setTextSize(26);
            canvas.drawText("> "+typed+"_",8,41,pen);texture(textTexture,line);line.recycle();textDirty=false;
        }else glBindTexture(GL_TEXTURE_2D,textTexture);
        attrib(pos,0,3);attrib(normal,3,3);attrib(color,6,3);attrib(part,9,1);attrib(uv,10,2);attrib(material,12,1);
        glDrawArrays(GL_TRIANGLES,0,mesh.vertices.capacity()/MuseumMesh.WORDS);
        if(da!=driveA.to || db!=driveB.to || (pressedKey>=0 && now-pressedAt<240))requestRender();
    }
    private static void attrib(int loc,int offset,int count){glEnableVertexAttribArray(loc);glVertexAttribPointer(loc,count,GL_FLOAT,false,MuseumMesh.WORDS*4,offset*4);}
    private void pick(float x,float y){
        float[] near=new float[4],far=new float[4],clip={2*x/width-1,1-2*y/height,-1,1};
        Matrix.multiplyMV(near,0,inverse,0,clip,0);clip[2]=1;Matrix.multiplyMV(far,0,inverse,0,clip,0);
        if(mesh==null||near[3]==0||far[3]==0)return;
        for(int i=0;i<3;i++){near[i]/=near[3];far[i]=far[i]/far[3]-near[i];}
        long now=SystemClock.uptimeMillis();
        int hit=mesh.pick(near,far,driveA.at(now),driveB.at(now),pressedKey,drop(now),power);
        if(hit!=0)interact(hit,now);
    }
    private float drop(long now){return pressedKey<0?0:.052f*clamp((240-(now-pressedAt))/110f,0,1);}
    private void interact(int hit,long now){
        int group;String result;
        switch(hit){
            case MuseumMesh.POWER:case MuseumMesh.POWER_LED:case MuseumMesh.ROCKER:
                group=MuseumMesh.POWER;power=!power;typed="";textDirty=true;
                result=power?"主机已开机，电源灯亮起":"主机已关机，电源灯熄灭";break;
            case MuseumMesh.A:case MuseumMesh.DISK_A:case MuseumMesh.LEVER_A:case MuseumMesh.LAMP_A:
            case MuseumMesh.B:case MuseumMesh.DISK_B:case MuseumMesh.LEVER_B:case MuseumMesh.LAMP_B:
                boolean first=hit==MuseumMesh.A||hit==MuseumMesh.DISK_A||hit==MuseumMesh.LEVER_A||hit==MuseumMesh.LAMP_A;
                group=first?MuseumMesh.A:MuseumMesh.B;Slide drive=first?driveA:driveB;drive.toggle(now);
                result="软驱 "+(first?"A":"B")+(drive.to==1?" 已弹出软盘，再点盘面可插回":" 已插入软盘，拨杆已扣合");break;
            case MuseumMesh.CRT:
                group=MuseumMesh.DISPLAY;dim=!dim;result=dim?"CRT 亮度已调低":"CRT 亮度已恢复";break;
            case MuseumMesh.DISPLAY:
                group=MuseumMesh.DISPLAY;signal=!signal;result=signal?"显示信号已接通":"显示信号已断开";break;
            default:
                group=MuseumMesh.KEYS;String legend=mesh.keyNames.get(hit);
                if(legend==null){result="请轻点一个键帽";break;}
                pressedKey=hit;pressedAt=now;result="按下 "+legend;
                if(power){
                    if("BS".equals(legend))typed=typed.isEmpty()?"":typed.substring(0,typed.length()-1);
                    else if("RET".equals(legend)||"ESC".equals(legend))typed="";
                    else typed+=legend.length()==1?legend:"SPACE".equals(legend)?" ":"["+legend+"]";
                    if(typed.length()>26)typed=typed.substring(typed.length()-26);textDirty=true;
                }else result+=" · 主机已关机";
        }
        selected=group;requestRender();
        final String message=result;
        post(()->{performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);picked.changed(group,message);});
    }
}
