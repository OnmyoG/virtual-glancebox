package show.agent.screen;

import android.graphics.*;
import java.util.Calendar;
import java.util.Locale;

import static show.agent.screen.Panel.*;
import static show.agent.screen.Snapshot.*;

/**
 * A frame of the virtual 240×240 screen, painted with local primitives.
 * All motion is periodic so a launcher can loop it without network updates.
 * No source code, real device identifiers, or remotely supplied bitmaps.
 */
final class SceneCanvas {
    static final int PERIOD=3840;
    static final int MILK=0xfffffbe3, MINT=0xff9cfdc0, BLUE=0xff8adcff,
            CORAL=0xffff896a, VIOLET=0xffc19bff, SUN=0xffffcd62;
    static final int[] COLORS={MINT,SUN,PINK,BLUE,VIOLET,CORAL};
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
    private final Path path=new Path();
    private final Typeface dm,heavy;
    private final Calendar calendar=Calendar.getInstance();
    private Canvas c;
    private Snapshot data;
    private DisplayConfig pc;
    private Session agent;
    private boolean privacy;
    private float t,phase;
    private int hour,minute;
    private String time;
    private long clockMinute=-1;
    private static final String[] DAYS={"日","一","二","三","四","五","六"};
    SceneCanvas(android.content.Context context){
        dm=Panel.font(context,false);heavy=Panel.font(context,true);
    }

