package show.agent.screen;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.*;
import static show.agent.screen.Snapshot.*;

/** Run in a throwaway emulator. Only the debug/test build contains this entry point. */
public class DeviceChecks extends Instrumentation {
    private Bundle options;
    @Override public void onCreate(Bundle args){super.onCreate(args);options=args;start();}
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Context c=getTargetContext();
            if(options!=null && options.containsKey("lab")){
                result.putString("checks",RadioLab.run(c,options));
                finish(Activity.RESULT_OK,result);
                return;
            }
            String sample="ag1|192.168.10.2:58768|"+hex('1')+"|"+hex('2');
            BitMatrix m=new QRCodeWriter().encode(sample,BarcodeFormat.QR_CODE,420,420);
            byte[] y=new byte[420*420];
            for(int j=0;j<420;j++)for(int i=0;i<420;i++)y[j*420+i]=(byte)(m.get(i,j)?0:255);
            String decoded=ScanActivity.decode(new PlanarYUVLuminanceSource(y,420,420,0,0,420,420,false));
            if(!sample.equals(decoded))throw new AssertionError("QR roundtrip");
            Panel panel=new Panel(c);
            Rotation r=new Rotation(Snapshot.demo(0),0);
            int unit=360;
            Bitmap grid=Bitmap.createBitmap(3*unit+96,2*unit+72,Bitmap.Config.ARGB_8888);
            Canvas out=new Canvas(grid);out.drawColor(0xff292a27);
            for(int i=0;i<6;i++) {
                r.select(i,0);
                Bitmap tile=panel.bitmap(r,480,false,unit,false,false);
                out.drawBitmap(tile,24+(unit+24)*(i%3),24+(unit+24)*(i/3),null);
                if(i==0) save(c,"preview.png",panel.bitmap(r,480,false,480,false,false));
                if(r.current().state.urgent()) {
                    Bitmap second=panel.bitmap(r,4000,false,unit,false,false);
                    if(tile.sameAs(second))throw new AssertionError("Missing explanation page");
                }
                Bitmap hidden=panel.bitmap(r,480,true,unit,false,false);
                if(hidden.sameAs(tile))throw new AssertionError("Missing private display");
            }
            save(c,"states.png",grid);
            themes(c,panel);
            for(Link l:Link.values()) {
                r=new Rotation(Snapshot.empty(l,0),0);
                panel.bitmap(r,24000,false,360,true,false);
            }
            result.putString("checks","OK - QR decoder, 6 states, privacy, detail pages, 20 themes, launcher pixel budget");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable t) {
            result.putString("error",t.toString());finish(Activity.RESULT_CANCELED,result);
        }
    }
    private static void themes(Context c,Panel panel)throws IOException{
        int tile=312,gap=18,row=tile+68;
        Bitmap grid=Bitmap.createBitmap(4*(tile+gap)+gap,row*5+80,Bitmap.Config.ARGB_8888);
        Canvas dst=new Canvas(grid);dst.drawColor(0xff151715);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setTypeface(Panel.font(c,true));
        p.setTextSize(34);p.setColor(Panel.PAPER);
        dst.drawText("Agent 小屏     /     20 个主题",gap+4,47,p);
        p.setColor(0xffaaa99d);p.setTextSize(23);p.setTextAlign(Paint.Align.RIGHT);
        dst.drawText("Android    ·    示例数据",grid.getWidth()-gap-4,46,p);
        p.setTextAlign(Paint.Align.LEFT);
        for(Scene s:Scene.values()){
            int i=s.ordinal(),left=gap+(tile+gap)*(i%4),top=76+row*(i/4);
            Rotation r=new Rotation(Snapshot.showcase(s,0),0);
            if(r.data.scene()!=s)throw new AssertionError("Scene choice "+s);
            Bitmap b=panel.bitmap(r,960,false,tile,false,false);
            dst.drawBitmap(b,left,top,null);
            p.setTextSize(24);p.setColor(0xffeeebdc);
            dst.drawText(s.name,left+5,top+tile+36,p);
            p.setTextSize(19);p.setColor(s.work()?Panel.PINK:Panel.GREEN);p.setTextAlign(Paint.Align.RIGHT);
            dst.drawText(s.work()?"工作":"待机",left+tile-5,top+tile+35,p);p.setTextAlign(Paint.Align.LEFT);
            if(s.motion() && b.sameAs(panel.bitmap(r,1920,false,tile,false,false)) && s!=Scene.GLOW)
                throw new AssertionError("Missing animation "+s);
            r.select(1,0);panel.bitmap(r,0,false,216,false,true);panel.bitmap(r,2010,true,216,false,false);
            if(s==Scene.FIREFLIES || s==Scene.TANK)save(c,s.key+".png",b);
        }
        for(boolean wide:new boolean[]{true,false})for(int width:new int[]{320,480,720,1080,1440}){
            int side=ScreenWidget.animationSide(width,2*width,wide,500);
            if(side*side*8*(wide?2:1)>width*width*2)throw new AssertionError("launcher budget");
        }
        save(c,"themes.png",grid);
    }
    private static String hex(char ch){return new String(new char[64]).replace('\0',ch);}
    private static void save(Context c,String name,Bitmap b) throws IOException {
        try(FileOutputStream out=new FileOutputStream(new File(c.getCacheDir(),name))) {
            if(!b.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("PNG");
        }
    }
}
