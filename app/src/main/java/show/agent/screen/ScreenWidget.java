package show.agent.screen;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.content.res.Configuration;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.RemoteViews;
import static show.agent.screen.Snapshot.*;

/** Render one short loop per changed projection; animation itself stays in the launcher. */
public final class ScreenWidget extends AppWidgetProvider {
    private static final int[] FRAMES={R.id.frame0,R.id.frame1,R.id.frame2,R.id.frame3,
            R.id.frame4,R.id.frame5,R.id.frame6,R.id.frame7};
    private static final String NEXT="show.agent.screen.NEXT";
    private static String last="";
    private static String lastTitle="";
    private static int titlePages;
    private static int[] ids;
    static ComponentName component(Context c){return new ComponentName(c,ScreenWidget.class);}
    static PendingIntent open(Context c) {
        return PendingIntent.getActivity(c,0,new Intent(c,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
    }
    @Override public void onReceive(Context c,Intent intent) {
        if(NEXT.equals(intent.getAction())) {
            Rotation r=Monitor.display(c);
            r.select((r.index+1)%Math.max(1,r.data.limit()),SystemClock.elapsedRealtime());
            refresh(c,true);return;
        }
        super.onReceive(c,intent);
    }
    @Override public void onUpdate(Context c,AppWidgetManager manager,int[] widgetIds){refresh(c,true);}
    @Override public void onDisabled(Context c){ids=null;last="";lastTitle="";}
    @Override public void onDeleted(Context c,int[] deleted){ids=null;}
    @Override public void onAppWidgetOptionsChanged(Context c,AppWidgetManager m,int id,Bundle opts){refresh(c,true);}

    private static String key(Context context,Rotation r,long now,boolean hidden) {
        StringBuilder b=new StringBuilder().append(r.data.link).append('/').append(hidden).append('/').append(r.index);
        Scene scene=r.data.scene();
        b.append('/').append(scene).append('/').append(r.data.screen.renderKey(scene));
        if(scene!=null && !scene.work())b.append('/').append(System.currentTimeMillis()/60000);
        b.append('/').append(r.data.sessions.size());
        for(int i=0;i<r.data.limit();i++) {
            Session s=r.data.sessions.get(i);
            b.append('/').append(s.id).append(s.state).append(s.source).append(s.elapsed/60);
            if(!hidden) b.append(s.title).append(s.detail);
        }
        Session s=r.current();
        if(hidden || s==null)lastTitle="";
        if(s==null) {
            if(r.data.link==Link.LIVE && r.age(now)>=20000) b.append(System.currentTimeMillis()/60000);
        } else {
            b.append(s.elapsed/60).append('/').append(s.progress());
            if(s.elapsed<60 && s.state==State.WORKING) b.append('/').append(s.elapsed/10);
            if(!hidden && scene==Scene.CARD) {
                long t=r.age(now);
                if(!s.title.equals(lastTitle)){
                    lastTitle=s.title;
                    titlePages=new Panel(context).pageCount(s.title);
                }
                if(titlePages>1) b.append('/').append((t/4400)%titlePages);
                if(!s.detail.isEmpty() && (s.state.urgent() || s.state==State.STALE))
                    b.append('/').append(t%10000>=3200?t/10000:-1);
            }
        }
        return b.toString();
    }
    static void refresh(Context c,boolean force) {
        AppWidgetManager m=AppWidgetManager.getInstance(c);
        if(m==null)return;
        if(ids==null || force) ids=m.getAppWidgetIds(component(c));
        if(ids.length==0)return;
        Rotation r=Monitor.display(c);
        long now=SystemClock.elapsedRealtime();
        boolean hide=Store.hidden(c);
        String nextKey=key(c,r,now,hide);
        if(!force && nextKey.equals(last))return;
        last=nextKey;
        DisplayMetrics metrics=c.getResources().getDisplayMetrics();
        boolean land=c.getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        Panel panel=new Panel(c);
        Scene scene=r.data.scene();
        for(int id:ids) {
            Bundle o=m.getAppWidgetOptions(id);
            int w=o.getInt(land?AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH:AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,150);
            int h=o.getInt(land?AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT:AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,150);
            boolean wide=w>h*1.48f && w>=214;
            int side=Math.min(600,Math.max(360,(int)(Math.min(wide?w/2f:w,h)*metrics.density*1.25f)));
            side=Math.min(side,(int)Math.sqrt((double)metrics.widthPixels*metrics.heightPixels*(wide?0.55:1)));
            boolean animated=scene!=null && scene.motion() && Store.prefs(c).getBoolean("motion",true);
            if(put(c,m,id,panel,r,now,hide,wide,side,animated))continue;
            if(!put(c,m,id,panel,r,now,hide,wide,Math.min(256,side),false)){ids=null;last="";}
        }
    }
    private static boolean put(Context c,AppWidgetManager m,int id,Panel panel,Rotation r,long now,
            boolean hide,boolean wide,int side,boolean animated) {
        RemoteViews v=new RemoteViews(c.getPackageName(),
                animated?R.layout.widget_motion:wide?R.layout.widget_wide:R.layout.widget);
        if(animated){
            DisplayMetrics metrics=c.getResources().getDisplayMetrics();
            int capped=animationSide(metrics.widthPixels,metrics.heightPixels,wide,side);
            for(int i=0;i<FRAMES.length;i++)
                v.setImageViewBitmap(FRAMES[i],panel.bitmap(r,i*SceneCanvas.PERIOD/FRAMES.length,hide,capped,false,wide));
        }else {
            boolean turn=r.data.scene()==Scene.CARD && r.current()!=null && r.current().state==State.WORKING
                    && Store.prefs(c).getBoolean("motion",true);
            v.setImageViewBitmap(R.id.face,panel.bitmap(r,now,hide,side,turn,wide));
            v.setViewVisibility(R.id.petals,turn?View.VISIBLE:View.GONE);
        }
        v.setContentDescription(R.id.face,Panel.description(r,hide)+(wide && !r.data.screen.off?"，"+r.data.sessions.size()+" 个会话，"+r.data.count(null)+" 个需要处理":""));
        v.setOnClickPendingIntent(R.id.face,r.data.link==Link.STOPPED?Monitor.resumeIntent(c):open(c));
        v.setViewVisibility(R.id.next,r.data.limit()>1 && !r.data.screen.off?View.VISIBLE:View.GONE);
        v.setOnClickPendingIntent(R.id.next,PendingIntent.getBroadcast(c,1,
                new Intent(c,ScreenWidget.class).setAction(NEXT),PendingIntent.FLAG_IMMUTABLE));
        try {m.updateAppWidget(id,v);return true;}
        catch(IllegalArgumentException | IllegalStateException e){return false;}
        catch(RuntimeException e){
            if(e.getCause() instanceof TransactionTooLargeException)return false;
            throw e;
        }
    }
    static int animationSide(int width,int height,boolean wide,int requested){
        // Keep the complete loop under one screen of pixels, including wide layouts.
        double pixels=(double)width*height/(FRAMES.length*(wide?2:1));
        return Math.max(1,Math.min(Math.min(requested,wide?356:396),(int)Math.sqrt(pixels)));
    }
}
