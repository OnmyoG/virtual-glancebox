package show.agent.screen;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** The QR is a private pairing secret. Trust only that exact PC leaf certificate. */
final class Pairing {
    private static final Pattern FORMAT=Pattern.compile(
            "ag1\\|([0-9]{1,3}(?:\\.[0-9]{1,3}){3}):([1-9][0-9]{0,4})\\|([a-f0-9]{64})\\|([a-f0-9]{64})(?:\\|([0-9]{1,3}(?:\\.[0-9]{1,3}){3}))?");
    static final int AUTO=0,WIFI=1,BLUETOOTH=2;
    interface WiFi {
        HttpsURLConnection open(URL url) throws IOException;
        default Socket radio(String mac) throws IOException { throw new RadioError("没有可用的蓝牙连接"); }
    }
    static final class RadioError extends IOException {
        RadioError(String s){super(s);}
    }
    static final class WrongNetwork extends IOException {
        WrongNetwork(String reason){super(reason);}
    }
    private final WiFi wifi;
    private final WiFi route;
    final String radio;
    final boolean hasWiFi;
    final int mode;
    private SSLSocket stream;
    private volatile Socket tunnel;
    private volatile boolean closed, usingRadio;
    private long checkWiFi;
    final String host, encoded;
    private final String token;
    private final byte[] pin;
    private final URL url;
    private final SSLSocketFactory sockets;
    // Only used by the monitor's single worker. The first request always returns immediately.
    private String revision;

