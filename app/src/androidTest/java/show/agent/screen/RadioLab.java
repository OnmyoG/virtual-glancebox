package show.agent.screen;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.Context;
import android.os.Bundle;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Test APK only. Runs on two disposable local emulators, never in the shipped app.
 * One Android radio supplies an RFCOMM hop to the isolated Go test service.
 * Only the authenticated TLS byte stream crosses that hop. */
@SuppressLint("MissingPermission")
final class RadioLab {
    static String run(Context c,Bundle args)throws Exception{
        BluetoothAdapter adapter=c.getSystemService(BluetoothManager.class).getAdapter();
        if(adapter==null || !adapter.isEnabled())throw new IOException("Emulated radio missing");
        if("pair".equals(args.getString("lab"))){
            BluetoothDevice peer=adapter.getRemoteDevice(args.getString("address"));
            if(peer.getBondState()!=BluetoothDevice.BOND_BONDED && !peer.createBond())throw new IOException("No pairing request");
            long timeout=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
            while(peer.getBondState()!=BluetoothDevice.BOND_BONDED && System.nanoTime()<timeout)Thread.sleep(500);
            if(peer.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException("Not paired");
            return "Emulator radios paired";
        }
        if("peer".equals(args.getString("lab"))){
            try(BluetoothServerSocket service=adapter.listenUsingRfcommWithServiceRecord("Agent Screen",RadioSocket.SERVICE)){
                int count=0;
                while(count<8){
                    try(BluetoothSocket b=service.accept(180000);Socket pc=new Socket("127.0.0.1",58771)){
                        pc.setTcpNoDelay(true);
                        Thread upstream=new Thread(()->{
                            try{pipe(b.getInputStream(),pc.getOutputStream());}
                            catch(IOException ignored){}finally{try{pc.close();}catch(Exception ignored){}}
                        });
                        upstream.setDaemon(true);upstream.start();
                        try{pipe(pc.getInputStream(),b.getOutputStream());}catch(IOException ignored){}
                        count++;
                    }
                }
                return "Emulator peer completed "+count+" connections";
            }
        }
        String code;
        try(BufferedReader file=new BufferedReader(new InputStreamReader(
                c.openFileInput("emulator.code"),StandardCharsets.UTF_8))){code=file.readLine();}
        if(!code.startsWith("ag2||") && !code.startsWith("ag1|127.0.0.1:") && !code.startsWith("ag2|127.0.0.1:"))
            throw new IOException("Only local emulator test codes");
        int choice=args.getString("lab").equals("wifi")?Pairing.WIFI:
                args.getString("lab").equals("auto")?Pairing.AUTO:Pairing.BLUETOOTH;
        Pairing pairing=new Pairing(code,new WiFiRoute(c),choice);
        try{
            Snapshot reply=Snapshot.parse(pairing.read(),0);
            if(reply.link!=Snapshot.Link.LIVE || (choice!=Pairing.WIFI && !pairing.overRadio()))
                throw new IOException("Invalid projection or transport");
            if(args.containsKey("save"))Store.save(c,pairing);
            return "Android "+(pairing.overRadio()?"RFCOMM":"HTTPS")+" + TLS OK, scene "+reply.screen.work.key+" / "+reply.screen.idle.key;
        }finally{pairing.close();c.deleteFile("emulator.code");}
    }
    private static void pipe(InputStream in,OutputStream out)throws IOException{
        byte[] buffer=new byte[3072];
        int n;
        while((n=in.read(buffer))>=0){out.write(buffer,0,n);out.flush();}
    }
}
