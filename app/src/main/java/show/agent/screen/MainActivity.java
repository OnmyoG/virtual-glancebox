package show.agent.screen;

import android.Manifest;
import android.app.*;
import android.appwidget.AppWidgetManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import static show.agent.screen.Snapshot.*;
import static show.agent.screen.Panel.*;

public final class MainActivity extends Activity {
    private static final int BG=0xff101110, FG=0xfff7f5e9, MUTED=0xffb3b4a9,
            SUB=0xff242522, MATCH=-1, WRAP=-2, CAMERA=10, SCAN=11, ALERTS=12, RADIO=14;
    private String pendingCode;
    private int pendingMode=-1;
    private int sample;
    private long nextPreview;
    private volatile Pairing checking;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Panel.Face face;
    private LinearLayout body, rows;
    private TextView pill, caption, counts, startStop, info;
    private Rotation demo;
    private boolean preview, cinema, verifying;
    private String listKey="";
    private volatile int attempt;
    private long now(){return SystemClock.elapsedRealtime();}
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private int width(){return getResources().getConfiguration().screenWidthDp;}
    private int height(){return getResources().getConfiguration().screenHeightDp;}
    private boolean compact(){return height()<690;}
    private GradientDrawable shape(int color,int radius,int line) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        if(line!=0)d.setStroke(dp(1),line);
        return d;
    }
    private LinearLayout box(boolean row) {
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        l.setGravity(row?Gravity.CENTER_VERTICAL:Gravity.CENTER_HORIZONTAL);
        return l;
    }
    private TextView label(String text,float sp,int color,boolean bold) {
        TextView t=new TextView(this);
        t.setText(text);t.setTextSize(sp);t.setTextColor(color);t.setTypeface(font(this,bold));
        t.setIncludeFontPadding(false);
        t.setLineSpacing(0,1.12f);t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }
    private void add(LinearLayout parent,View v,int w,int h,int top,float weight) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h),weight);
        lp.topMargin=dp(top);parent.addView(v,lp);
    }
    private void line(View v,int top){add(body,v,MATCH,WRAP,top,0);}
    private void gap(LinearLayout parent,int w){add(parent,new Space(this),w,1,0,0);}
    private void center(String str,int sp,int color,boolean strong,int margin) {
        TextView l=label(str,sp,color,strong);l.setGravity(Gravity.CENTER);line(l,margin);
    }
    private TextView button(String text,int background,int color,View.OnClickListener tap) {
        TextView v=label(text,16,color,true);
        v.setGravity(Gravity.CENTER);v.setMinHeight(dp(50));v.setPadding(dp(12),dp(10),dp(12),dp(10));
        v.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33999999),
                shape(background,28,0),shape(Color.WHITE,28,0)));
        v.setOnClickListener(tap);v.setFocusable(true);v.setClickable(true);
        return v;
    }
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    private void dialog(String title,String text) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text)
                .setPositiveButton("知道了",null).show();
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        showPreview(0);
        if(state!=null) cinema=state.getBoolean("cinema",false);
        if(!Store.paired(this))cinema=false;
        build();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);state.putBoolean("cinema",cinema);
    }
    @Override protected void onResume() {
        super.onResume();Monitor.ensure(this);ui.removeCallbacks(tick);ui.post(tick);
    }
    @Override protected void onPause(){ui.removeCallbacks(tick);super.onPause();}
    @Override protected void onDestroy(){cancelPair();pendingCode=null;worker.shutdownNow();super.onDestroy();}
    @Override public void onBackPressed() {
        if(cinema){cinema=false;build();}else super.onBackPressed();
    }
    private void insets(View root) {
        root.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                    i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
    private void build() {
        preview=!Store.paired(this);
        listKey="";rows=null;counts=null;info=null;startStop=null;caption=null;pill=null;
        face=new Panel.Face(this);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(BG);insets(root);
        if(cinema) {
            root.setBackgroundColor(0xff080908);
            root.setKeepScreenOn(true);
            root.addView(face,new FrameLayout.LayoutParams(MATCH,MATCH,Gravity.CENTER));
            root.setOnClickListener(v->{cinema=false;build();});
            setContentView(root);update();return;
        }
        ScrollView scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);scroll.setFillViewport(true);
        body=box(false);
        body.setPadding(dp(22),dp(compact()?7:12),dp(22),dp(compact()?10:20));
        scroll.addView(body,new ScrollView.LayoutParams(MATCH,WRAP));
        root.addView(scroll,new FrameLayout.LayoutParams(Math.min(dp(510),getResources().getDisplayMetrics().widthPixels),MATCH,Gravity.CENTER_HORIZONTAL));
        LinearLayout header=box(true);
        ImageView mark=new ImageView(this);
        mark.setImageResource(R.drawable.mark);mark.setColorFilter(PINK);
        add(header,mark,27,27,0,0);gap(header,9);
        add(header,label("Agent 小屏",21,FG,true),0,WRAP,0,1);
        pill=button(preview?"连接帮助":"设置",SUB,FG,v->{if(preview)help();else settings();});
        pill.setMinHeight(dp(38));pill.setTextSize(13);pill.setPadding(dp(15),dp(8),dp(15),dp(8));
        add(header,pill,WRAP,WRAP,0,0);
        line(header,0);

        if(preview)add(body,new Space(this),1,0,0,1);
        int board=Math.min(width()-68,Math.min(preview?308:270,
                Math.max(preview?218:196,(int)(height()*(preview?.365:.325)))));
        if(preview && compact())board=Math.min(board,Math.max(158,height()-356));
        FrameLayout rim=new FrameLayout(this);
        GradientDrawable bezel=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff444440,0xff242522,0xff1c1d1b});
        bezel.setCornerRadius(dp(24));bezel.setStroke(dp(1),0xff44453f);rim.setBackground(bezel);
        rim.setElevation(dp(13));rim.setPadding(dp(10),dp(10),dp(10),dp(10));
        rim.addView(face,new FrameLayout.LayoutParams(MATCH,MATCH,Gravity.CENTER));
        face.setOnClickListener(v->{
            if(preview)next();
            else {cinema=true;build();toast("常亮展示中，轻触退出");}
        });
        add(body,rim,board,board,compact()?14:preview?26:22,0);
        caption=button("",0x00000000,MUTED,v->next());
        caption.setTextSize(14);caption.setMinHeight(dp(44));
        add(body,caption,WRAP,WRAP,5,0);
        if(preview)onboarding();
        else dashboard();
        setContentView(root);update();
    }
    private void onboarding() {
        add(body,new Space(this),1,0,0,1);
        center("把 Glance 放到手机桌面",compact()?22:25,FG,true,compact()?4:14);
        center("打开电脑上的 Glance 和 AgentScreen.exe\n连上同一 Wi-Fi，扫码即可连接",width()<360?13:14,MUTED,false,compact()?7:12);
        TextView scanButton=button("扫码配对",PAPER,INK,v->scan());
        scanButton.setMinHeight(dp(56));
        line(scanButton,compact()?15:26);
        line(button("粘贴配对串",SUB,FG,v->paste()),11);
        add(body,new Space(this),1,0,0,1);
    }
    private void dashboard() {
        counts=label("",14,MUTED,false);counts.setGravity(Gravity.CENTER);line(counts,2);
        LinearLayout actions=box(true);
        add(actions,button("添加到桌面",PAPER,INK,v->pin()),0,WRAP,0,1);
        gap(actions,10);
        startStop=button("",SUB,FG,v->{
            if(Monitor.display(this).data.link==Link.INVALID){scan();return;}
            if(Store.enabled(this)) Monitor.stop(this);else Monitor.start(this);
            ui.postDelayed(this::update,200);
        });
        add(actions,startStop,0,WRAP,0,1);
        line(actions,18);
        info=label("",13,MUTED,false);info.setGravity(Gravity.CENTER);
        info.setOnClickListener(v->help());line(info,15);
        rows=box(false);line(rows,8);
    }
    private void showPreview(int index){
        sample=index%Scene.values().length;
        demo=new Rotation(Snapshot.showcase(Scene.values()[sample],now()),now());
        nextPreview=now()+5800;
    }
    private void next() {
        if(preview){showPreview(sample+1);update();return;}
        Rotation r=preview?demo:Monitor.display(this);
        if(r.data.limit()<2){if(!preview){cinema=true;build();toast("常亮展示中，轻触退出");}return;}
        r.select((r.index+1)%r.data.limit(),now());
        if(!preview)ScreenWidget.refresh(this,true);
        update();
    }
    private final Runnable tick=new Runnable(){
        @Override public void run(){update();ui.postDelayed(this,400);}
    };
    private void update() {
        if(preview && now()>=nextPreview)showPreview(sample+1);
        Rotation r=preview?demo:Monitor.display(this);
        r.tick(now());
        face.bind(r,!preview && Store.hidden(this));
        if(cinema)return;
        Session s=r.current();
        Snapshot data=r.data;
        if(preview) {
            caption.setText(getString(R.string.demo,data.scene().name+"  "+(sample+1)+"/20"));
            caption.setTextColor(PAPER);return;
        }
        boolean active=data.link==Link.LIVE;
        caption.setText(active?(data.screen.off?"●  已连接    ·    小屏已关闭":data.scene()!=null && !data.scene().work()?"●  已连接    ·    "+data.scene().name:s==null?"●  已连接":"●  "+s.state.label+"    ·    "+s.duration()+
                (data.limit()>1?"    ›":"")):"●  "+data.link.label);
        caption.setTextColor(active ? (s==null?GREEN:s.state.color):data.link==Link.STOPPED?MUTED:ORANGE);
        counts.setText(getString(R.string.counts,data.count(State.WORKING),data.count(null),data.count(State.DONE)));
        startStop.setText(data.link==Link.INVALID?"重新扫码":Store.enabled(this)?"停止同步":"恢复同步");
        String tip=Monitor.channel()+"   ·   "+data.screen.label()+"   ·   在电脑端切换画面  ›";
        switch(data.link) {
            case STOPPED:tip="同步已停止，恢复后会自动更新桌面";break;
            case BRIDGE:tip="请在电脑上打开 Glance，保持同步服务运行";break;
            case INVALID:tip="配对已失效，请检查电脑并重新扫码";break;
            case PAUSED:tip="请在电脑上的 Glance 恢复同步";break;
            case LOST:case RETRY:tip=Monitor.issue().isEmpty()?"请检查电脑端和连接方式，正在重试  ›":Monitor.issue();break;
            case CONNECTING:tip="正在验证电脑连接…";break;
            default:break;
        }
        info.setText(tip);
        renderList(r);
    }
    private void renderList(Rotation r) {
        StringBuilder key=new StringBuilder().append(r.index).append(Store.hidden(this));
        for(Session s:r.data.sessions) key.append(s.id).append(s.state).append(s.title).append(s.duration())
                .append(s.detail).append(s.progress()).append(s.agents);
        if(key.toString().equals(listKey))return;
        listKey=key.toString();rows.removeAllViews();
        int pos=0;
        for(Session s:r.data.sessions) {
            int index=pos++;
            LinearLayout row=box(true);
            row.setBackground(shape(index==r.index?0xff272723:0xff1b1c1a,17,index==r.index?0xff49473e:0));
            row.setPadding(dp(16),dp(14),dp(14),dp(14));
            LinearLayout copy=box(false);copy.setGravity(Gravity.START);
            TextView name=label(s.title,16,FG,true);
            name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);
            add(copy,name,MATCH,WRAP,0,0);
            String meta=s.source+"   ·   "+s.duration()+(s.total>0?"   ·   "+s.progress()+" 步":"");
            if(s.agents>0)meta+="   ·   "+s.agents+" 个子任务";
            add(copy,label(meta,13,MUTED,false),MATCH,WRAP,5,0);
            if(!s.detail.isEmpty())add(copy,label(s.detail,14,FG,false),MATCH,WRAP,8,0);
            add(row,copy,0,WRAP,0,1);gap(row,8);
            add(row,label(s.state.label,13,s.state.color,true),WRAP,WRAP,0,0);
            row.setOnClickListener(v->{
                Rotation current=Monitor.display(this);
                int found=current.data.indexOf(s.id);
                if(found>=0 && found<current.data.limit()){
                    current.select(found,now()); ScreenWidget.refresh(this,true);update();
                }
                if(found>=0){
                    Session x=current.data.sessions.get(found);
                    dialog(x.title,x.source+"  ·  "+x.state.label+"  ·  "+x.duration()+
                        (x.project.isEmpty()?"":"\n"+x.project)+(x.total==0?"":"\n步骤  "+x.progress())+
                        (x.detail.isEmpty()?"":"\n\n"+x.detail)+(x.state.urgent()?"\n\n请回到电脑的 Agent 窗口处理。":""));
                }
            });
            add(rows,row,MATCH,WRAP,10,0);
        }
    }
    private void pin() {
        AppWidgetManager manager=AppWidgetManager.getInstance(this);
        if(manager.isRequestPinAppWidgetSupported()) {
            try { if(manager.requestPinAppWidget(ScreenWidget.component(this),null,null))return; }
            catch(IllegalStateException ignored){}
        }
        dialog("添加到桌面","长按手机桌面空白处，打开「小组件」或「小工具」，把「Agent 小屏」拖到桌面。拖宽可同时查看多个会话。");
    }
    private void help() {
        dialog("连接与画面","电脑打开 Glance 和 AgentScreen.exe，手机扫描配套程序的二维码，再添加桌面组件。配对码仅供本人使用。\n\n"+
                "同一 Wi-Fi 下扫码即可连接，无需填写 IP。若网络禁止设备互访，可在系统中配对手机和电脑，在 AgentScreen 中开启蓝牙，再扫码。连接失败时点「改用蓝牙」，或到「设置 → 连接方式」切换。\n\n"+
                "在电脑 Glance 的「我的小屏」展开「手机小组件」，选择工作、待机画面或轮播。硬件离线提示不影响手机同步。没有这一项时，可在 AgentScreen 点击「添加到 Glance」。\n\n"+
                "轻触小屏常亮展示。宽组件显示多任务列表。需要批准时，请回到电脑处理。");
    }
    private void settings() {
        String[] labels={"连接方式  ·  "+modeName(Store.prefs(this).getInt("mode",Pairing.WIFI)),
                "重新扫码配对","粘贴配对串",
                Store.prefs(this).getBoolean("motion",true)?"关闭桌面动画":"开启桌面动画",
                Store.hidden(this)?"显示小屏标题和原因":"隐藏小屏标题和原因",
                Store.alerts(this)?"关闭任务提醒":"打开任务提醒",
                "连接与画面帮助","忘记此电脑"};
        new AlertDialog.Builder(this).setTitle("小屏设置").setItems(labels,(d,i)->{
            switch(i) {
                case 4:
                    Store.prefs(this).edit().putBoolean("hide",!Store.hidden(this)).apply();
                    getSystemService(NotificationManager.class).cancel(102);
                    ScreenWidget.refresh(this,true);update();
                    toast(Store.hidden(this)?"小屏已隐藏标题，应用列表仍可查看":"已恢复显示标题");break;
                case 5:
                    if(Store.alerts(this)){setAlerts(false);break;}
                    if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},ALERTS);
                    else setAlerts(true);
                    break;
                case 1:scan();break;
                case 2:paste();break;
                case 6:help();break;
                case 3:
                    Store.prefs(this).edit().putBoolean("motion",!Store.prefs(this).getBoolean("motion",true)).apply();
                    ScreenWidget.refresh(this,true);break;
                case 0:
                    if(!Store.prefs(this).getBoolean("radio",false)){
                        dialog("开启蓝牙通道","请先在电脑的 AgentScreen 点击「开启蓝牙」，再扫描新的二维码。");
                    }else if(!Store.prefs(this).getBoolean("wifi",true)){
                        dialog("当前仅蓝牙","要改用 Wi-Fi，请让手机和电脑接入同一 Wi-Fi，再扫描电脑上的新二维码。");
                    }else choose(null);
                    break;
                case 7:
                    new AlertDialog.Builder(this).setTitle("忘记此电脑？")
                        .setMessage("将停止同步并清除手机上的凭据。下次连接需要重新扫码。")
                        .setNegativeButton("取消",null).setPositiveButton("忘记",(dialog,which)->{
                            Monitor.stop(this);Store.forget(this);ScreenWidget.refresh(this,true);build();
                        }).show();break;
            }
        }).show();
    }
    private void setAlerts(boolean enabled) {
        Store.prefs(this).edit().putBoolean("alerts",enabled).apply();
        if(!enabled)getSystemService(NotificationManager.class).cancel(102);
        toast(enabled?"收到新请求或任务完成时将发出提醒":"已关闭任务提醒");
    }
    private void scan() {
        if(verifying)return;
        if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)
            startActivityForResult(new Intent(this,ScanActivity.class),SCAN);
        else requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA);
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] result) {
        super.onRequestPermissionsResult(code,permissions,result);
        boolean ok=result.length>0 && result[0]==PackageManager.PERMISSION_GRANTED;
        if(code==CAMERA) {if(ok)scan();else paste();}
        if(code==ALERTS) {if(ok)setAlerts(true);else toast("通知权限未开启，桌面同步不受影响");}
        if(code==RADIO) {
            String codeText=pendingCode;pendingCode=null;
            int choice=pendingMode;pendingMode=-1;
            if(ok && choice>=0)connectWith(codeText,choice);
            else if(!ok && codeText!=null && !codeText.startsWith("ag2||")){
                new AlertDialog.Builder(this).setTitle("未开启蓝牙权限")
                        .setMessage("可以继续通过 Wi-Fi 连接这台电脑。")
                        .setNegativeButton("取消",null)
                        .setPositiveButton("仅 Wi-Fi",(d,i)->connectWith(codeText,Pairing.WIFI)).show();
            }else toast("使用蓝牙需要允许附近设备权限，可在小屏设置里重新选择连接方式");
        }
    }
    @Override protected void onActivityResult(int req,int code,Intent data) {
        super.onActivityResult(req,code,data);
        if(req==SCAN && code==RESULT_OK && data!=null)verify(data.getStringExtra("pair"));
    }
    private void paste() {
        if(verifying)return;
        EditText input=new EditText(this);
        input.setHint("ag1|…  /  ag2|…");input.setSingleLine(true);input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(216)});
        LinearLayout container=box(false);
        container.setPadding(dp(22),0,dp(22),0);add(container,input,MATCH,WRAP,0,0);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("粘贴配对串")
                .setMessage("请从自己的电脑复制完整配对串。配对串包含私密凭据，请勿分享。")
                .setView(container).setNegativeButton("取消",null)
                .setPositiveButton("连接",(dial,which)->verify(input.getText().toString())).create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
    }
    private void verify(String encoded) {
        if(encoded==null || verifying)return;
        String code=encoded.trim();
        if(code.startsWith("ag2|")) {
            try {
                Pairing parsed=new Pairing(code,new WiFiRoute(this));
                // A Wi-Fi scan must not be blocked by a transport picker or
                // a permission prompt for an optional Bluetooth connection.
                connectWith(parsed.encoded,parsed.hasWiFi?Pairing.WIFI:Pairing.BLUETOOTH);
            }catch(Exception e){dialog("配对串格式有误","请扫描自己电脑上的 Agent 小屏二维码。");}
        }else connectWith(code,Pairing.WIFI);
    }
    private static String modeName(int choice){
        return choice==Pairing.BLUETOOTH?"仅蓝牙":choice==Pairing.WIFI?"仅 Wi-Fi":"Wi-Fi 优先";
    }
    private void choose(String encoded){
        String[] choices={"Wi-Fi 优先，失败时用蓝牙","仅 Wi-Fi","仅蓝牙"};
        new AlertDialog.Builder(this).setTitle("连接方式")
                .setItems(choices,(d,mode)->connectWith(encoded,mode))
                .setNegativeButton("取消",null).show();
    }
    private void cancelPair(){
        attempt++;verifying=false;
        Pairing client=checking;
        if(client!=null)client.close();
    }
    private void connectWith(String encoded,int mode){
        if(mode!=Pairing.WIFI && Build.VERSION.SDK_INT>=31 && !RadioSocket.allowed(this)){
            pendingCode=encoded;pendingMode=mode;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},RADIO);return;
        }
        if(encoded==null){
            Store.prefs(this).edit().putInt("mode",mode).apply();Monitor.start(this);
            toast("已选择"+modeName(mode));return;
        }
        verifying=true;
        int ticket=++attempt;
        AlertDialog wait=new AlertDialog.Builder(this).setTitle("正在连接电脑")
                .setMessage(modeName(mode)+"  ·  正在核对电脑证书…").setNegativeButton("取消",(d,i)->cancelPair())
                .setOnCancelListener(d->cancelPair()).show();
        worker.execute(()->{
            Pairing client=null;
            String failure=null;
            boolean rejected=false;
            try {
                client=new Pairing(encoded,new WiFiRoute(this),mode);
                checking=client;
                if(ticket!=attempt){client.close();return;}
                Snapshot.parse(client.read(),now());
            } catch(Pairing.Rejected e){rejected=true;failure="配对信息或证书不匹配，请扫描电脑上的最新二维码。";}
              catch(Pairing.WrongNetwork | Pairing.RadioError e){failure=e.getMessage();}
              catch(java.net.SocketTimeoutException e){failure="连接电脑超时。请确认两台设备接入同一 Wi-Fi，电脑上的 AgentScreen 正在运行。若网络禁止设备互访，可用蓝牙，或让电脑连接手机热点后重新扫码。";}
              catch(java.net.ConnectException e){failure="暂时无法连接电脑。请打开电脑上的 AgentScreen.exe，确认两端连上同一 Wi-Fi，再扫描最新二维码。";}
              catch(Exception e){failure=client==null?"配对串格式有误。请从 AgentScreen.exe 复制完整内容。":
                     "请确认电脑端正在运行、两台设备在同一 Wi-Fi 下且允许互访，再扫描最新二维码。";}
            if(client!=null)client.close();
            checking=null;
            final String error=failure;
            final Pairing accepted=client;
            final boolean offerRadio=!rejected && mode==Pairing.WIFI && client!=null && !client.radio.isEmpty();
            ui.post(()->{
                if(ticket!=attempt || isFinishing() || isDestroyed())return;
                wait.dismiss();verifying=false;
                if(error!=null){
                    if(offerRadio)new AlertDialog.Builder(this).setTitle("Wi-Fi 未能连接").setMessage(error)
                            .setNegativeButton("取消",null)
                            .setNeutralButton("重试 Wi-Fi",(d,i)->connectWith(encoded,Pairing.WIFI))
                            .setPositiveButton("改用蓝牙",(d,i)->connectWith(encoded,Pairing.BLUETOOTH)).show();
                    else dialog("未能连接",error);
                    return;
                }
                try {Store.save(this,accepted);}
                catch(Exception e){dialog("无法保存配对","请先解锁设备，再重试。");return;}
                Monitor.start(this);build();
                if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},13);
            });
        });
    }
}