    Pairing(String string) throws IOException,GeneralSecurityException {
        this(string,null);
    }
    // A self-signed PC identity has no system CA. Only the out-of-band QR pin may authorize it.
    Pairing(String string, WiFi route) throws IOException,GeneralSecurityException {
        this(string,route,AUTO);
    }
    @SuppressWarnings("CustomX509TrustManager")
    Pairing(String string, WiFi route,int choice) throws IOException,GeneralSecurityException {
        if(string==null || string.length()>216 || choice<AUTO || choice>BLUETOOTH) throw new IOException("Format");
        String source=string.trim();
        this.route=route;
        String packet=source;
        if(source.startsWith("ag2|")){
            String[] fields=source.split("\\|",-1);
            if(fields.length!=6 || !fields[5].matches("[A-F0-9]{12}") || fields[5].equals("000000000000"))
                throw new IOException("Radio");
            radio=fields[5];
            hasWiFi=!fields[1].isEmpty();
            // The placeholder is parsed for the common credential fields only.
            // No TCP connection can be made when hasWiFi is false.
            if(!hasWiFi && !fields[4].isEmpty()) throw new IOException("Host");
            packet="ag1|"+(hasWiFi?fields[1]:"127.0.0.1:1")+"|"+fields[2]+"|"+fields[3]+
                    (fields[4].isEmpty()?"":"|"+fields[4]);
        }else {radio="";hasWiFi=true;}
        if((choice==BLUETOOTH && radio.isEmpty()) || (choice==WIFI && !hasWiFi))throw new IOException("Mode");
        mode=!hasWiFi?BLUETOOTH:radio.isEmpty()?WIFI:choice;
        Matcher m=FORMAT.matcher(packet);
        if(!m.matches()) throw new IOException("Format");
        host=m.group(1);
        String[] segments=host.split("\\.");
        for(String s:segments) {
            if((s.length()>1 && s.charAt(0)=='0') || Integer.parseInt(s)>255) throw new IOException("Host");
        }
        int a=Integer.parseInt(segments[0]), b=Integer.parseInt(segments[1]);
        boolean basic=a==10 || (a==192 && b==168) || (a==172 && b>=16 && b<=31) ||
                (a==100 && b>=64 && b<=127) || host.equals("127.0.0.1");
        if(!basic && (route==null || a==0 || a==127 || a>=224 || a==169 && b==254))
            throw new IOException("Local network only");
        // The optional old field described the phone's last DHCP lease.
        // Accept old credentials, but never use or re-save that lease.
        String oldPhone=m.group(5);
        if(oldPhone!=null){
            if(basic || !oldPhone.startsWith(a+"."+b+"."))throw new IOException("Invalid Wi-Fi pair");
            for(String s:oldPhone.split("\\.")){
                if((s.length()>1 && s.charAt(0)=='0') || Integer.parseInt(s)>255)throw new IOException("Invalid Wi-Fi pair");
            }
            encoded=radio.isEmpty()?packet.substring(0,m.start(5)-1):
                    "ag2|"+host+":"+m.group(2)+"|"+m.group(3)+"|"+m.group(4)+"||"+radio;
        }else encoded=source;
        wifi=basic?null:route;
        int port=Integer.parseInt(m.group(2));
        if(port>65535) throw new IOException("Port");
        url=new URL("https",host,port,"/v1/snapshot");
        pin=new byte[32];
        for(int i=0;i<32;i++) pin[i]=(byte)Integer.parseInt(m.group(3).substring(i*2,i*2+2),16);
        token=m.group(4);
        SSLContext tls=SSLContext.getInstance("TLS");
        tls.init(null,new TrustManager[]{new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] c,String type) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] c,String type) throws CertificateException {
                if(c==null || c.length==0 || !matches(c[0])) throw new CertificateException("PC identity");
                c[0].checkValidity();
            }
        }},null);
        sockets=tls.getSocketFactory();
    }
    private boolean matches(X509Certificate c) {
        try {return MessageDigest.isEqual(pin,MessageDigest.getInstance("SHA-256").digest(c.getEncoded()));}
        catch(GeneralSecurityException e) {return false;}
    }

    static final class Rejected extends IOException {}
    String read() throws IOException {
        if(closed)throw new IOException("Closed");
        if(mode!=BLUETOOTH && hasWiFi && (!usingRadio || System.nanoTime()>=checkWiFi)) {
            try {
                String reply=readWiFi();
                usingRadio=false;
                closeRadio();
                return reply;
            } catch(Rejected e) {
                closeRadio();throw e;
            } catch(IOException e) {
                if(mode!=AUTO || radio.isEmpty())throw e;
                revision=null;
                checkWiFi=System.nanoTime()+60_000_000_000L;
            }
        }
        try {
            String body=readRadio();
            usingRadio=true;
            return body;
        } catch(IOException e) {
            usingRadio=false;
            closeRadio();
            if(e instanceof RadioError || e instanceof Rejected)throw e;
            if(e instanceof SSLHandshakeException || e instanceof SSLPeerUnverifiedException)throw new Rejected();
            throw new RadioError("蓝牙连接中断。请在两端的系统设置里配对，确认电脑已启用蓝牙通道。");
        }
    }
    private String readRadio() throws IOException {
        if(route==null || radio.isEmpty())throw new RadioError("没有蓝牙地址，请打开电脑的蓝牙通道再扫码。");
        if(stream==null){
            Socket raw=route.radio(radio);
            tunnel=raw;
            if(closed){raw.close();throw new IOException("Closed");}
            raw.setSoTimeout(16000);
            stream=(SSLSocket)sockets.createSocket(raw,"agent-screen.local",0,true);
            stream.setSoTimeout(16000);
            stream.startHandshake();
            if(!matches((X509Certificate)stream.getSession().getPeerCertificates()[0]))throw new Rejected();
            byte[] secret=new byte[32];
            for(int i=0;i<secret.length;i++)secret[i]=(byte)Integer.parseInt(token.substring(2*i,2*i+2),16);
            try {stream.getOutputStream().write(secret);} finally {java.util.Arrays.fill(secret,(byte)0);}
        }
        OutputStream out=stream.getOutputStream();
        out.write(1); out.flush();
        DataInputStream in=new DataInputStream(stream.getInputStream());
        int n=in.readInt();
        if(n==0)throw new Rejected();
        if(n<0 || n>192*1024)throw new IOException("Length");
        byte[] body=new byte[n];in.readFully(body);
        return new String(body,StandardCharsets.UTF_8);
    }
    private void closeRadio() {
        Socket socket=tunnel;tunnel=null;
        if(socket!=null)try{socket.close();}catch(IOException ignored){}
        if(stream!=null)try{stream.close();}catch(IOException ignored){}
        stream=null;
    }
    void close(){
        closed=true;
        Socket socket=tunnel;
        if(socket!=null)try{socket.close();}catch(IOException ignored){}
    }
    boolean overRadio(){return usingRadio;}
    private String readWiFi() throws IOException {
        HttpsURLConnection http=wifi==null?(HttpsURLConnection)url.openConnection(Proxy.NO_PROXY):wifi.open(url);
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setSSLSocketFactory(sockets);
        http.setHostnameVerifier((name,session)->{
            try {
                return host.equals(name) && matches((X509Certificate)session.getPeerCertificates()[0]);
            } catch(SSLPeerUnverifiedException e) {return false;}
        });
        http.setConnectTimeout(3500);
        http.setReadTimeout(revision==null?4500:13500);
        if(revision!=null)http.setRequestProperty("If-None-Match",revision);
        http.setRequestProperty("Authorization","Bearer "+token);
        http.setRequestProperty("Accept","application/json");
        try {
            int code=http.getResponseCode();
            if(code==401 || code==403) throw new Rejected();
            if(code!=200) throw new IOException("Status");
            try(InputStream stream=http.getInputStream(); ByteArrayOutputStream output=new ByteArrayOutputStream()) {
                byte[] buf=new byte[4096];
                int n;
                while((n=stream.read(buf))!=-1) {
                    if(output.size()+n>192*1024) throw new IOException("Length");
                    output.write(buf,0,n);
                }
                String tag=http.getHeaderField("ETag");
                revision=tag!=null && tag.matches("\"[0-9a-f]{32}\"")?tag:null;
                return new String(output.toByteArray(),StandardCharsets.UTF_8);
            }
        } catch(SSLPeerUnverifiedException|SSLHandshakeException e) {
            throw new Rejected();
        } finally {http.disconnect();}
    }
    boolean longPolling() {return usingRadio || revision!=null;}

    // Matches the PC's wifiPeers scope for routed WLANs. The QR pin still
    // authenticates the PC before any credential is sent.
    static boolean wifiInScope(byte[] phone,int prefix,byte[] pc) {
        return phone.length==4 && pc.length==4 && prefix>=16 && prefix<=30 &&
                phone[0]==pc[0] && phone[1]==pc[1];
    }
}
