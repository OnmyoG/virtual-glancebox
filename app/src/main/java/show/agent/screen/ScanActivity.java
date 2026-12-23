package show.agent.screen;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.hardware.Camera;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.Comparator;
import java.util.concurrent.*;

/** Offline QR decoding, including on devices without Google Play Services. */
@SuppressWarnings("deprecation")
public final class ScanActivity extends Activity implements SurfaceHolder.Callback {
    private Camera camera;
    private SurfaceView view;
    private TextView hint;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private boolean active;
    private int width,height;
    static String decode(LuminanceSource luminance) throws ReaderException {
        try {
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(luminance))).getText();
        } catch(ReaderException localThresholdFailed) {
            // A backlit PC screen can be almost uniformly bright. Local thresholds
            // sometimes split a blurred finder pattern that a global cutoff preserves.
            return new QRCodeReader().decode(new BinaryBitmap(new GlobalHistogramBinarizer(luminance))).getText();
        }
    }
    private int dp(int d){return Math.round(d*getResources().getDisplayMetrics().density);}
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        FrameLayout frame=new FrameLayout(this);
        view=new SurfaceView(this);
        view.getHolder().addCallback(this);
        frame.addView(view,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        View mask=new View(this){
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                p.setStyle(Paint.Style.FILL);
                int w=getWidth(),h=getHeight(),edge=(int)(Math.min(w,h)*.7f);
                int l=(w-edge)/2,t=(h-edge)/2;
                p.setColor(0x99000000);
                canvas.drawRect(0,0,w,t,p);canvas.drawRect(0,t+edge,w,h,p);
                canvas.drawRect(0,t,l,t+edge,p);canvas.drawRect(l+edge,t,w,t+edge,p);
                p.setStyle(Paint.Style.STROKE);p.setColor(Panel.PAPER);p.setStrokeWidth(dp(2));
                canvas.drawRoundRect(l,t,l+edge,t+edge,dp(12),dp(12),p);
            }
        };
        frame.addView(mask,new FrameLayout.LayoutParams(-1,-1));
        hint=new TextView(this);hint.setGravity(Gravity.CENTER);hint.setTextColor(Panel.PAPER);
        hint.setTextSize(17);hint.setText("对准电脑上的配对二维码");
        FrameLayout.LayoutParams title=new FrameLayout.LayoutParams(-1,dp(60),Gravity.TOP);
        title.topMargin=dp(40);
        frame.addView(hint,title);
        Button back=new Button(this);back.setText("取消");back.setOnClickListener(v->finish());
        FrameLayout.LayoutParams b=new FrameLayout.LayoutParams(dp(124),dp(54),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        b.bottomMargin=dp(40);
        frame.addView(back,b);
        setContentView(frame);
    }
    @Override protected void onResume(){super.onResume();active=true;open();}
    @Override protected void onPause(){active=false;close();super.onPause();}
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    @Override public void surfaceCreated(SurfaceHolder holder){open();}
    @Override public void surfaceChanged(SurfaceHolder holder,int fmt,int w,int h){}
    @Override public void surfaceDestroyed(SurfaceHolder holder){close();}
    private void close() {
        Camera old=camera;camera=null;
        if(old!=null){old.setPreviewCallback(null);old.release();}
    }
    private void open() {
        if(!active || camera!=null || !view.getHolder().getSurface().isValid())return;
        try {
            int id=0;
            Camera.CameraInfo info=new Camera.CameraInfo();
            for(int i=0;i<Camera.getNumberOfCameras();i++) {
                Camera.getCameraInfo(i,info);
                if(info.facing==Camera.CameraInfo.CAMERA_FACING_BACK){id=i;break;}
            }
            Camera.getCameraInfo(id,info);
            camera=Camera.open(id);
            Camera.Parameters params=camera.getParameters();
            Camera.Size size=params.getSupportedPreviewSizes().stream()
                    .min(Comparator.comparingInt(x->Math.abs(x.width*x.height-1280*720))).get();
            width=size.width;height=size.height;
            params.setPreviewSize(width,height);
            params.setPreviewFormat(ImageFormat.NV21);
            if(params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            camera.setParameters(params);
            int rotation=getWindowManager().getDefaultDisplay().getRotation()*90;
            int degrees=(info.orientation-rotation+360)%360;
            camera.setDisplayOrientation(degrees);
            int w=degrees%180==0?width:height, h=degrees%180==0?height:width;
            View parent=(View)view.getParent();
            float scale=Math.max((float)parent.getWidth()/w,(float)parent.getHeight()/h);
            view.setLayoutParams(new FrameLayout.LayoutParams(Math.round(w*scale),Math.round(h*scale),Gravity.CENTER));
            camera.setPreviewDisplay(view.getHolder());camera.startPreview();sample();
        } catch(Exception e) {
            close();hint.setText("相机不可用，请返回粘贴配对串");
        }
    }
    private void sample() {
        if(camera==null || !active)return;
        final Camera owner=camera;
        final int w=width,h=height;
        try {
            owner.setOneShotPreviewCallback((bytes,source)->{
                if(owner!=camera || !active)return;
                worker.execute(()->{
                    String value=null;
                    try {
                        int size=Math.min(w,h);
                        value=decode(new PlanarYUVLuminanceSource(bytes,w,h,(w-size)/2,(h-size)/2,size,size,false));
                    } catch(Exception ignored){}
                    final String decoded=value;
                    runOnUiThread(()->{
                        if(owner!=camera || !active)return;
                        if(decoded!=null && (decoded.startsWith("ag1|") || decoded.startsWith("ag2|"))) {
                            active=false;
                            setResult(RESULT_OK,new Intent().putExtra("pair",decoded));finish();
                        } else {
                            if(decoded!=null)hint.setText(R.string.wrong_qr);
                            view.postDelayed(this::sample,180);
                        }
                    });
                });
            });
        } catch(RuntimeException e){hint.setText("相机不可用，请返回后重试");}
    }
}
