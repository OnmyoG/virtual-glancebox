package show.agent.screen;

import android.content.Context;
import android.net.*;
import java.io.IOException;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;

/** Check the actual Wi-Fi link on every poll. Never send a campus pairing over cellular. */
final class WiFiRoute implements Pairing.WiFi {
    private final ConnectivityManager manager;
    private final Context app;
    WiFiRoute(Context context){
        app=context.getApplicationContext();
        manager=app.getSystemService(ConnectivityManager.class);
    }
    @Override public Socket radio(String address) throws IOException {return RadioSocket.open(app,address);}

    @SuppressWarnings("deprecation")
    @Override public HttpsURLConnection open(URL url) throws IOException {
        // Pairing validates a canonical, numeric IPv4 address before this point.
        byte[] pc=InetAddress.getByName(url.getHost()).getAddress();
        boolean hasWiFi=false;
        for(Network net:manager.getAllNetworks()) {
            NetworkCapabilities caps=manager.getNetworkCapabilities(net);
            if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))continue;
            LinkProperties link=manager.getLinkProperties(net);
            if(link==null)continue;
            for(LinkAddress addr:link.getLinkAddresses()) {
                if(!(addr.getAddress() instanceof Inet4Address))continue;
                hasWiFi=true;
                if(Pairing.wifiInScope(addr.getAddress().getAddress(),addr.getPrefixLength(),pc))
                    return (HttpsURLConnection)net.openConnection(url,java.net.Proxy.NO_PROXY);
            }
        }
        if(!hasWiFi)throw new Pairing.WrongNetwork("请先让手机连上电脑所在的 Wi-Fi，然后重新扫码。");
        throw new Pairing.WrongNetwork("当前 Wi-Fi 与二维码中的网络范围不匹配。请让手机和电脑接入同一 Wi-Fi，再扫描电脑上的最新二维码。");
    }
}
