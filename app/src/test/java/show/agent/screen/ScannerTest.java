package show.agent.screen;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ScannerTest {
    private static int luma(BitMatrix m, int x, int y) {
        return x>=0 && x<m.getWidth() && y>=0 && y<m.getHeight() && m.get(x,y)?16:235;
    }
    // Bilinear resampling of a code on a bright monitor with fractional scaling.
    // Preserves the placement and softness of the API 26 camera regression,
    // without using a captured image or real pairing credentials.
    private static PlanarYUVLuminanceSource projected(String code) throws Exception {
        BitMatrix m=new QRCodeWriter().encode(code,BarcodeFormat.QR_CODE,250,250,
                Collections.singletonMap(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.M));
        byte[] pixels=new byte[720*720];
        for(int y=0;y<720;y++)for(int x=0;x<720;x++){
            double u=(x-360)/2.22+125,v=(y-264)/2.22+125;
            int i=(int)Math.floor(u),j=(int)Math.floor(v);
            double a=u-i,b=v-j;
            pixels[720*y+x]=(byte)(luma(m,i,j)*(1-a)*(1-b)+luma(m,i+1,j)*a*(1-b)
                    +luma(m,i,j+1)*(1-a)*b+luma(m,i+1,j+1)*a*b);
        }
        return new PlanarYUVLuminanceSource(pixels,720,720,0,0,720,720,false);
    }
    @Test public void cameraDecodesBothFormatsOnBrightScreens() throws Exception {
        String pin="a".repeat(64),token="b".repeat(64);
        String code="ag1|127.0.0.1:58773|"+pin+"|"+token;
        assertEquals(code,ScanActivity.decode(projected(code)));
        String dual="ag2|127.0.0.1:58773|"+pin+"|"+token+"||123456ABCDEF";
        assertEquals(dual,ScanActivity.decode(projected(dual)));
    }
    @Test public void emptyFrameReturnsNoCode(){
        byte[] blank=new byte[320*320];
        Arrays.fill(blank,(byte)235);
        assertThrows(ReaderException.class,()->ScanActivity.decode(
                new PlanarYUVLuminanceSource(blank,320,320,0,0,320,320,false)));
    }
}
