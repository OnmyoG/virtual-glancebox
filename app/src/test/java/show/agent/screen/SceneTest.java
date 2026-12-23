package show.agent.screen;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import static show.agent.screen.Snapshot.*;

public final class SceneTest {
    private static final String BODY="{\"v\":1,\"status\":\"ok\",\"screen\":{\"source\":\"phone\",\"work\":\"buoys\",\"idle\":\"garden\",\"cpu\":[-4,32,109],\"ram\":[76]},\"sessions\":[{\"id\":\"1\",\"source\":\"codex\",\"state\":\"working\"}]}";
    @Test public void uniqueThemeIDsAndPreview(){
        assertEquals(20,Scene.values().length);
        int work=0;
        Set<String> seen=new HashSet<>();
        for(Scene s:Scene.values()){
            assertTrue(seen.add(s.key));
            assertEquals(s,Scene.parse(s.key,s.work()));
            assertEquals(s,Snapshot.showcase(s,0).scene());
            if(s.work())work++;
        }
        assertEquals(10,work);
    }
    @Test public void separateWorkStandbyAndRetry()throws Exception{
        Snapshot a=Snapshot.parse(BODY,0);
        assertEquals(Scene.BUOYS,a.scene());
        assertArrayEquals(new int[]{0,32,100},a.screen.cpu);
        assertEquals(76,a.screen.ramNow());
        Rotation r=new Rotation(a,0);r.unavailable(9000);
        assertEquals(Scene.BUOYS,r.data.scene());
        r.tick(21000);assertNull(r.data.scene());
        assertEquals(Scene.GARDEN,Snapshot.parse(BODY.replace("working","idle"),0).scene());
        assertEquals(Scene.GARDEN,Snapshot.parse(BODY.replace("\"working\"","\"done\",\"age\":28"),0).scene());
        assertEquals(Scene.BUOYS,Snapshot.parse(BODY.replace("working","waiting"),0).scene());
        assertEquals(Scene.BUOYS,Snapshot.parse(BODY.replace("working","done"),0).scene());
        Snapshot hidden=Snapshot.parse(BODY.replace("\"cpu\":","\"hidden\":true,\"cpu\":"),0);
        assertTrue(hidden.sessions.isEmpty());assertEquals(Scene.GARDEN,hidden.scene());
        assertNull(Snapshot.parse(BODY.replace("\"cpu\":","\"off\":true,\"cpu\":"),0).scene());
    }
    @Test public void unsupportedAndV1KeepClassicLayout()throws Exception{
        assertEquals(Scene.CARD,Snapshot.parse(BODY.replace("buoys","tank"),0).scene());
        JSONObject data=new JSONObject(BODY);data.remove("screen");
        assertEquals(Scene.CARD,Snapshot.parse(data.toString(),0).scene());
        assertEquals(Scene.CLOCK,new Snapshot(Link.LIVE,Collections.emptyList(),0).scene());
    }
    @Test public void changeOnlyWhenVisibleMetricsChange()throws Exception{
        Snapshot a=Snapshot.parse(BODY,0),b=Snapshot.parse(BODY.replace("109","17"),1);
        assertNotEquals(a.screen.renderKey(Scene.BUOYS),b.screen.renderKey(Scene.BUOYS));
        assertEquals(a.screen.renderKey(Scene.GARDEN),b.screen.renderKey(Scene.GARDEN));
    }
    @Test public void dualQRAndTransportRestrictions()throws Exception{
        String one="ab".repeat(32),two="0f".repeat(32);
        String full="ag2|192.168.1.15:58768|"+one+"|"+two+"||123456ABCDEF";
        String radio=full.replace("192.168.1.15:58768","");
        Pairing dual=new Pairing(full);
        assertEquals(Pairing.AUTO,dual.mode);assertTrue(dual.hasWiFi);
        Pairing bt=new Pairing(radio);
        assertEquals(Pairing.BLUETOOTH,bt.mode);assertFalse(bt.hasWiFi);
        assertThrows(Pairing.RadioError.class,bt::read);
        assertThrows(IOException.class,()->new Pairing(radio,null,Pairing.WIFI));
        assertThrows(IOException.class,()->new Pairing(full.replace("123456ABCDEF","000000000000")));
        assertThrows(IOException.class,()->new Pairing(full.replace("123456ABCDEF","01:23:45:67:89:AB")));
        assertThrows(IOException.class,()->new Pairing(full+"|redirect"));
        assertThrows(IOException.class,()->new Pairing(full.replace("192.168.1.15","9.9.9.9")));
        assertThrows(IOException.class,()->new Pairing(full.replace("ab","aG")));
        assertThrows(IOException.class,()->new Pairing(full.replace("ag2|","ag1|")));
    }
}
