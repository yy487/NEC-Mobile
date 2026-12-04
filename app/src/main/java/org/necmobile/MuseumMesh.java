package org.necmobile;

import android.graphics.*;
import java.nio.*;
import java.util.*;

/** Dimensioned, offline exhibit geometry; front is +Z and the tabletop is Y=0. */
final class MuseumMesh {
    static final int WORDS=13, POWER=1, A=2, B=3, DISPLAY=4, KEYS=5;
    static final int ROCKER=11, DISK_A=12, DISK_B=13, LEVER_A=22, LEVER_B=23,
            LAMP_A=32, LAMP_B=33, POWER_LED=41, CRT=44, KEY_START=100;
    final float[] hinges=new float[4];
    final Map<Integer,String> keyNames=new HashMap<>();
    private static final int SHELL=0xd4cbb3, TOP=0xe1dac6, SHADE=0x9a9588, BLACK=0x353a3b,
            DARK=0x202a2c, METAL=0xa1aaa6, WHITE=0xece7d7, PRINT=0x344042;
    final FloatBuffer vertices;
    final Bitmap lettering;
    private float[] data=new float[65536];
    private int count;
    private final Map<String,Integer> words=new LinkedHashMap<>();
    private static final int ATLAS=1024, CELL_W=128, CELL_H=48;
    private static final int SOLID=0, INK=1, GLASS=2, TABLE=3;
    private final boolean sr;
    private static float[] v(float x,float y,float z){return new float[]{x,y,z};}

