package show.agent.screen;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static show.agent.screen.Snapshot.*;

/** Main looper owns presentation state. A single worker handles TLS and parsing. */
public final class Monitor extends Service {
    private static final int SERVICE=101, EVENT=102;
    private static final String SYNC="connection", ALERT="changes", STOP="stop";
    private static Monitor running;
    private static Rotation fallback;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private ExecutorService io;
    private Rotation rotation;
    private NotificationManager notices;
    private PowerManager power;
    private String lastNotice="";
    private int failures, generation;
    private Pairing pair;
    private String lastFailure="";
    static String channel(){
        return running!=null && running.pair!=null && running.pair.overRadio()?"蓝牙":"Wi-Fi";
    }
    static String issue(){
        return running==null?"":running.lastFailure;
    }
    private boolean suspended;

    static Rotation display(Context c) {
        if(running!=null)return running.rotation;
        Link link=Store.paired(c)?Link.STOPPED:Link.UNPAIRED;
        long now=SystemClock.elapsedRealtime();
        if(fallback==null || fallback.data.link!=link) fallback=new Rotation(Snapshot.empty(link,now),now);
        return fallback;
    }
    static void start(Context c) {
        if(!Store.paired(c))return;
        Store.enable(c,true);
        c.startForegroundService(new Intent(c,Monitor.class));
    }
    static void ensure(Context c) {if(running==null && Store.enabled(c))start(c);}
    static void stop(Context c) {
        Store.enable(c,false);
        c.stopService(new Intent(c,Monitor.class));
    }
    static PendingIntent resumeIntent(Context c) {
        return PendingIntent.getForegroundService(c,4,new Intent(c,Monitor.class)
                .setAction("resume"),PendingIntent.FLAG_IMMUTABLE);
    }
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate() {
        super.onCreate();
        power=getSystemService(PowerManager.class);
        notices=getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(SYNC,"小屏连接",NotificationManager.IMPORTANCE_LOW));
        notices.createNotificationChannel(new NotificationChannel(ALERT,"任务需要处理或已完成",NotificationManager.IMPORTANCE_DEFAULT));
        long now=SystemClock.elapsedRealtime();
        rotation=new Rotation(Snapshot.empty(Link.CONNECTING,now),now);
        running=this;
        startForeground(SERVICE,notice("正在连接电脑"));
        registerReceiver(screen,new IntentFilter(Intent.ACTION_SCREEN_ON));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent!=null && STOP.equals(intent.getAction()))Store.enable(this,false);
        if(intent!=null && "resume".equals(intent.getAction()) && Store.paired(this))Store.enable(this,true);
        if(!Store.enabled(this)){stopSelf();return START_NOT_STICKY;}
        long now=SystemClock.elapsedRealtime();
        rotation=new Rotation(Snapshot.empty(Link.CONNECTING,now),now);
        generation++;
        // A previous PC may still have an outstanding long poll. Never queue a new pairing
        // behind it, or let an old response (or notification) overwrite the new screen.
        if(io!=null)io.shutdownNow();
        io=Executors.newSingleThreadExecutor();
        notices.cancel(EVENT);
        if(pair!=null)pair.close();
        failures=0;pair=null;suspended=false;busy=false;lastFailure="";
        handler.removeCallbacksAndMessages(null);
        handler.post(poll);handler.post(paint);
        return START_STICKY;
    }
    @Override public void onDestroy() {
        generation++;running=null;
        if(pair!=null)pair.close();
        unregisterReceiver(screen);
        handler.removeCallbacksAndMessages(null);
        if(io!=null)io.shutdownNow();
        notices.cancel(EVENT);
        stopForeground(STOP_FOREGROUND_REMOVE);
        ScreenWidget.refresh(this,true);
        super.onDestroy();
    }
    private final BroadcastReceiver screen=new BroadcastReceiver() {
        @Override public void onReceive(Context c,Intent i) {
            handler.removeCallbacks(paint);handler.post(paint);
            if(!suspended && !busy){handler.removeCallbacks(poll);handler.post(poll);}
        }
    };
    private boolean busy;
    private final Runnable poll=new Runnable() {
        @Override public void run() {
            final int ticket=generation;
            final Pairing saved=pair;
            busy=true;
            io.execute(()->{
                Pairing pc=saved;
                Snapshot snapshot=null;
                boolean rejected=false;
                String reason="";
                try {
                    if(pc==null) pc=Store.load(Monitor.this);
                    String reply=pc.read();
                    snapshot=Snapshot.parse(reply,SystemClock.elapsedRealtime());
                } catch(Pairing.Rejected e) {
                    rejected=true;
                } catch(Pairing.RadioError | Pairing.WrongNetwork e) {
                    reason=e.getMessage();
                } catch(Exception e) {
                    rejected=pc==null;
                }
                final Pairing client=pc;
                final Snapshot result=snapshot;
                final boolean denied=rejected;
                final String failureReason=reason;
                handler.post(()->{
                    if(ticket!=generation || running!=Monitor.this){
                        if(client!=null)client.close();
                        return;
                    }
                    lastFailure=failureReason;
                    busy=false;
                    pair=client;
                    long now=SystemClock.elapsedRealtime();
                    if(denied) {
                        suspended=true;
                        rotation.accept(Snapshot.empty(Link.INVALID,now),now);
                    } else if(result!=null) {
                        failures=0;
                        announce(rotation.data,result);
                        rotation.accept(result,now);
                    } else {
                        failures++;
                        rotation.unavailable(now);
                    }
                    update();
                    if(!suspended) {
                        long delay=failures>=5?12000:failures>0?2800:
                                client.longPolling()?125:power.isInteractive()?2400:10000;
                        handler.postDelayed(poll,delay);
                    }
                });
            });
        }
    };
    private final Runnable paint=new Runnable() {
        @Override public void run() {
            update();
            long delay=power.isInteractive() ? (rotation.current()==null?1000:400):5000;
            handler.postDelayed(this,delay);
        }
    };
    private void update() {
        rotation.tick(SystemClock.elapsedRealtime());
        Snapshot data=rotation.data;
        String summary=data.link==Link.LIVE || data.link==Link.RETRY?
                data.count(State.WORKING)+" 进行中  ·  "+data.count(null)+" 需要你  ·  "+data.count(State.DONE)+" 已完成":"";
        String line=data.link.label+(summary.isEmpty()?"":" · "+channel()+"    "+summary);
        if(!line.equals(lastNotice)) {
            lastNotice=line;
            notices.notify(SERVICE,notice(line));
        }
        if(power.isInteractive() || data.link!=Link.LIVE)ScreenWidget.refresh(this,false);
    }
    private Notification notice(String title) {
        PendingIntent stop=PendingIntent.getService(this,3,new Intent(this,Monitor.class)
                .setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,SYNC).setContentTitle("Agent 小屏").setContentText(title)
                .setContentIntent(ScreenWidget.open(this)).setSmallIcon(R.drawable.mark)
                .setShowWhen(false).setOnlyAlertOnce(true).setOngoing(true).setLocalOnly(true)
                .addAction(new Notification.Action.Builder(null,"停止同步",stop).build()).build();
    }
    private void announce(Snapshot old,Snapshot next) {
        if(!Store.alerts(this) || (Build.VERSION.SDK_INT>=33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED))
            return;
        if((old.link!=Link.LIVE && old.link!=Link.RETRY) || next.link!=Link.LIVE)return;
        for(Session s:next.sessions) {
            int i=old.indexOf(s.id);
            if((s.state.urgent() || s.state==State.DONE) && (i<0 || old.sessions.get(i).state!=s.state)
                    && (i>=0 || s.age<30)) {
                Notification n=new Notification.Builder(this,ALERT).setContentTitle(s.source+" · "+s.state.label)
                        .setContentText(Store.hidden(this)?"轻触查看会话":s.title)
                        .setSmallIcon(R.drawable.mark).setColor(s.state.color)
                        .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                        .setContentIntent(ScreenWidget.open(this)).build();
                notices.notify(EVENT,n);break;
            }
        }
    }
}
