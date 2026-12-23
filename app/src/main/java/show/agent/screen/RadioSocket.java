package show.agent.screen;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.IOException;
import java.net.Socket;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Connect only to the PC named by the user's QR. No discovery or location permission. */
final class RadioSocket {
    static final UUID SERVICE=UUID.fromString("7aa62c7d-678d-4bcb-acf2-ddf34c83374e");
    private static final ScheduledExecutorService deadlines=Executors.newSingleThreadScheduledExecutor();

    static boolean allowed(Context c){
        return Build.VERSION.SDK_INT<31 || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    static Socket open(Context c,String mac) throws IOException {
        if(!allowed(c))throw new Pairing.RadioError("请为「Agent 小屏」允许附近设备权限，或选择仅 Wi-Fi。");
        BluetoothManager manager=c.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        if(adapter==null)throw new Pairing.RadioError("此设备不支持经典蓝牙，请使用 Wi-Fi。");
        BluetoothSocket channel=null;
        try{
            if(!adapter.isEnabled())throw new Pairing.RadioError("请先打开手机蓝牙。");
            StringBuilder b=new StringBuilder(mac);
            for(int i=10;i>0;i-=2)b.insert(i,':');
            BluetoothDevice pc=adapter.getRemoteDevice(b.toString());
            if(pc.getBondState()!=BluetoothDevice.BOND_BONDED)
                throw new Pairing.RadioError("手机还没有和这台电脑配对。请在系统蓝牙设置里配对电脑，再扫码连接。");
            channel=pc.createRfcommSocketToServiceRecord(SERVICE);
            BluetoothSocket active=channel;
            ScheduledFuture<?> timeout=deadlines.schedule(()->{
                try{active.close();}catch(IOException ignored){}
            },12,TimeUnit.SECONDS);
            try {channel.connect();} finally {timeout.cancel(false);}
            return TlsPipe.connect(channel.getInputStream(),channel.getOutputStream(),channel);
        }catch(IOException | SecurityException e){
            if(channel!=null)try{channel.close();}catch(IOException ignored){}
            if(e instanceof Pairing.RadioError)throw (Pairing.RadioError)e;
            throw new Pairing.RadioError("无法建立蓝牙连接。请确认电脑已启用「蓝牙通道」，两端已配对且在附近。");
        }
    }
}