    MuseumMesh(int platform,boolean monitor){
        sr=platform==88;
        quad(v(-35,-.008f,35),v(35,-.008f,35),v(35,-.008f,-35),v(-35,-.008f,-35),0x334244,0,TABLE);
        cabinet();if(monitor){keyboard();monitor();}
        vertices=ByteBuffer.allocateDirect(count*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        vertices.put(data,0,count).position(0);data=null;
        lettering=makeAtlas();
    }
    private void vertex(float[] p,float[] n,int color,int id,float u,float v,int mat){
        if(count+WORDS>data.length)data=Arrays.copyOf(data,data.length*2);
        for(float f:p)data[count++]=f;
        for(float f:n)data[count++]=f;
        for(int shift=16;shift>=0;shift-=8)data[count++]=((color>>shift)&255)/255f;
        data[count++]=id;data[count++]=u;data[count++]=v;data[count++]=mat;
    }
    private static float[] normal(float[] a,float[] b,float[] c){
        float x=b[0]-a[0],y=b[1]-a[1],z=b[2]-a[2];
        float i=c[0]-a[0],j=c[1]-a[1],k=c[2]-a[2];
        float nx=y*k-z*j,ny=z*i-x*k,nz=x*j-y*i;
        float length=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
        return length>0?v(nx/length,ny/length,nz/length):v(0,1,0);
    }
    private void tri(float[] a,float[] b,float[] c,int color,int id){
        float[] n=normal(a,b,c);vertex(a,n,color,id,0,0,SOLID);vertex(b,n,color,id,0,0,SOLID);vertex(c,n,color,id,0,0,SOLID);
    }
    private void quad(float[] a,float[] b,float[] c,float[] d,int color,int id,int mat){
        uvQuad(a,b,c,d,color,id,mat,0,0,1,1);
    }
    private void uvQuad(float[] a,float[] b,float[] c,float[] d,int color,int id,int mat,float u0,float v0,float u1,float v1){
        float[] n=normal(a,b,c);
        vertex(a,n,color,id,u0,v1,mat);vertex(b,n,color,id,u1,v1,mat);vertex(c,n,color,id,u1,v0,mat);
        vertex(a,n,color,id,u0,v1,mat);vertex(c,n,color,id,u1,v0,mat);vertex(d,n,color,id,u0,v0,mat);
    }
    private static float[][] ring(float x,float y,float z,float w,float d,float r){
        float l=x-w/2,h=x+w/2,f=z+d/2,b=z-d/2;
        return new float[][]{v(l+r,y,f),v(h-r,y,f),v(h,y,f-r),v(h,y,b+r),
                v(h-r,y,b),v(l+r,y,b),v(l,y,b+r),v(l,y,f-r)};
    }
    private void sides(float[][] low,float[][] high,int color,int id){
        for(int i=0;i<8;i++){int j=(i+1)%8;quad(low[i],low[j],high[j],high[i],color,id,SOLID);}
    }
    private void shape(float x,float y,float z,float w,float h,float d,float bevel,float taper,int color,int id){
        float r=Math.min(bevel,Math.min(w,Math.min(h,d))*.28f);
        float[][] bottom=ring(x,y-h/2,z,w-2*r,d-2*r,r*.55f);
        float[][] low=ring(x,y-h/2+r,z,w,d,r*1.5f);
        float[][] high=ring(x,y+h/2-r,z,w-taper,d-taper,r*1.5f);
        float[][] top=ring(x,y+h/2,z,w-taper-2*r,d-taper-2*r,r*.55f);
        sides(bottom,low,color,id);sides(low,high,color,id);sides(high,top,color,id);
        for(int i=1;i<7;i++){tri(top[0],top[i],top[i+1],color,id);tri(bottom[0],bottom[i+1],bottom[i],color,id);}
    }
    private void box(float x,float y,float z,float w,float h,float d,int color,int id){
        shape(x,y,z,w,h,d,.012f,0,color,id);
    }
    private void rod(float[] a,float[] b,float radius,int color,int id,int segments){
        float[] dir=v(b[0]-a[0],b[1]-a[1],b[2]-a[2]);
        float[] mid=Math.abs(dir[1])>.9f*Math.sqrt(dir[0]*dir[0]+dir[1]*dir[1]+dir[2]*dir[2])?v(1,0,0):v(0,1,0);
        float[] zero=v(0,0,0),right=normal(zero,dir,mid),up=normal(zero,right,dir);
        float[] prevA=null,prevB=null;
        for(int i=0;i<=segments;i++){
            double angle=i*2*Math.PI/segments;float c=(float)Math.cos(angle)*radius,s=(float)Math.sin(angle)*radius;
            float[] na=new float[3],nb=new float[3];
            for(int j=0;j<3;j++){float offset=c*right[j]+s*up[j];na[j]=a[j]+offset;nb[j]=b[j]+offset;}
            if(i>0){quad(prevA,na,nb,prevB,color,id,SOLID);tri(b,prevB,nb,color,id);tri(a,na,prevA,color,id);}
            prevA=na;prevB=nb;
        }
    }
    private void text(String word,float[] a,float[] b,float[] c,float[] d,int color,int id){
        int index=words.computeIfAbsent(word,k->words.size());
        float u=(index%8)*CELL_W/(float)ATLAS,v=(index/8)*CELL_H/(float)ATLAS;
        uvQuad(a,b,c,d,color,id,INK,u,v,u+CELL_W/(float)ATLAS,v+CELL_H/(float)ATLAS);
    }
    private void faceText(String word,float x,float y,float z,float w,float h,int color,int id){
        text(word,v(x-w/2,y-h/2,z),v(x+w/2,y-h/2,z),v(x+w/2,y+h/2,z),v(x-w/2,y+h/2,z),color,id);
    }
    private void rearText(String word,float x,float y,float z,float w,float h){
        text(word,v(x+w/2,y-h/2,z),v(x-w/2,y-h/2,z),v(x-w/2,y+h/2,z),v(x+w/2,y+h/2,z),0xe9e4d4,0);
    }
    private void topText(String word,float x,float y,float z,float w,float d,int color,int id){
        text(word,v(x-w/2,y,z+d/2),v(x+w/2,y,z+d/2),v(x+w/2,y,z-d/2),v(x-w/2,y,z-d/2),color,id);
    }
    private Bitmap makeAtlas(){
        Bitmap bmp=Bitmap.createBitmap(ATLAS,ATLAS,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bmp);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
        p.setColor(android.graphics.Color.WHITE);p.setTextAlign(Paint.Align.CENTER);
        for(Map.Entry<String,Integer> entry:words.entrySet()){
            String word=entry.getKey();int i=entry.getValue();
            p.setTypeface(Typeface.create(word.length()>4?"sans-serif-condensed":"monospace",Typeface.BOLD));
            p.setTextSize(36);float measured=p.measureText(word);
            if(measured>119)p.setTextSize(36*119/measured);
            canvas.drawText(word,(i%8+.5f)*CELL_W,(i/8+.5f)*CELL_H-(p.ascent()+p.descent())/2,p);
        }
        return bmp;
    }
    private void cabinet(){
        final float f=1.28f;
        for(float x:new float[]{-1.30f,1.30f})for(float z:new float[]{-.94f,.94f})
            shape(x,.046f,z,.28f,.09f,.28f,.03f,0,BLACK,0);
        shape(0,.135f,0,3.35f,.18f,2.51f,.035f,0,BLACK,0);
        shape(0,.52f,0,3.45f,.84f,2.56f,.049f,0,sr?0xd5d2c1:SHELL,0);
        shape(0,.64f,0,3.46f,.52f,2.575f,.031f,0,sr?0xcccabb:SHELL,0);
        box(0,.924f,-.05f,3.38f,.08f,2.40f,TOP,0);
        for(int side:new int[]{-1,1}){
            for(int i=0;i<24;i++){
                float z=-1.00f+i*.050f;
                box(side*1.733f,.58f,z,.009f,.17f,.016f,0x72756c,0);
                box(side*1.733f,.35f,z,.009f,.13f,.016f,0x72756c,0);
            }
        }
        for(int i=0;i<22;i++)box(-1.34f+i*.064f,.967f,-.99f,.028f,.008f,.24f,0x929184,0);
        if(sr){
            // NEC USER'S GUIDE p.3: drive 1 is on the viewer's RIGHT of drive 2.
            drive(-.94f,.66f,1.27f,B,true); drive(.40f,.66f,1.27f,A,true);
            for(int i=0;i<5;i++)box(1.36f,.46f+i*.041f,f+.008f,.49f,.017f,.025f,0x82867a,0);
            faceText("NEC",1.36f,.79f,f+.026f,.42f,.083f,PRINT,0);
            faceText("PC-8801mkIISR",-.69f,.338f,f+.022f,1.06f,.11f,PRINT,0);
            box(-.05f,.206f,f+.008f,1.60f,.165f,.023f,0xb4b1a2,0);
            box(-.05f,.204f,f+.021f,1.55f,.135f,.013f,0xceccbb,0);
            power(1.31f,.277f);
            rod(v(-1.36f,.22f,f),v(-1.36f,.22f,f+.036f),.043f,BLACK,0,16);
            for(int i=0;i<3;i++)box(.85f+i*.11f,.34f,f+.022f,.058f,.026f,.016f,i==1?0x90d187:0x5a6659,i==1?POWER_LED:POWER);
        }else{
            drive(.99f,.71f,1.25f,A,false);drive(.99f,.405f,1.25f,B,false);
            faceText("NEC", -1.34f,.69f,f+.020f,.39f,.105f,PRINT,0);
            faceText("PC-9801VM",-.60f,.69f,f+.020f,1.02f,.135f,PRINT,0);
            faceText("PERSONAL COMPUTER",-.71f,.598f,f+.018f,.86f,.039f,PRINT,0);
            for(int i=0;i<8;i++)box(-.67f,.263f+i*.035f,f+.009f,1.82f,.018f,.028f,0x797b70,0);
            power(-1.44f,.178f);
            box(-1.175f,.199f,1.311f,.044f,.022f,.018f,0x8ed283,POWER_LED);
        }
        box(0,.51f,-1.29f,3.20f,.68f,.053f,0x71766f,0);
        for(int i=0;i<4;i++){
            box(-.86f,.33f+i*.120f,-1.327f,1.05f,.094f,.037f,0x9a9d90,0);
            rod(v(-1.30f,.33f+i*.120f,-1.346f),v(-1.30f,.33f+i*.120f,-1.36f),.019f,METAL,0,10);
        }
        socket(.28f,.44f,sr?"ANALOG RGB":"RGB OUT",DISPLAY);
        socket(.91f,.44f,"PRINTER",0);
        box(1.34f,.65f,-1.34f,.23f,.15f,.067f,BLACK,0);
        for(float x:new float[]{1.29f,1.39f})box(x,.65f,-1.38f,.026f,.083f,.014f,0x9a9f97,0);
        for(int i=0;i<6;i++)box(.45f+i*.109f,.738f,-1.323f,.063f,.11f,.023f,0x434d49,0);
    }
    private void power(float x,float y){
        box(x,y,1.31f,.21f,.14f,.055f,0x666c64,POWER);
        shape(x,y,1.35f,.157f,.10f,.058f,.018f,0,BLACK,ROCKER);
        faceText("I",x,y+.019f,1.381f,.038f,.045f,WHITE,ROCKER);
        faceText("POWER",x+.23f,y,1.298f,.21f,.063f,PRINT,POWER);
    }
    private void drive(float x,float y,float w,int tag,boolean graphite){
        final float z=1.28f;
        int plate=graphite?0x514e4e:0xbdb8a7;
        shape(x,y,z+.025f,w,.273f,.085f,.016f,0,BLACK,tag);
        shape(x,y,z+.066f,w-.032f,.244f,.059f,.016f,0,plate,tag);
        box(x,y-.005f,z+.102f,w*.87f,.048f,.027f,DARK,tag);
        box(x,y-.055f,z+.106f,w*.32f,.057f,.016f,0x615e55,tag);
        float leverX=x+(graphite?-.26f:.24f)*w;
        int index=tag==A?0:2,lever=tag==A?LEVER_A:LEVER_B,disk=tag==A?DISK_A:DISK_B;
        hinges[index]=leverX;hinges[index+1]=y+.064f;
        rod(v(leverX,y+.064f,z+.089f),v(leverX,y+.064f,z+.137f),.045f,BLACK,tag,18);
        shape(leverX+.080f,y+.064f,z+.141f,.209f,.051f,.056f,.011f,0,graphite?0xa8a59c:TOP,lever);
        box(x+(graphite?.32f:-.33f)*w,y+.062f,z+.109f,.055f,.020f,.018f,graphite?0xd05841:0xcf925b,tag==A?LAMP_A:LAMP_B);
        faceText(tag==A?"1":"2",x-w*.435f,y-.083f,z+.119f,.069f,.049f,graphite?WHITE:PRINT,tag);
        float dz=.82f;
        shape(x,y-.005f,dz,w*.80f,.027f,1.02f,.009f,0,0x29363c,disk);
        box(x,y+.011f,dz+.36f,w*.67f,.005f,.21f,tag==A?0xe1cc9f:0xb6c6cf,disk);
        topText(tag==A?"SYSTEM  01":"DATA  02",x,y+.016f,dz+.36f,w*.50f,.098f,PRINT,disk);
        rod(v(x,y+.010f,dz),v(x,y+.016f,dz),.117f,0xb6b8aa,disk,24);
        rod(v(x,y+.016f,dz),v(x,y+.019f,dz),.065f,0x444c4b,disk,16);
    }
    private void socket(float x,float y,String name,int id){
        shape(x,y,-1.342f,.40f,.144f,.055f,.01f,0,METAL,id);
        shape(x,y,-1.38f,.265f,.096f,.03f,.009f,.013f,BLACK,id);
        for(int r=0;r<2;r++)for(int k=0;k<5;k++){
            float px=x-.093f+k*.043f+r*.012f,py=y-.021f+r*.039f;
            rod(v(px,py,-1.39f),v(px,py,-1.408f),.008f,0xceaf76,id,6);
        }
        rearText(name,x,y+.123f,-1.327f,.40f,.077f);
    }
    private void keyboard(){
        final float z=2.02f;
        shape(-.09f,.082f,z,3.35f,.144f,1.12f,.039f,0,0x777b72,KEYS);
        shape(-.09f,.145f,z,3.42f,.18f,1.15f,.048f,.024f,sr?0xd9d6c5:0xcac1a9,KEYS);
        box(-.38f,.241f,z,2.59f,.016f,.98f,0x595f5a,KEYS);
        box(1.263f,.241f,z,.51f,.016f,.98f,0x595f5a,KEYS);
        String[][] rows={{"ESC","F1","F2","F3","F4","F5","F6","F7","F8","F9","F10","INS","DEL"},
                {"1","2","3","4","5","6","7","8","9","0","-","^","BS"},
                {"TAB","Q","W","E","R","T","Y","U","I","O","P","@","["},
                {"CTRL","A","S","D","F","G","H","J","K","L",";",":","RET"},
                {"SHIFT","Z","X","C","V","B","N","M",",",".","/","↑","↓"}};
        for(int r=0;r<rows.length;r++)for(int k=0;k<rows[r].length;k++)
            key(-1.54f+k*.190f+(r==3?.025f:0),1.595f+r*.163f,.178f,rows[r][k],
                    r==0?0xa9a894:(k==0 && r>1?0xb0b1a0:WHITE));
        key(-1.50f,2.43f,.25f,"かな",0xb5b6a3);key(-1.21f,2.43f,.27f,"GRAPH",0xb5b6a3);
        key(-.41f,2.43f,1.26f,"",WHITE);key(.42f,2.43f,.30f,"変換",0xb5b6a3);key(.78f,2.43f,.31f,"COPY",0xb5b6a3);
        String[] numbers={"HOME","↑","HELP","7","8","9","4","5","6","1","2","3","0",".","RET"};
        for(int i=0;i<numbers.length;i++)key(1.085f+(i%3)*.181f,1.68f+(i/3)*.186f,.169f,numbers[i],i<3?0xb2ae9e:0xd7d1bc);
        topText("NEC",1.28f,.242f,2.47f,.29f,.077f,PRINT,KEYS);
        // Coiled keyboard lead with separate strain reliefs.
        float[] previous=v(-1.52f,.17f,1.50f);
        for(int i=1;i<=63;i++){
            float t=i/63f;double angle=t*8*Math.PI;
            float[] next=v(-1.52f-.42f*(float)Math.sin(Math.PI*t)+.034f*(float)Math.cos(angle),
                    .132f+.035f*(float)Math.sin(angle),1.50f-.53f*t);
            rod(previous,next,.024f,0x565c57,KEYS,7);previous=next;
        }
        rod(previous,v(-1.72f,.21f,.92f),.038f,BLACK,KEYS,10);
    }
    private void key(float x,float z,float w,String legend,int color){
        float y=.290f+(2.43f-z)*.048f;
        int id=KEY_START+keyNames.size();keyNames.put(id,legend.isEmpty()?"SPACE":legend);
        shape(x,y,z,w,.115f,.153f,.011f,.032f,color,id);
        if(!legend.isEmpty())topText(legend,x,y+.0584f,z,w*.76f,.094f,PRINT,id);
    }
    private void monitor(){
        int shell=sr?0xd9d6c5:0xd2c8b0;
        shape(0,1.01f,-.10f,1.72f,.15f,1.25f,.045f,.04f,SHADE,DISPLAY);
        shape(0,1.135f,-.12f,1.49f,.19f,1.12f,.05f,.10f,shell,DISPLAY);
        shape(0,1.97f,-.33f,2.30f,1.49f,1.40f,.09f,.19f,shell,DISPLAY);
        shape(0,2.10f,.20f,2.67f,1.93f,.90f,.092f,.045f,shell,DISPLAY);
        shape(0,2.16f,.645f,2.47f,1.67f,.133f,.057f,0,0x83867e,DISPLAY);
        shape(0,2.17f,.707f,2.35f,1.55f,.077f,.036f,0,0x353e3d,DISPLAY);
        glass();
        faceText("NEC",-1.08f,1.282f,.659f,.285f,.094f,PRINT,DISPLAY);
        faceText("COLOR DISPLAY",-.64f,1.278f,.659f,.53f,.053f,PRINT,DISPLAY);
        for(int i=0;i<3;i++) rod(v(.69f+i*.13f,1.283f,.641f),v(.69f+i*.13f,1.283f,.678f),.034f,0x777b70,DISPLAY,16);
        box(1.08f,1.28f,.665f,.05f,.026f,.028f,0xa2cb79,DISPLAY);
        for(int i=0;i<16;i++){
            float x=-.87f+i*.113f;
            box(x,2.67f,-1.017f,.048f,.20f,.022f,0x7f8176,DISPLAY);
        }
        for(int side:new int[]{-1,1})for(int i=0;i<9;i++)
            box(side*1.333f,2.14f+i*.063f,.14f,.012f,.023f,.58f,0x8b8b7e,DISPLAY);
    }
    private static float[] screen(float u,float v){
        float x=u*2-1,y=v*2-1;
        return v(x*1.115f,2.17f+y*.713f,.752f+.073f*(1-x*x)*(1-y*y));
    }
    private void glass(){
        for(int j=0;j<10;j++)for(int i=0;i<16;i++){
            float u=i/16f,v=j/10f,u1=(i+1)/16f,v1=(j+1)/10f;
            uvQuad(screen(u,v),screen(u1,v),screen(u1,v1),screen(u,v1),0x324544,CRT,GLASS,u,1-v1,u1,1-v);
        }
    }
    /** The nearest visible triangle wins, including unmarked parts that occlude a hotspot. */
    int pick(float[] worldOrigin,float[] worldDir,float driveA,float driveB,int key,float keyDrop,boolean power){
        float best=Float.POSITIVE_INFINITY;int hit=0,previous=-1;
        float[] origin=new float[3],dir=new float[3];
        for(int i=0;i<vertices.capacity();i+=WORDS*3){
            if((int)vertices.get(i+12)==INK)continue;
            int id=(int)vertices.get(i+9);
            if(id!=previous){
                previous=id;System.arraycopy(worldOrigin,0,origin,0,3);System.arraycopy(worldDir,0,dir,0,3);
                if(id==DISK_A || id==DISK_B) origin[2]-=id==DISK_A?driveA:driveB;
                if(id==key && key>=KEY_START) origin[1]+=keyDrop;
                if(id==ROCKER && !power)origin[2]+=.025f;
                if(id==LEVER_A || id==LEVER_B){
                    int k=id==LEVER_A?0:2;float angle=-1.26f*(id==LEVER_A?driveA:driveB);
                    float c=(float)Math.cos(angle),s=(float)Math.sin(angle);
                    float x=origin[0]-hinges[k],y=origin[1]-hinges[k+1];
                    origin[0]=hinges[k]+c*x-s*y;origin[1]=hinges[k+1]+s*x+c*y;
                    float dx=dir[0];dir[0]=c*dx-s*dir[1];dir[1]=s*dx+c*dir[1];
                }
            }
            int j=i+WORDS,k=j+WORDS;
            float ax=vertices.get(i),ay=vertices.get(i+1),az=vertices.get(i+2);
            float ex=vertices.get(j)-ax,ey=vertices.get(j+1)-ay,ez=vertices.get(j+2)-az;
            float fx=vertices.get(k)-ax,fy=vertices.get(k+1)-ay,fz=vertices.get(k+2)-az;
            float px=dir[1]*fz-dir[2]*fy,py=dir[2]*fx-dir[0]*fz,pz=dir[0]*fy-dir[1]*fx;
            float det=ex*px+ey*py+ez*pz;if(Math.abs(det)<1e-7f)continue;
            float tx=origin[0]-ax,ty=origin[1]-ay,tz=origin[2]-az;
            float u=(tx*px+ty*py+tz*pz)/det;if(u<0||u>1)continue;
            float qx=ty*ez-tz*ey,qy=tz*ex-tx*ez,qz=tx*ey-ty*ex;
            float v=(dir[0]*qx+dir[1]*qy+dir[2]*qz)/det;if(v<0||u+v>1)continue;
            float distance=(fx*qx+fy*qy+fz*qz)/det;
            if(distance>=0 && distance<best){best=distance;hit=id;}
        }
        return hit;
    }
}
