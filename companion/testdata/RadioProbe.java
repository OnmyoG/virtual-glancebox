package show.agent.screen;

import java.net.Socket;
import java.net.URL;
import java.io.IOException;
import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;
import javax.imageio.ImageIO;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

public final class RadioProbe {
    private static String decode(String name)throws Exception{
        var image=ImageIO.read(new File(name));
        int w=image.getWidth(),h=image.getHeight();
        var source=new RGBLuminanceSource(w,h,image.getRGB(0,0,w,h,null,0,w));
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    }
    public static void main(String[] args)throws Exception{
        String code=decode(args[1]);
        AtomicInteger attempts=new AtomicInteger();
        Pairing.WiFi transport=new Pairing.WiFi(){
            public HttpsURLConnection open(URL url)throws IOException{
                attempts.incrementAndGet();
                throw new Pairing.WrongNetwork("Isolated Wi-Fi");
            }
            public Socket radio(String mac)throws IOException{
                if(!"001122AABBCC".equals(mac))throw new AssertionError("PC address");
                Socket serial=new Socket("127.0.0.1",Integer.parseInt(args[0]));
                return TlsPipe.connect(serial.getInputStream(),serial.getOutputStream(),serial);
            }
        };
        for(int choice:new int[]{Pairing.WIFI,Pairing.AUTO,Pairing.BLUETOOTH}){
            Pairing link=new Pairing(code,transport,choice);
            try{
                String s=link.read();
                if(choice==Pairing.WIFI || !link.overRadio() || !s.contains("fireflies") || !s.contains("codex"))
                    throw new AssertionError("Radio projection");
            }catch(Pairing.WrongNetwork e){
                if(choice!=Pairing.WIFI)throw e;
            }finally{link.close();}
        }
        if(attempts.get()!=2)throw new AssertionError("Wi-Fi choice not respected");
        String[] fields=code.split("\\|",-1);
        fields[1]="";fields[4]="";
        Pairing noLan=new Pairing(String.join("|",fields),transport);
        if(!noLan.read().contains("\"status\":\"ok\"") || !noLan.overRadio())throw new AssertionError("No LAN");
        noLan.close();
        for(int i:new int[]{2,3}){
            String[] wrong=fields.clone();
            wrong[i]=(wrong[i].startsWith("1")?"2":"1")+wrong[i].substring(1);
            Pairing client=new Pairing(String.join("|",wrong),transport);
            try{client.read();throw new AssertionError("Incorrect phone credentials accepted");}
            catch(Pairing.Rejected expected){}finally{client.close();}
        }
        System.out.println("Decoded dual QR, verified Wi-Fi priority, failover, Bluetooth-only, no network, TLS pin and token.");
    }
}
