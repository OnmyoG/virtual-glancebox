package show.agent.screen;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Android's pinned SSLSocket requires a java.net.Socket. BluetoothSocket only
 * provides streams. Join them with a private, verified loopback socket pair.
 * Only ciphertext traverses this pipe. No HTTP server or persistent port.
 */
final class TlsPipe {
    private final Closeable channel;
    private final Socket relay;
    private final AtomicBoolean ended=new AtomicBoolean();
    private TlsPipe(Socket relay,Closeable channel) {
        this.relay=relay;this.channel=channel;
    }
    static Socket connect(InputStream fromPC,OutputStream toPC,Closeable channel) throws IOException {
        InetAddress local=InetAddress.getByAddress(new byte[]{127,0,0,1});
        Socket tls=new Socket();
        Socket peer=null;
        try(ServerSocket server=new ServerSocket(0,1,local)){
            server.setSoTimeout(1500);
            tls.setTcpNoDelay(true);
            tls.connect(new InetSocketAddress(local,server.getLocalPort()),1500);
            peer=server.accept();
            if(!peer.getRemoteSocketAddress().equals(tls.getLocalSocketAddress()) ||
                    !peer.getLocalSocketAddress().equals(tls.getRemoteSocketAddress()))throw new IOException("Loopback pair");
            peer.setTcpNoDelay(true);
            TlsPipe pipe=new TlsPipe(peer,channel);
            pipe.pump(fromPC,peer.getOutputStream());
            pipe.pump(peer.getInputStream(),toPC);
            return tls;
        }catch(IOException e){
            close(tls);close(peer);close(channel);throw e;
        }
    }
    private void pump(InputStream in,OutputStream out){
        Thread copy=new Thread(()->{
            try{
                byte[] buf=new byte[4096];
                int n;
                while((n=in.read(buf))>=0)if(n>0){out.write(buf,0,n);out.flush();}
            }catch(IOException ignored){
                // Closing either side interrupts its sibling.
            }finally{
                if(ended.compareAndSet(false,true)){ close(relay);close(channel); }
            }
        },"screen-rfcomm");
        copy.setDaemon(true);copy.start();
    }
    private static void close(Closeable target){
        if(target!=null)try{target.close();}catch(IOException ignored){}
    }
}