    void draw(Canvas canvas,Rotation r,long now,boolean hide,Scene scene){
        c=canvas;data=r.data;pc=data.screen;agent=r.current();privacy=hide;
        t=(now%PERIOD)/(float)PERIOD;
        phase=t*6.2831853f;
        long epoch=System.currentTimeMillis();
        if(epoch/60000!=clockMinute){
            calendar.setTimeZone(java.util.TimeZone.getDefault());
            calendar.setTimeInMillis(epoch);
            hour=calendar.get(Calendar.HOUR_OF_DAY);minute=calendar.get(Calendar.MINUTE);
            time=String.format(Locale.ROOT,"%02d:%02d",hour,minute);
            clockMinute=epoch/60000;
        }
        if(scene.work() && agent==null)return;
        c.save();
        path.reset();path.addRoundRect(0,0,240,240,15,15,Path.Direction.CW);
        c.clipPath(path);
        switch(scene){
            case FIREFLIES:fireflies();break;
            case STORM:storm();break;
            case SAND:sand();break;
            case BOXES:boxes();break;
            case GLOW:glow();break;
            case DESK:desk(r.index);break;
            case STREAM:stream();break;
            case POSTER:poster();break;
            case BUOYS:buoys();break;
            case TANK:tank();break;
            case SKY:sky();break;
            case GARDEN:garden();break;
            case LAVA:lava();break;
            case RAIN:rain();break;
            case SYSTEM:system();break;
            case POWER:power();break;
            case QUOTA:quota();break;
            case WORDS:words();break;
            case CLOCK:clock();break;
            default:break;
        }
        if(data.link==Link.RETRY)dot(10,10,3.2f,ORANGE);
        c.restore();
    }
    private static float sin(double x){return (float)Math.sin(x);}
    private static float cos(double x){return (float)Math.cos(x);}
    private static float rand(int n){
        int x=(n+1973)*0x45d9f3b;
        x=((x>>>16)^x)*0x45d9f3b;
        return ((x^(x>>>16))&0xffff)/65536f;
    }
    private static int a(int color,float alpha){return (color&0xffffff)|(Math.round(Math.max(0,Math.min(1f,alpha))*255)<<24);}
    private static int mix(int c1,int c2,float f){
        return Color.rgb(Math.round(Color.red(c1)+(Color.red(c2)-Color.red(c1))*f),
                Math.round(Color.green(c1)+(Color.green(c2)-Color.green(c1))*f),
                Math.round(Color.blue(c1)+(Color.blue(c2)-Color.blue(c1))*f));
    }
    private void fill(int color){p.setColor(color);p.setStyle(Paint.Style.FILL);}
    private void box(float x,float y,float w,float h,int color){fill(color);c.drawRect(x,y,x+w,y+h,p);}
    private void rr(float x,float y,float w,float h,float r,int color){fill(color);c.drawRoundRect(x,y,x+w,y+h,r,r,p);}
    private void dot(float x,float y,float radius,int color){fill(color);c.drawCircle(x,y,radius,p);}
    private void oval(float x,float y,float rx,float ry,int color){fill(color);c.drawOval(x-rx,y-ry,x+rx,y+ry,p);}
    private void stroke(float width,int color){
        p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);p.setStrokeWidth(width);
    }
    private void line(float x1,float y1,float x2,float y2,float w,int color){
        stroke(w,color);c.drawLine(x1,y1,x2,y2,p);
    }
    private void ring(float x,float y,float r,float w,int color){
        stroke(w,color);c.drawCircle(x,y,r,p);
    }
    private void grad(float y,float end,int... colors){
        fill(Color.WHITE);
        p.setShader(new LinearGradient(0,y,0,end,colors,null,Shader.TileMode.CLAMP));
        c.drawRect(0,y,240,end,p);p.setShader(null);
    }
    private void aura(float x,float y,float radius,int color){
        fill(Color.WHITE);
        p.setShader(new RadialGradient(x,y,radius,color,a(color,0),Shader.TileMode.CLAMP));
        c.drawCircle(x,y,radius,p);p.setShader(null);
    }
    private void title(String s,float x,float y,float size,float width,int color,boolean strong,Paint.Align align){
        fill(color);p.setTypeface(strong?heavy:dm);p.setLetterSpacing(size>34?-.047f:-.014f);p.setTextSize(size);
        p.setTextAlign(align);
        float measured=p.measureText(s);
        if(measured>width)p.setTextSize(size*width/measured);
        c.drawText(s,x,y,p);
    }
    private void txt(String s,float x,float y,float size,float width,int color){
        title(s,x,y,size,width,color,true,Paint.Align.LEFT);
    }
    private void end(String s,float x,float y,float size,float width,int color){
        title(s,x,y,size,width,color,false,Paint.Align.RIGHT);
    }
    private void mid(String s,float x,float y,float size,float width,int color){
        title(s,x,y,size,width,color,true,Paint.Align.CENTER);
    }
    private void brief(String s,float x,float y,float size,float w,int color){
        fill(color);p.setTypeface(dm);p.setTextSize(size);p.setLetterSpacing(-.01f);p.setTextAlign(Paint.Align.LEFT);
        if(p.measureText(s)>w){
            int n=p.breakText(s,true,w-p.measureText("…"),null);
            if(n>0 && Character.isHighSurrogate(s.charAt(n-1)))n--;
            s=s.substring(0,n)+"…";
        }
        c.drawText(s,x,y,p);
    }
    private void star(float x,float y,float scale,int color){
        path.reset();path.moveTo(x,y-scale);
        path.quadTo(x+1,y-1,x+scale*.75f,y);path.quadTo(x+1,y+1,x,y+scale);
        path.quadTo(x-1,y+1,x-scale*.75f,y);path.quadTo(x-1,y-1,x,y-scale);
        fill(color);c.drawPath(path,p);
    }
    private String date(){return (calendar.get(Calendar.MONTH)+1)+" 月 "+calendar.get(Calendar.DAY_OF_MONTH)+" 日   周"+DAYS[calendar.get(Calendar.DAY_OF_WEEK)-1];}
    private static String pct(int n){return n<0?"—":n+"%";}
    private int accent(){return agent.state.urgent()?ORANGE:agent.state==State.DONE?GREEN:MINT;}
    private void head(int color){
        dot(20,22,3.6f,agent.state.urgent()?ORANGE:accent());
        txt(agent.source,30,28,19,119,color);
        end(agent.duration(),225,28,17,70,color);
    }
    private void foot(){
        grad(153,240,0x00071113,0xc0091015,0xf5091015);
        boolean attention=agent.state.urgent();
        txt(agent.state.label,14,197,24,152,attention?0xffffa243:MILK);
        if(data.limit()>1){
            int at=data.indexOf(agent.id);
            for(int i=0;i<data.limit();i++)dot(223-8*(data.limit()-i-1),190,i==at?3:2,i==at?MILK:0xff637477);
        }
        String caption=privacy ? (data.count(State.WORKING)+" 进行中   ·   "+data.count(null)+" 需要你"):
                (attention && !agent.detail.isEmpty()?agent.detail:agent.title);
        brief(caption,15,222,15,210,0xffe1e4d8);
        if(agent.total>0){
            rr(15,231,210,2,1,0x405f726d);
            rr(15,231,210f*agent.completed/agent.total,2,1,accent());
        }
    }
    private void stars(int count,float from,float h){
        for(int i=0;i<count;i++){
            float x=5+230*rand(i+40),y=from+h*rand(400+i);
            float glint=.58f+.40f*cos(phase+i*1.3);
            if(i%11==0)star(x,y,3+glint*2,a(MILK,glint));
            else dot(x,y,rand(i+7)*.85f+.35f,a(MILK,glint*.82f));
        }
    }
    private void hill(float y,float level,float shift,int color){
        path.reset();path.moveTo(-2,241);
        for(int x=-2;x<=243;x+=3)path.lineTo(x,y+level*(sin(x*.025+shift)+.27f*sin(x*.063+shift+.8)));
        path.lineTo(244,241);path.close();fill(color);c.drawPath(path,p);
    }
    private void grass(float y,int count,int color,float height){
        for(int i=0;i<count;i++){
            float x=244*rand(i+144),base=y+10*sin(x*.03+2)+rand(i+6)*9;
            float h=(.2f+.8f*rand(i+80))*height;
            float sway=sin(phase+x*.05)*3+9*rand(i+500)-4;
            path.reset();path.moveTo(x-2,base);path.quadTo(x-1,base-h*.65f,x+sway,base-h);
            path.quadTo(x+1,base-h*.53f,x+1.8f,base);path.close();fill(color);c.drawPath(path,p);
        }
    }
    private void moon(float x,float y,float scale){
        aura(x,y,scale*2.8f,0x42faeaad);
        path.reset();path.moveTo(x+scale*.2f,y-scale);
        path.cubicTo(x-scale*1.8f,y-scale*.6f,x-scale*.95f,y+scale*1.76f,x+scale,y+scale*.48f);
        path.cubicTo(x-.1f*scale,y+.67f*scale,x-.62f*scale,y-scale*.6f,x+.2f*scale,y-scale);
        fill(0xffffeebc);c.drawPath(path,p);
    }

    private void fireflies(){
        grad(0,240,0xff0b1129,0xff173141,0xff226054,0xff142a31);
        stars(51,21,102);moon(188,53,15);
        hill(118,16,1.5f,0xff163735);
        for(int i=0;i<38;i++){
            float x=rand(i+380)*244f,y=154+11*sin(x*.057),h=16+43*rand(i+642);
            int tree=0xff102d30;
            for(int j=0;j<3;j++){
                float yy=y-h+h*j*.21f,w=h*(.14f+j*.038f);
                path.reset();path.moveTo(x,yy);path.lineTo(x-w,yy+h*.56f);path.lineTo(x+w,yy+h*.56f);
                path.close();fill(tree);c.drawPath(path,p);
            }
        }
        hill(147,9,2,0xff102e2a);
        grass(155,100,0xff24634b,22);
        hill(157,8,2,0xff123d2d);
        grass(174,120,0xff348454,30);
        hill(174,9,2,0xff0f2e2b);
        for(int i=0;i<25;i++){
            float x=8+rand(i+341)*221,y=127+46*rand(i+985);
            dot(x,y,1.4f,a(0xffcaff59,.44f+.34f*sin(phase+i)));
        }
        int n=Math.max(1,data.limit());
        for(int i=0;i<n;i++){
            Session s=data.sessions.get(i);
            if(s.state==State.DONE && n>1)continue;
            float angle=phase+i*1.713f;
            boolean waiting=s.state.urgent();
            float x=28+(i+.5f)*184/n+sin(angle)*(n==1?44:13);
            float y=waiting?146+3*sin(angle*2):76+38*rand(i+38)+17*cos(angle+(i%2)*phase);
            float fade=.67f+.33f*sin(angle*2);
            int color=waiting?ORANGE:0xffdfff53;
            boolean main=s==agent;
            float sz=main?6.5f:4.6f;
            aura(x,y,main?49:31,a(color,.45f*fade));
            aura(x,y,sz*3,a(color,.96f*fade));
            c.save();c.translate(x,y);c.rotate(12*sin(angle));
            for(int side=-1;side<=1;side+=2){
                c.save();c.rotate(side*(40+22*sin(phase*3+i)));
                oval(0,-sz*1.04f,sz*.48f,sz*.86f,a(MILK,.77f));c.restore();
            }
            dot(0,0,sz*1.14f,0xff213733);dot(0,sz*.51f,sz*.94f,color);
            dot(-sz*.18f,sz*.31f,sz*.49f,0xffffffe9);
            if(waiting)mid("!",0,-12,16,13,0xffffc870);
            c.restore();
        }
        head(MILK);foot();
    }
    private void cloud(float x,float y,float s,int color){
        c.save();c.translate(x,y);c.scale(s,s);
        // Rounded banks with a flattened base.
        rr(-35,-4,70,14,7,color);dot(-16,-5,11,color);dot(-3,-10,16,color);
        dot(13,-6,12,color);c.restore();
    }
    private void storm(){
        int active=data.count(State.WORKING),waiting=data.count(null);
        boolean sunny=active==0 && waiting==0;
        if(sunny)grad(0,240,0xff286caa,0xff90e6ec,0xffffc788);
        else grad(0,240,0xff10162d,0xff404d87,0xff9c7fb4);
        float x=161+sin(phase)*7,y=76;
        aura(x,y,76,sunny?0xaffff49a:0x79c0ddff);
        if(sunny)dot(x,y,26,0xffffd067);else moon(x,y,19);
        for(int i=0;i<4;i++)cloud(30+i*72+cos(phase+i)*10,62+19*(i%2),1.15f+i*.12f,
                sunny?0xffeef8fb:i%2==0?0xff394375:0xff232c55);
        if(waiting>0) {
            path.reset();path.moveTo(108,73);path.lineTo(84,111);path.lineTo(97,110);
            path.lineTo(85,141);path.lineTo(121,96);path.lineTo(106,96);path.lineTo(119,73);
            path.close();aura(101,99,60,a(SUN,.34f+.28f*sin(phase*2)));fill(0xffffdb70);c.drawPath(path,p);
        }
        for(int i=0;i<17;i++){
            float xx=i*15f,yy=125+45*rand(72+i);
            box(xx,yy,16,200-yy,0xff202444);
            if(i%3==0)line(xx+6,yy,xx+6,yy-9,1,0xff202444);
            for(int j=0;j<6;j++)for(int k=0;k<2;k++)if(rand(i*79+j*2+k)>.46f)
                box(xx+3+k*6,yy+4+j*8,3,4,(i+j)%4==1?SUN:0xff6374a4);
        }
        for(int i=0;i<Math.min(80,active*16);i++){
            float xx=rand(i+722)*282,yy=40+((t*2+rand(i+172))%1)*136;
            line(xx-yy*.20f,yy,xx-yy*.20f-2,yy+10,1.42f,a(0xffa9ddff,.33f+.6f*rand(i+412)));
        }
        head(MILK);foot();
    }
    private void sand(){
        grad(0,240,0xff211832,0xff553555,0xffc76650,0xff260e1b);
        stars(34,32,61);
        dot(184,81,24,0xffff9b58);aura(184,81,57,0x45ff9b58);
        float base=161-42f*Math.min(1,pc.minutes/360f);
        for(int i=0;i<5;i++){
            int[] palette={0xffa55b67,0xffeb955d,0xffffbf67,0xffe47350,0xff8c3b47};
            hill(base-34+i*15,10+i*1.5f,4.4f+i*1.75f,palette[i]);
        }
        boolean moving=agent.state==State.WORKING;
        float flow=moving?t:0;
        for(int i=0;i<86;i++){
            float q=(rand(i+77)+2*flow)%1;
            float y=40+(base-38)*q*q;
            float x=86+3*sin(phase+3*q)+q*q*(rand(i+850)-.5f)*20;
            dot(x,y,rand(i+11)+.5f,i%3==0?PAPER:SUN);
        }
        for(int i=0;i<104;i++){
            float x=rand(i+23)*238,y=base+6*sin(x*.04+2)+rand(i+8)*33;
            dot(x,y,.47f+.65f*rand(i),a(0xffffda9c,.7f));
        }
        end(pc.minutes+" min",221,152,15,99,0xff351e2b);
        head(MILK);foot();
    }
    private void robot(float x,float y,float px,int color,boolean still){
        c.save();c.translate(x,y);c.scale(px,px);
        box(-6,-9,12,7,color);box(-8,-7,16,4,color);box(-4,-2,8,2,color);
        float step=still?0:Math.round(sin(phase*2));
        box(-4+step,0,3,2,color);box(1-step,0,3,2,color);
        box(still?-3:0,-7,1.6f,2,INK);box(still?2:4,-7,1.6f,2,INK);
        if(still)mid("!",0,-11,6,4,ORANGE);
        c.restore();
    }
    private void boxes(){
        grad(0,240,0xff121820,0xff132729,0xff141819);
        int n=Math.min(3,data.limit());
        float step=120f/n;
        for(int i=0;i<n;i++){
            Session s=data.sessions.get(i);
            float y=45+step*(i+1)-7;
            int color=s.state.urgent()?ORANGE:COLORS[i%COLORS.length];
            boolean still=s.state!=State.WORKING;
            int destination=s.total==0?(s.state==State.DONE?100:(int)(32+rand(i+26)*44)):Math.round(100f*s.completed/s.total);
            float pos=73+1.19f*destination+(still?0:6*sin(phase+2*i));
            float scale=n==1?1.65f:n==2?1.1f:.85f;
            for(int j=0;j<14;j++)box(16+j*15,y+3,13,3,0xff345053);
            box(16,y+3,pos-16,2,color);
            line(223,y-20*scale,223,y,1.5f,0xffb4bca3);
            box(213,y-20*scale,10,7,0xffe77db7);
            float w=22*scale;
            c.save();c.translate(pos,y-w);
            box(0,0,w,w,0xffa66a45);box(2,2,w-4,w-4,0xff6b422f);
            line(3,3,w-3,w-3,2.4f,SUN);line(w-3,3,3,w-3,2.4f,SUN);
            line(1,0,w,0,2.8f,PAPER);line(1,0,1,w,2.4f,SUN);c.restore();
            robot(pos-16*scale,y-3*scale,2*scale,color,still);
            txt(s.source,16,y-4,11,Math.max(15,pos-34*scale-19),a(color,.86f));
        }
        head(MILK);foot();
    }
    private void glow(){
        boolean sign=agent.state.urgent() || agent.state==State.DONE;
        int col=sign?accent():VIOLET;
        float pulse=.5f+.5f*cos(phase*2);
        int ground=sign?mix(0xff20172b,col,.50f+.42f*pulse):0xff14121e;
        box(0,0,240,240,ground);
        head(sign?INK:MILK);
        for(int i=0;i<4;i++)ring(120,101,22+i*13+pulse*5,1.6f,a(sign?INK:col,(4-i)*.14f));
        Panel.flower(c,p,120,101,sign?18:10,pulse*16,sign?INK:col);
        mid(agent.state.label,120,193,31,200,sign?INK:MILK);
        mid(privacy ? agent.duration():agent.title,120,219,15,195,sign?INK:0xffd9cfe4);
    }

    private void meters(float y){
        for(int k=0;k<2;k++){
            float x=14+111*k;
            int color=k==0?MINT:VIOLET,v=k==0?pc.cpuNow():pc.ramNow();
            txt(k==0?"CPU":"RAM",x,y+12,13,40,color);end(pct(v),x+99,y+12,14,52,MILK);
            for(int j=0;j<15;j++)
                rr(x+j*6.7f,y+19,4.85f,10,1.5f,j*100<v*15?color:0xff323536);
        }
    }
    private void desk(int selected){
        box(0,0,240,240,0xff101516);meters(11);
        int n=Math.min(6,data.limit());
        float step=Math.min(46,177f/n);
        if(n<4)txt("sessions   "+data.sessions.size(),14,69,18,200,0xff939f9a);
        for(int i=0;i<n;i++){
            Session s=data.sessions.get(i);
            float baseline=(n<4?103:55+step*.55f)+step*i;
            int color=s.state.urgent()?ORANGE:s.state==State.WORKING?MINT:s.state.color;
            rr(8,baseline-17,224,25,7,i==selected?0xff303d38:0xff1b2223);
            dot(19,baseline-5,3.2f,color);
            txt(s.source,29,baseline,14,69,MILK);
            txt(s.state.label,102,baseline,13,66,color);
            end(s.duration(),224,baseline,13,54,0xffd8d5c6);
            if(n<4)brief(privacy?"会话 "+(i+1):s.title,27,baseline+23,12,190,0xffb5bdbb);
        }
    }
    private void stream(){
        grad(0,240,0xff111025,0xff21213b,0xff171731);
        int n=Math.min(5,data.limit());
        float width=220f/n;
        c.save();c.clipRect(11,39,229,168);
        for(int i=0;i<n;i++){
            Session s=data.sessions.get(i);
            float x=11+width*i,travel=s.state==State.WORKING?t*28:0;
            int accent=s.state.urgent()?ORANGE:COLORS[(i+2)%6];
            rr(x,38,width-4,133,5,0x4c070514);
            for(int j=-4;j<18;j++){
                float y=41+j*7+travel;
                int seed=i*200+Math.floorMod(j,4)*21;
                float left=x+5+rand(seed+53)*width*.19f;
                for(int k=0;k<4;k++){
                    float w=Math.max(3,width*(.05f+rand(seed+38+k)*.24f));
                    w=Math.min(w,x+width-8-left);if(w<=1)break;
                    int ink=k==0?accent:k==2?MINT:MILK;
                    rr(left,y,w,2.6f,1.1f,a(ink,.92f-Math.max(0,y-64)*.006f));
                    left+=w+3;
                }
            }
            for(int j=0;j<8;j++){
                float bottom=151+13*sin(j*.6+i);
                box(x+j*(width-5)/8,bottom,(width-5)/8-1,171-bottom,a(accent,.45f+.18f*sin(phase+j)));
            }
        }
        c.restore();head(MILK);foot();
    }
    private void poster(){
        boolean ask=agent.state.urgent();
        int ink=ask?0xff201308:MILK,hilite=ask?0xff351408:agent.state==State.DONE?GREEN:PINK;
        box(0,0,240,240,ask?0xffff900d:0xff150f1a);
        if(ask)rr(7,5,226,42,9,0xff24151b);
        meters(11);
        txt(agent.source,13,76,23,132,ink);
        end(agent.state.label,225,75,15,80,hilite);
        txt(agent.duration(),9,162,96,222,ink);
        brief(privacy?agent.state.label:agent.title,14,200,20,211,ink);
        for(int j=0;j<23;j++){
            float a=agent.total>0?(j*agent.total<23*agent.completed?1:.23f):(.65f+.32f*sin(phase-j*.41f));
            rr(14+j*9.3f,216,6.8f,10,1.8f,a(hilite,a));
        }
    }
    private float wave(float x,float level,float drift){
        return level+6*sin(x*.057+phase+drift)+2*sin(x*.12-phase*2+drift);
    }
    private void ocean(float level,float drift,int color,int edge){
        path.reset();path.moveTo(0,243);
        for(int x=0;x<=240;x+=2)path.lineTo(x,wave(x,level,drift));
        path.lineTo(240,243);path.close();fill(color);c.drawPath(path,p);
        if(edge!=0){stroke(1.8f,edge);c.drawPath(path,p);}
    }
    private void buoys(){
        grad(0,240,0xff11203e,0xff356987,0xffc0e9dc);
        stars(24,25,64);
        int load=pc.cpuNow(),mem=pc.ramNow();
        float level=154-.34f*Math.max(0,load);
        ocean(level-10,2,0xff388a9b,0xff6ebdbc);
        int n=Math.min(5,data.limit());
        for(int i=0;i<n;i++){
            Session s=data.sessions.get(i);
            float x=9+180f*(i+.5f)/n+4*sin(phase+i);
            float y=wave(x,level,0)-(s.state.urgent()?Math.abs(18*sin(phase)):0);
            c.save();c.translate(x,y-4);c.rotate(10*sin(phase+i*1.5f));
            float scale=n<=3?1:.82f;
            c.scale(scale,scale);
            int color=s.state.urgent()?ORANGE:COLORS[i%6];
            rr(-17,-4,34,14,7,color);rr(-8,-4,5,13,2,MILK);
            if(s.source.startsWith("claude"))robot(0,-7,1.4f,color,false);
            else if(s.source.startsWith("gemini"))star(0,-17,13,color);
            else {
                rr(-13,-29,26,23,8,0xff132336);
                line(-6,-22,-2,-18,2,color);line(-2,-18,-6,-14,2,color);
                line(2,-14,7,-14,2,color);
            }
            if(s.state.urgent())mid("!",0,-34,16,15,SUN);
            c.restore();
        }
        ocean(level+1,0,0xff176891,0xffaaf9ee);
        ocean(level+19,3,0xff15466e,0xff318bad);
        float y=wave(212,level,0);
        c.save();c.translate(210,y);c.rotate(9*sin(phase+.5f));
        rr(-8,-37,16,59,8,0xffc3e4f9);rr(-5,-34,10,53,5,0xff224061);
        float h=.50f*Math.max(0,mem);
        rr(-5,19-h,10,h,5,VIOLET);rr(-11,-39,22,5,2,0xffebf4d7);
        for(int i=0;i<5;i++)box(-6,-29+i*9,4,1.3f,MILK);c.restore();
        head(MILK);
        txt("CPU "+pct(load),15,47,12,100,0xffc0f6ed);
        end("RAM "+pct(mem),225,47,12,100,0xffefdfff);
        foot();
    }

    private void clock(){
        box(0,0,240,240,0xff12120f);
        txt(time.substring(0,2),11,98,104,149,MILK);
        txt(time.substring(3),11,185,105,151,PINK);
        for(int i=0;i<12;i++){
            float x=190+30*sin(i*Math.PI/6),y=72-30*cos(i*Math.PI/6);
            dot(x,y,i%3==0?2.6f:1.3f,0xff87847b);
        }
        float m=minute*.104719756f,h=(hour%12+minute/60f)*.5235988f;
        line(190,72,190+21*sin(m),72-21*cos(m),3,MILK);
        line(190,72,190+13*sin(h),72-13*cos(h),4,PINK);
        dot(190,72,3.7f,PAPER);
        Panel.flower(c,p,190,152,19,45*t,GREEN);
        txt(date(),16,222,18,206,PAPER);
    }
    private void plot(int[] values,float y,int color){
        float left=16,right=224,h=35;
        for(int i=0;i<=2;i++)line(left,y+i*h/2,right,y+i*h/2,.8f,0xff343a39);
        if(values.length==0)return;
        path.reset();
        for(int i=0;i<values.length;i++){
            float x=right-(values.length-1-i)*208f/44;
            float v=y+h-values[i]*h*.01f;
            if(i==0)path.moveTo(x,v);else path.lineTo(x,v);
        }
        stroke(2.4f,color);c.drawPath(path,p);
        path.lineTo(right,y+h);path.lineTo(right-(values.length-1)*208f/44,y+h);path.close();
        fill(Color.WHITE);
        p.setShader(new LinearGradient(0,y,0,y+h,a(color,.44f),a(color,.06f),Shader.TileMode.CLAMP));
        c.drawPath(path,p);p.setShader(null);
        dot(224,y+h-values[values.length-1]*h*.01f,2.5f,color);
    }
    private void system(){
        box(0,0,240,240,0xff101717);
        txt(time,13,43,42,139,MILK);end("3 MIN",224,38,14,65,0xffb1b8ad);
        for(int k=0;k<2;k++){
            float y=84+85*k;
            int color=k==0?MINT:VIOLET;
            txt(k==0?"CPU":"RAM",15,y,20,90,color);
            end(pct(k==0?pc.cpuNow():pc.ramNow()),224,y,25,110,MILK);
            plot(k==0?pc.cpu:pc.ram,y+11,color);
        }
    }
    private void sky(){
        boolean night=hour<6 || hour>=19;
        boolean amber=hour>=16 || hour<8;
        if(night)grad(0,240,0xff0c1031,0xff323865,0xff965fa4);
        else if(amber)grad(0,240,0xff5a4b9c,0xffed8b8b,0xffffcf81,0xfffc996c);
        else grad(0,240,0xff1462c1,0xff53b4ed,0xffcdeed8);
        if(night){stars(74,5,137);moon(158,59,26);}
        else {
            aura(159,65,75,0xafffe29a);dot(159,65,26,0xfffff1b0);
        }
        for(int i=0;i<4;i++){
            float x=-6+i*79+sin(phase+i)*7;
            float y=76+31*sin(i*2.6);
            cloud(x,y,.77f+rand(i+12)*.43f,night?0xff393e6c:amber?0xffffd0a7:0xffe6f7ff);
        }
        // Stepped pixel ridges and glowing windows below the sky.
        for(int row=0;row<3;row++)for(int x=0;x<240;x+=4){
            int y=(int)(35+row*4+4*sin(x*.053+row)+3*cos(x*.036-row*2)+rand(x)*1.4f)*4;
            int col=night?(row==0?0xff444076:row==1?0xff282d54:0xff141c39):
                    amber?(row==0?0xffa85868:row==1?0xff794864:0xff433b58):
                    (row==0?0xff5196a2:row==1?0xff267987:0xff145060);
            box(x,y,4,240-y,col);
            if(row==2 && night && rand(x+8)<.23f)box(x,y+4,3,2,SUN);
        }
        grad(133,240,0x00111d29,0xd3131a2f);
        txt(time,13,191,58,208,MILK);
        txt(date(),16,219,16,200,0xfff9dac0);
    }
    private void words(){
        String[] hours={"twelve","one","two","three","four","five","six","seven","eight","nine","ten","eleven"};
        String[] lead={"it's","five","ten","quarter","twenty","twenty five","half","twenty five","twenty","quarter","ten","five","it's"};
        int n=(minute+2)/5;
        String one=lead[n],two=n==0||n==12?hours[(hour+(n==12?1:0))%12]:n<=6?"past":"to";
        String three=n==0||n==12?"o’clock":hours[(hour+(n>6?1:0))%12];
        box(0,0,240,240,0xff191525);
        txt(time,15,32,19,110,0xffc0accb);
        Panel.flower(c,p,209,26,9,8,SUN);
        // Keep the final words aligned while the highlight types across them.
        int typed=1+(int)(t*1.8f*(one.length()+two.length()+three.length()+1));
        type(one,94,51,MILK,typed);
        type(two,148,52,VIOLET,typed-one.length());
        type(three+".",203,56,MILK,typed-one.length()-two.length());
        rr(15,219,37,4,2,PINK);
    }
    private void type(String word,float y,float size,int color,int count){
        txt(word,13,y,size,215,a(color,.36f));
        if(count<=0)return;
        float actual=p.getTextSize();
        float width=p.measureText(word,0,Math.min(count,word.length()));
        c.save();c.clipRect(10,y-actual,15+width,y+actual*.3f);
        txt(word,13,y,size,215,color);c.restore();
    }
    private void lava(){
        int cpu=Math.max(0,pc.cpuNow());
        int hot=mix(0xffff56b8,0xffff6719,cpu/100f),cool=mix(0xffad38ea,0xffe92959,cpu/100f);
        grad(0,240,0xff210d33,0xff4f124a,0xff2b1031);
        for(int i=0;i<8;i++){
            float q=i*2.41f+phase*(i%3==0 && cpu>55?2:1);
            float x=41+rand(i+9)*150+24*cos(q);
            float y=116+sin(q)*112;
            float radius=16+rand(i+431)*31;
            int col=(i%2==0)?hot:cool;
            aura(x,y,radius*1.85f,a(col,.6f));
            c.save();c.translate(x,y);c.rotate(13*cos(q));c.scale(1,.83f+.38f*(.5f+.5f*cos(q)));
            fill(Color.WHITE);
            p.setShader(new RadialGradient(-radius*.3f,-radius*.4f,radius*1.6f,
                    new int[]{mix(col,0xfffff895,.58f),col,mix(col,0xff421132,.54f)},null,Shader.TileMode.CLAMP));
            c.drawCircle(0,0,radius,p);p.setShader(null);
            oval(-radius*.27f,-radius*.56f,radius*.22f,radius*.08f,0x77fff6e4);
            c.restore();
        }
        grad(119,240,0x00191325,0xeb1a0b1f);
        txt(time,14,191,56,210,MILK);
        txt("CPU   "+pct(pc.cpuNow()),17,218,17,195,0xffffbfce);
    }
    private void rain(){
        box(0,0,240,240,0xff03140f);
        for(int col=0;col<23;col++){
            float x=3+col*10.6f;
            int lead=((int)(t*23*(1+col%2)+rand(col+371)*23))%23;
            for(int row=0;row<23;row++){
                int dist=(lead-row+23)%23;
                if(dist>15)continue;
                float y=row*11;
                int green=dist==0?MILK:a(0xff5dff91,(16-dist)*.054f);
                int seed=(int)(rand(row*117+col+48)*32767);
                for(int k=0;k<15;k++)if((seed>>k&1)!=0)box(x+(k%3)*2.3f,y+(k/3)*1.9f,1.75f,1.55f,green);
            }
        }
        grad(62,181,0x00031911,0xf003190f,0xcf03190f,0x00031911);
        mid(time,120,143,68,211,0xffd8ffce);
    }
    private void garden(){
        grad(0,240,0xff1c1937,0xff392255,0xff623650,0xff1d272a);
        stars(35,14,95);moon(192,45,18);
        txt(time,14,53,43,145,MILK);
        txt("今天完成 "+pc.done+" 个会话",16,77,15,206,0xfff3d3ed);
        hill(161,15,4.1f,0xff283744);hill(180,10,2.2f,0xff184138);
        grass(212,75,0xff4e9353,48);hill(208,10,2,0xff246644);
        int n=Math.min(16,pc.done);
        for(int i=0;i<Math.max(3,n);i++){
            float x=20+200*((i*.618f+.42f)%1f);
            float ground=213+sin(i*2.73f)*10;
            float height=31+80*rand(i+125);
            float bend=sin(phase+i)*4;
            int stem=i%2==0?0xff6fa94e:0xff8bcf66;
            path.reset();path.moveTo(x,ground);path.quadTo(x-bend,ground-height*.46f,x+bend,ground-height);
            stroke(3,stem);c.drawPath(path,p);
            for(int side=-1;side<=1;side+=2){
                c.save();c.translate(x,ground-height*.32f+side*6);c.rotate(side*44);
                oval(0,-10,5,12,stem);c.restore();
            }
            float top=ground-height;
            if(i<n){
                int color=COLORS[(i+2)%6];
                float radius=9+rand(i+240)*7;
                c.save();c.translate(x+bend,top);c.rotate(12*sin(phase+i));
                for(int petal=0;petal<7;petal++){oval(0,-radius*.72f,radius*.40f,radius*.64f,color);c.rotate(360/7f);}
                dot(0,0,radius*.53f,0xff613620);dot(0,-1,radius*.38f,SUN);c.restore();
            }else dot(x+bend,top,4,stem);
        }
        grass(241,122,0xff75b64a,37);hill(231,6,.7f,0xff225e38);
    }

    private static final String[] FISH={
            "      ###       ",
            " #  ##+++##     ",
            " ###+##+#+##    ",
            " ###++#+#+++#   ",
            "  ##++#++##*#   ",
            " ###++#+#+++#   ",
            " ###+##+#+##    ",
            " #  ##+++##     ",
            "      ##        "};
    private void fish(float x,float y,float zoom,int tone,boolean left){
        c.save();c.translate(x,y);c.scale(left?-zoom:zoom,zoom);
        for(int j=0;j<FISH.length;j++){
            String row=FISH[j];
            for(int k=0;k<row.length();k++){
                char v=row.charAt(k);if(v==' ')continue;
                int color=v=='*'?0xff0b192e:v=='+'?tone:k==6||k==8?MILK:mix(tone,INK,.25f);
                box(k-6.5f,j-4.5f+(k<4?Math.round(sin(phase*2))*.56f:0),1.09f,1.09f,color);
            }
        }
        c.restore();
    }
    private void tank(){
        grad(0,240,0xff1781a1,0xff0a526d,0xff0c2f54,0xff0c1a32);
        for(int i=0;i<5;i++){
            float x=i*62-14+7*sin(phase);
            path.reset();path.moveTo(x,0);path.lineTo(x+15,0);path.lineTo(x-39,166);path.lineTo(x-83,166);
            path.close();fill(0x12b0ffff);c.drawPath(path,p);
        }
        for(int x=0;x<240;x+=4)box(x,0,4,6+3*sin(phase+x*.11f),0xff55d1cc);
        for(int i=0;i<18;i++){
            float x=4+rand(712+i)*231, y=214-((t+rand(i+249))%1)*185;
            ring(x+4*sin(phase+i),y,1.1f+rand(i+104)*3,.83f,a(0xffb5eff7,.62f));
        }
        hill(210,9,4,0xff153452);
        for(int i=0;i<44;i++){
            float x=rand(473+i)*240,y=213+15*rand(952+i);
            oval(x,y,rand(i+10)*9+3,7,0xff385370);
        }
        for(int i=0;i<25;i++){
            float x=(i<13?0:190)+rand(i+621)*50,h=16+rand(i+110)*52;
            int col=i%2==0?0xff3ecc99:0xff259b8f;
            for(int j=0;j<h;j+=4)box(x+4*sin(phase+j*.1+i),220-j,5,5,col);
        }
        hill(222,6,3.8f,0xffcd8f63);hill(229,3,1,0xffffce89);
        for(int i=0;i<49;i++)box(rand(i+28)*240,220+rand(i+11)*20,4,2,0xffb87854);
        int n=Math.min(pc.done,10);
        for(int i=0;i<n;i++){
            float x=42+((i*.618f+.32f)%1)*155+23*sin(i*3.2f+phase);
            float y=94+((i*.382f+.16f)%1)*101+4*cos(i+phase*2);
            fish(x,y,1.6f+rand(i+89)*1.1f,i==0?0xffff963e:COLORS[(i+1)%6],cos(i*3.2f+phase)<0);
        }
        txt(time,13,54,44,147,MILK);
        end(pc.done+" 尾",224,50,17,72,0xff9cfff0);
        if(n==0)mid("完成会话，迎来第一条鱼",120,121,15,202,0xffb9f6ed);
    }
    private void quota(){
        box(0,0,240,240,0xff14161a);
        txt("quota",14,35,27,120,PAPER);end(time,224,33,16,83,MILK);
        int n=pc.used<0?-1:pc.remaining?100-pc.used:pc.used;
        int color=n<0?DIM:pc.used>=85?ORANGE:MINT;
        for(int i=0;i<40;i++){
            float z=2.49f+i*4.45f/39;
            line(120+73*cos(z),142+73*sin(z),120+85*cos(z),142+85*sin(z),5,
                    i*100<n*40?color:0xff34373a);
        }
        mid(pct(n),120,154,48,128,MILK);
        mid(pc.remaining?"本周剩余":"本周已用",120,179,15,140,color);
        String msg=n<0?"请在 Glance 启用额度显示":pc.resetHours==0?"订阅额度":pc.resetHours+" 小时后重置";
        mid(msg,120,220,14,214,0xffbfc5bf);
    }
    private void power(){
        int n=pc.charge,color=n>=0 && n<=20?CORAL:GREEN;
        box(0,0,240,240,0xff101719);
        txt("power",14,38,26,123,MILK);end(time,225,36,18,87,MILK);
        rr(20,72,189,96,18,0xff3d4a49);rr(214,104,8,32,3,0xff60706e);
        rr(25,77,179,86,14,0xff172020);
        float w=169*Math.max(0,n)*.01f;
        if(w>0){
            path.reset();path.addRoundRect(30,82,30+w,158,10,10,Path.Direction.CW);c.save();c.clipPath(path);
            box(30,82,w,76,color);
            if(pc.charging && n<100){
                float x=27+(w+41)*t;
                line(x,81,x-23,159,11,0x8effffff);
            }
            c.restore();
        }
        mid(pct(n),114,137,47,141,MILK);
        if(w>0){
            c.save();c.clipPath(path);
            mid(pct(n),114,137,47,141,INK);c.restore();
        }
        mid(n<0?"电脑未报告电量":n==100?"电脑已充满":pc.charging?"电脑充电中":"使用电池",120,208,19,214,MILK);
    }
}
