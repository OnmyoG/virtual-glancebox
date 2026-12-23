package show.agent.screen;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Cross-check the actual phone TLS client and barcode decoder with a live
 * ephemeral Windows endpoint. Never print a credential or a session title.
 */
public final class PhoneProbe {
    private static String decode(String file) throws Exception {
        BufferedImage image = ImageIO.read(new File(file));
        int w = image.getWidth(), h = image.getHeight();
        int[] pixels = image.getRGB(0, 0, w, h, null, 0, w);
        RGBLuminanceSource source = new RGBLuminanceSource(w, h, pixels);
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    }

    private static void rejectMutation(String code, int index) throws Exception {
        char[] changed = code.toCharArray();
        changed[index] = changed[index] == '1' ? '0' : '1';
        try {
            new Pairing(new String(changed)).read();
            throw new AssertionError("Expected rejection");
        } catch (Pairing.Rejected expected) {
            // Correctly rejected either a different certificate or a wrong bearer.
        }
    }

    public static void main(String[] args) throws Exception {
        if ("--campus".equals(args[0])) {
            String dual = decode(args[2]), sample = decode(args[3]);
            for (int i = 3; i < args.length; i++) {
                if (!sample.equals(decode(args[i]))) throw new AssertionError("Unstable campus QR");
            }
            if(sample.split("\\|",-1).length!=4 || !dual.endsWith("||001122AABBCC"))
                throw new AssertionError("QR contains a phone lease");
            java.net.Proxy testRoute=new java.net.Proxy(java.net.Proxy.Type.HTTP,
                    new java.net.InetSocketAddress("127.0.0.1",Integer.parseInt(args[1])));
            Pairing.WiFi wifi = url -> {
                byte[] pc = java.net.InetAddress.getByName(url.getHost()).getAddress();
                if (!"30.31.68.71".equals(url.getHost()) ||
                    !Pairing.wifiInScope(new byte[]{30,31,(byte)139,22},24,pc) ||
                    !Pairing.wifiInScope(new byte[]{30,31,(byte)139,49},24,pc) ||
                    Pairing.wifiInScope(new byte[]{30,32,(byte)139,22},24,pc))
                    throw new AssertionError("Campus device mismatch");
                return (javax.net.ssl.HttpsURLConnection)url.openConnection(testRoute);
            };
            for(String qr:new String[]{sample,sample+"|30.31.139.49",dual,dual.replace("||","|30.31.139.49|")}){
                Pairing campus = new Pairing(qr,wifi,Pairing.WIFI);
                if(!campus.read().contains("\"source\":\"codex\"") || campus.overRadio() ||
                        campus.encoded.contains("30.31.139.49"))throw new AssertionError("Routed WLAN failed");
                campus.close();
            }
            System.out.println("Verified " + (args.length - 3) + " routed QR scales, new and legacy single/dual QR over loopback TLS.");
            return;
        }
        String code = decode(args[0]);
        for (String file : args) {
            if (!decode(file).equals(code)) throw new AssertionError("DPI-dependent QR encoding");
        }
        Pairing client = new Pairing(code);
        String state = client.read();
        if (!state.contains("\"source\":\"codex\"") || !client.longPolling()) {
            throw new AssertionError("Unexpected snapshot or ETag");
        }
        rejectMutation(code, code.length() - 1);
        rejectMutation(code, code.lastIndexOf('|') - 1);
        long start = System.nanoTime();
        String next = client.read();
        long elapsed = (System.nanoTime() - start) / 1_000_000L;
        if (elapsed < 9700 || elapsed > 13000 || !next.contains("\"status\":\"ok\"")) {
            throw new AssertionError("Unexpected heartbeat at " + elapsed + "ms");
        }
        System.out.println("Verified " + args.length + " QR scales, TLS pin, bearer, JSON and " + elapsed + "ms heartbeat.");
    }
}
