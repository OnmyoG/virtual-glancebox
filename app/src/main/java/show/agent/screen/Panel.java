package show.agent.screen;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import static show.agent.screen.Snapshot.*;

/** One 240-unit design, rendered at the actual target resolution for phones and launchers. */
final class Panel {
    static final int INK=0xff101010, PAPER=0xffffe0a8, PINK=0xffe878d0, DIM=0xffaaa698,
            GREEN=0xffabff84, ORANGE=0xffff8709;
    private static Typeface regular, bold;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
    private Canvas c;
    private final SceneCanvas scenes;
    static Typeface font(Context context,boolean strong) {
        if(regular==null) {
            regular=new Typeface.Builder(context.getAssets(),"DMSans.ttf")
                    .setFontVariationSettings("'wght' 520, 'opsz' 14").build();
            bold=new Typeface.Builder(context.getAssets(),"DMSans.ttf")
                    .setFontVariationSettings("'wght' 640, 'opsz' 24").build();
        }
        return strong ? bold:regular;
    }
    Panel(Context context) {font(context,false);scenes=new SceneCanvas(context);}
    private void pen(float size,int color,boolean heavy) {
        p.setStyle(Paint.Style.FILL); p.setColor(color);
        p.setTextSize(size); p.setTypeface(heavy ? bold:regular);
        p.setLetterSpacing(size>=50 ? -0.048f : -0.018f);
    }
    private void text(String s,float x,float base,float size,float width,int color,boolean heavy) {
        pen(size,color,heavy);
        float w=p.measureText(s);
        if(w>width) p.setTextSize(size*width/w);
        c.drawText(s,x,base,p);
    }
    private void label(String s,float x,float base,float size,float width,int color) {
        pen(size,color,false);
        if(p.measureText(s)>width) {
            int n=p.breakText(s,true,width-p.measureText("…"),null);
            if(n>0 && Character.isHighSurrogate(s.charAt(n-1))) n--;
            s=s.substring(0,n)+"…";
        }
        c.drawText(s,x,base,p);
    }
    private void dot(float x,float y,float r,int color){
        p.setColor(color);p.setStyle(Paint.Style.FILL);c.drawCircle(x,y,r,p);
    }
    static void flower(Canvas canvas,Paint paint,float x,float y,float radius,float angle,int color) {
        paint.setColor(color); paint.setStrokeWidth(radius*0.48f);
        paint.setStrokeCap(Paint.Cap.ROUND); paint.setStyle(Paint.Style.STROKE);
        canvas.save(); canvas.translate(x,y); canvas.rotate(angle);
        for(int i=0;i<4;i++){canvas.drawLine(-radius,0,radius,0,paint);canvas.rotate(45);}
        canvas.restore();paint.setStyle(Paint.Style.FILL);
    }
    private void mark(String src,float x,float y) {
        c.save();c.translate(x,y);
        if(src.equals("codex")) {
            p.setStyle(Paint.Style.STROKE);p.setColor(PAPER);p.setStrokeWidth(2.4f);
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            Path path=new Path();path.moveTo(-7,8);path.cubicTo(-15,5,-13,-6,-7,-7);
            path.cubicTo(-2,-16,13,-9,11,0);path.cubicTo(12,7,7,9,0,9);
            path.lineTo(-7,9);c.drawPath(path,p);
            c.drawLine(-5,-3,-1,0,p);c.drawLine(-1,0,-5,3,p);c.drawLine(1,3,5,3,p);
            p.setStyle(Paint.Style.FILL);
        } else if(src.startsWith("gemini")) {
            p.setStyle(Paint.Style.FILL);p.setColor(PAPER);
            Path path=new Path();path.moveTo(0,-13);path.quadTo(2,-2,13,0);
            path.quadTo(2,2,0,13);path.quadTo(-2,2,-13,0);path.quadTo(-2,-2,0,-13);
            c.drawPath(path,p);
        } else if(src.startsWith("claude")) {
            p.setColor(PAPER);
            c.drawRect(-9,-7,9,5,p);c.drawRect(-12,-2,12,3,p);
            for(int i:new int[]{-8,-4,4,8}) c.drawRect(i-1,5,i+1,9,p);
            p.setColor(INK);c.drawRect(-6,-4,-4,0,p);c.drawRect(4,-4,6,0,p);
        } else flower(c,p,0,0,9,12,PAPER);
        c.restore();
    }
    private List<String> lines(String s,float size,float width) {
        ArrayList<String> out=new ArrayList<>();
        pen(size,PAPER,false);
        while(!s.isEmpty()) {
            int n=p.breakText(s,true,width,null);
            if(n==0) n=Character.charCount(s.codePointAt(0));
            if(n<s.length()) {
                if(Character.isHighSurrogate(s.charAt(n-1))) n--;
                int sep=s.lastIndexOf(' ',n);
                if(sep>=n/2 && sep>0) n=sep;
                // Avoid an orphan punctuation mark on the next line/page.
                if(n>2 && "，。？、！…；：）】》」,.!?".indexOf(s.charAt(n))>=0) {
                    n=s.offsetByCodePoints(n,-1);
                    if(n>2 && s.length()-n==2 && Character.isIdeographic(s.codePointBefore(n)))
                        n=s.offsetByCodePoints(n,-1);
                }
            }
            if(n<=0) n=Character.charCount(s.codePointAt(0));
            out.add(s.substring(0,n).trim());
            s=s.substring(n).trim();
        }
        return out;
    }
    int pageCount(String title){return Math.max(1,(lines(title,25,214).size()+1)/2);}
    private void header(Session s,int count,int index,boolean retry) {
        mark(s.source,26,24);
        label(s.source,45,31,21,105,PAPER);
        String time=s.duration();
        pen(16,DIM,false);
        c.drawText(time,226-p.measureText(time),count>1?23:30,p);
        if(count>1) for(int i=0;i<count;i++) dot(223-(count-i-1)*10,34,3.1f,i==index?PAPER:0xff55544c);
        if(retry) dot(12,9,4,ORANGE);
    }
    private void hero(Session s,boolean compact,long age,boolean overlay) {
        State state=s.state;
        float size=(state==State.WORKING || state==State.WAITING || state==State.DONE) ? 87:73;
        if(compact) size=Math.min(size,72);
        float first=compact ? 96:106;
        float second=compact ? 154:178;
        if(state==State.WAITING){first-=5;second+=2;}
        if(state==State.QUESTION || state==State.IDLE) second-=9;
        text(state.first,11,first,size,216,PAPER,true);
        text(state.second,11,second,size,216,state==State.WORKING?PAPER:state.color,true);
        if(state==State.WORKING && !overlay) flower(c,p,172,128,26,(age%1800)*0.025f,PINK);
        if(state==State.DONE) flower(c,p,177,compact?73:78,22,12,GREEN);
    }
    private void reason(Session s,boolean compact,long age) {
        String heading=s.state==State.QUESTION?"tell me.":s.state==State.WAITING?"allow.":
                s.state==State.ERROR?"check.":"quiet?";
        text(heading,12,51,49,169,s.state.color,true);
        flower(c,p,209,33,12,12,s.state.color);
        List<String> reasons=lines(s.detail,26,214);
        int pages=(reasons.size()+1)/2;
        int page=(int)((age/10000)%pages);
        int start=page*2;
        for(int i=0;i<2 && start+i<reasons.size();i++)
            text(reasons.get(start+i),13,104+i*36,26,214,PAPER,false);
        if(pages>1) {
            float step=Math.min(14,211f/pages);
            for(int i=0;i<pages;i++) {
                p.setColor(i==page?s.state.color:0xff42433d);
                float y=compact?157:171;
                c.drawRect(14+i*step,y,14+i*step+step*0.63f,y+2,p);
            }
        }
    }
    private void idle(Link link,long age) {
        String tag="{ offline }",a="link",b="lost.",foot="检查电脑连接";
        switch(link) {
            case UNPAIRED: tag="{ agent }";a="hello";b="there.";foot="轻触配对电脑";break;
            case INVALID: foot="请重新配对";break;
            case STOPPED: tag="{ paused }";a="on";b="hold.";foot="轻触恢复同步";break;
            case PAUSED: tag="{ paused }";a="on";b="hold.";foot="电脑已暂停";break;
            case BRIDGE: foot="请打开 Glance";break;
            case CONNECTING: tag="{ linking }";a="one";b="sec.";foot="正在连接电脑";break;
            case RETRY: foot="正在重连";break;
            case LIVE:
                if(age>=20000) {
                    Date now=new Date();
                    String clock=new SimpleDateFormat("HHmm",Locale.ROOT).format(now);
                    tag="no sessions"; a=clock.substring(0,2); b=clock.substring(2);
                    foot=new SimpleDateFormat("M 月 d 日  E",Locale.CHINA).format(now);
                    flower(c,p,175,83,21,12,PINK);
                } else {tag="no sessions";a="all";b="quiet.";foot="暂无会话";}
                break;
            default: break;
        }
        text(tag,13,34,24,214,PAPER,false);
        text(a,11,106,85,216,PAPER,true);
        text(b,11,174,80,216,PAPER,true);
        text(foot,13,223,22,214,DIM,false);
    }
    void draw(Canvas canvas,Rotation rot,long now,boolean hide,boolean widget) {
        c=canvas;
        if(rot.data.screen.off)return;
        Scene scene=rot.data.scene();
        if(scene!=null && scene!=Scene.CARD){
            scenes.draw(canvas,rot,now,hide,scene);
            return;
        }
        long age=rot.age(now);
        Session s=rot.current();
        if(s==null){idle(rot.data.link,age);return;}
        String title=hide ? s.state.label:s.title;
        List<String> titleLines=lines(title,25,214);
        boolean compact=titleLines.size()>1;
        int pages=(titleLines.size()+1)/2;
        int start=pages==0?0:(int)((age/4400)%pages)*2;
        boolean explain=!hide && !s.detail.isEmpty() && (s.state.urgent() || s.state==State.STALE);
        if(explain && age%10000>=3200) reason(s,compact,age);
        else {
            header(s,rot.data.limit(),rot.index,rot.data.link==Link.RETRY);
            hero(s,compact,age,widget);
        }
        for(int i=0;i<2 && i+start<titleLines.size();i++) {
            text(titleLines.get(i+start),13,compact?191+i*32:221,25,214,PAPER,false);
        }
        if(s.total>0) {
            p.setColor(0xff393833);c.drawRect(19,232,221,234,p);
            p.setColor(s.state.color);c.drawRect(19,232,19+202f*s.completed/s.total,234,p);
        }
    }
    private void list(Rotation rot,boolean hide) {
        Snapshot data=rot.data;
        p.setColor(0xff353630);c.drawRect(0,15,1,225,p);
        text("会话  "+data.sessions.size(),15,32,19,107,PAPER,true);
        int count=data.count(null);
        if(count>0) text(count+" 需要你",135,32,16,92,ORANGE,false);
        if(data.sessions.isEmpty()) {
            text(data.link.label,15,128,26,210,DIM,false);
            return;
        }
        for(int i=0;i<data.limit();i++) {
            Session s=data.sessions.get(i);
            if(data.limit()<=3) {
                int y=64+62*i;
                dot(20,y-6,4,s.state.color);
                label(s.source+"   "+s.duration(),31,y,15,118,DIM);
                text(s.state.label,151,y,15,75,s.state.color,false);
                label(hide ? "会话 "+(i+1):s.title,15,y+27,19,210,i==rot.index?PAPER:0xffdedbce);
                continue;
            }
            int y=61+31*i;
            dot(20,y-6,4,s.state.color);
            label(hide?s.source:s.title,31,y,16.5f,120,i==rot.index?PAPER:0xffdedbce);
            text(s.state.label,159,y,14,70,s.state.color,false);
        }
    }
    Bitmap bitmap(Rotation rot,long now,boolean hide,int pixels,boolean animatedOverlay,boolean wide) {
        Bitmap b=Bitmap.createBitmap(wide?2*pixels:pixels,pixels,Bitmap.Config.ARGB_8888);
        c=new Canvas(b);
        c.scale(pixels/240f,pixels/240f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(INK);
        c.drawRoundRect(0,0,wide?480:240,240,20,20,p);
        draw(c,rot,now,hide,animatedOverlay);
        if(wide && !rot.data.screen.off){c.translate(240,0);list(rot,hide);}
        return b;
    }
    static final class Face extends View {
        private final Panel panel;
        private final Paint bg=new Paint(Paint.ANTI_ALIAS_FLAG);
        private Rotation rotation;
        boolean hide;
        Face(Context context) {
            super(context); panel=new Panel(context);setFocusable(true);
        }
        void bind(Rotation r,boolean hide) {
            rotation=r;this.hide=hide;
            setContentDescription(description(r,hide));invalidate();
        }
        @Override protected void onMeasure(int w,int h) {
            int width=MeasureSpec.getSize(w),height=MeasureSpec.getSize(h);
            int side=MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED?width:Math.min(width,height);
            setMeasuredDimension(side,side);
        }
        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.scale(getWidth()/240f,getHeight()/240f);
            bg.setColor(INK);canvas.drawRoundRect(0,0,240,240,11,11,bg);
            if(rotation!=null) {
                panel.draw(canvas,rotation,SystemClock.elapsedRealtime(),hide,false);
                Scene active=rotation.data.scene();
                if(active!=null && active.motion())postInvalidateDelayed(64);
                else if(active==Scene.CARD && rotation.current()!=null && rotation.current().state==State.WORKING)
                    postInvalidateDelayed(80);
            }
            canvas.restore();
        }
    }
    static String description(Rotation r,boolean hide) {
        if(r.data.screen.off)return "电脑已关闭小屏";
        Scene scene=r.data.scene();
        if(scene!=null && !scene.work())return "待机 · "+scene.name;
        Session s=r.current();
        if(s==null) return r.data.link==Link.LIVE?"暂无会话":r.data.link.label;
        return s.source+" "+s.state.label+" "+(hide?"":s.title+" ")+s.duration();
    }
}
