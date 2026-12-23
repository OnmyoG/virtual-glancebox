package show.agent.screen;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;

final class Store {
    private static final String KEY="phone-link";
    static SharedPreferences prefs(Context c) {return c.getSharedPreferences("display",Context.MODE_PRIVATE);}
    static boolean paired(Context c){return prefs(c).contains(KEY);}
    static boolean hidden(Context c){return prefs(c).getBoolean("hide",false);}
    static boolean alerts(Context c){return prefs(c).getBoolean("alerts",false);}
    static boolean enabled(Context c){return paired(c) && prefs(c).getBoolean("enabled",false);}
    static void enable(Context c,boolean value){prefs(c).edit().putBoolean("enabled",value).apply();}
    static KeyStore keys() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }
    static SecretKey key() throws Exception {
        KeyStore store=keys();
        if(store.containsAlias(KEY)) return (SecretKey)store.getKey(KEY,null);
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setKeySize(256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    static void save(Context c,Pairing p) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        byte[] data=cipher.doFinal(p.encoded.getBytes(StandardCharsets.UTF_8));
        String blob=Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+"."+Base64.encodeToString(data,Base64.NO_WRAP);
        boolean saved=prefs(c).edit().putString(KEY,blob).putBoolean("enabled",true)
                .putInt("mode",p.mode).putBoolean("radio",!p.radio.isEmpty())
                .putBoolean("wifi",p.hasWiFi).commit();
        if(!saved)throw new java.io.IOException("Pairing storage unavailable");
    }
    static Pairing load(Context c) throws Exception {
        String[] pair=prefs(c).getString(KEY,"").split("\\.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(pair[0],Base64.NO_WRAP)));
        return new Pairing(new String(cipher.doFinal(Base64.decode(pair[1],Base64.NO_WRAP)),StandardCharsets.UTF_8),
                new WiFiRoute(c),prefs(c).getInt("mode",Pairing.AUTO));
    }
    static void forget(Context c) {
        prefs(c).edit().remove(KEY).remove("enabled").remove("mode").remove("radio").remove("wifi").apply();
        try {keys().deleteEntry(KEY);} catch(Exception ignored) {}
    }
}
