package show.agent.screen;

import static org.junit.Assert.*;
import static show.agent.screen.Snapshot.*;
import java.io.IOException;
import org.json.JSONException;
import org.junit.Test;

public class ScreenTest {
    @Test public void routedWiFiToleratesPhoneLeaseChanges(){
        byte[] pc={30,31,68,71}, phone={30,31,(byte)139,22};
        assertTrue(Pairing.wifiInScope(phone,24,pc));
        assertTrue(Pairing.wifiInScope(new byte[]{30,31,(byte)139,49},24,pc));
        assertTrue(Pairing.wifiInScope(new byte[]{30,31,68,44},24,pc));
        assertTrue(Pairing.wifiInScope(phone,16,pc));
        assertFalse(Pairing.wifiInScope(phone,24,new byte[]{30,32,1,2}));
        assertFalse(Pairing.wifiInScope(phone,24,new byte[]{31,31,1,2}));
        assertFalse(Pairing.wifiInScope(phone,0,pc));
        assertFalse(Pairing.wifiInScope(phone,32,pc));
        assertFalse(Pairing.wifiInScope(new byte[16],24,pc));
    }
    @Test public void oldAndNewCodesUseLiveWiFiOnly()throws Exception{
        String body="30.31.68.71:58768|"+"1".repeat(64)+"|"+"a".repeat(64);
        String code="ag1|"+body, legacy=code+"|30.31.139.49";
        Pairing.WiFi check=url->{
            assertEquals("30.31.68.71",url.getHost());
            throw new Pairing.WrongNetwork("no wifi");
        };
        for(String qr:new String[]{code,legacy}){
            Pairing p=new Pairing(qr,check);
            assertEquals(code,p.encoded);
            assertEquals(Pairing.WIFI,p.mode);
            assertThrows(Pairing.WrongNetwork.class,p::read);
        }
        String dual="ag2|"+body+"||001122AABBCC";
        Pairing oldDual=new Pairing(dual.replace("||","|30.31.139.49|"),check,Pairing.WIFI);
        assertEquals(dual,oldDual.encoded);
        assertEquals("001122AABBCC",oldDual.radio);
        assertThrows(Pairing.WrongNetwork.class,oldDual::read);
        assertThrows(IOException.class,()->new Pairing(code));
        assertThrows(IOException.class,()->new Pairing(legacy+".bad",check));
        assertThrows(IOException.class,()->new Pairing(code+"|30.31.139.999",check));
        assertThrows(IOException.class,()->new Pairing(code+"|30.32.139.49",check));
    }
    private static String row(String id,String state,int age) {
        return "{\"id\":\""+id+"\",\"title\":\"移动端\",\"state\":\""+state+"\",\"age\":"+age+"}";
    }
    private static Snapshot read(long when,String... rows) throws Exception {
        return Snapshot.parse("{\"v\":1,\"status\":\"ok\",\"sessions\":["+String.join(",",rows)+"]}",when);
    }
    @Test public void acceptsLiveWithoutHardware()throws Exception {
        Snapshot s=read(12,row("c","working",0));
        assertEquals(Link.LIVE,s.link);assertEquals(1,s.count(State.WORKING));
        assertEquals("移动端",s.sessions.get(0).title);
    }
    @Test public void prioritizesAndLimitsWithoutDroppingAppList()throws Exception {
        Snapshot s=read(0,row("x","done",200),row("c","working",5),row("a","error",9),
                row("b","waiting",4),row("q","question",0),row("f","working",310),
                row("g","done",0),row("h","working",1));
        assertEquals(6,s.limit());assertEquals(8,s.sessions.size());assertEquals(3,s.count(null));
        assertEquals(0,s.indexOf("a"));assertTrue(s.indexOf("c")<s.indexOf("x"));
        assertEquals(State.STALE,s.sessions.get(s.indexOf("f")).state);
        Rotation r=new Rotation(s,0);
        for(int i=0;i<6;i++){
            assertEquals(i,r.index);
            long now=14000L*(i+1);
            r.accept(new Snapshot(Link.LIVE,s.sessions,now),now);
            r.tick(now);
        }
        assertEquals(0,r.index);
    }
    @Test public void holdsAttentionAndKeepsPagePhase()throws Exception {
        Rotation r=new Rotation(read(0,row("c","working",3)),0);
        r.accept(read(4010,row("c","working",7)),4010);
        assertEquals(4010,r.age(4010));
        r.accept(read(4500,row("c","working",8),row("a","waiting",1)),4500);
        assertEquals("a",r.current().id);assertEquals(4500,r.focusAt);
        r.accept(read(4800,row("z","error",1),row("a","waiting",2)),4800);
        assertEquals("a",r.current().id);assertEquals(4500,r.focusAt);
        r.tick(18499);assertEquals("a",r.current().id);
        r.tick(18500);assertEquals("z",r.current().id);
    }
    @Test public void offlineAndPauseClearRowsImmediately()throws Exception {
        for(String status:new String[]{"offline","paused"}) {
            Snapshot s=Snapshot.parse("{\"v\":1,\"status\":\""+status+"\",\"sessions\":["+row("a","done",1)+"]}",10);
            assertTrue(s.sessions.isEmpty());assertEquals(status.equals("offline")?Link.BRIDGE:Link.PAUSED,s.link);
        }
    }
    @Test public void staleClockUsesLastSuccessfulHeartbeat()throws Exception {
        Rotation r=new Rotation(read(100,row("a","working",1)),100);
        r.unavailable(10000);assertEquals(Link.RETRY,r.data.link);assertNotNull(r.current());
        r.tick(20099);assertNotNull(r.current());r.tick(20100);
        assertEquals(Link.LOST,r.data.link);assertNull(r.current());
        r.accept(read(22000,row("a","done",0)),22000);
        assertEquals(State.DONE,r.current().state);assertEquals(Link.LIVE,r.data.link);
    }
    @Test public void invalidDataDoesNotSuggestCompletion()throws Exception {
        assertThrows(JSONException.class,()->Snapshot.parse("{}",1));
        assertThrows(JSONException.class,()->Snapshot.parse("{\"v\":2,\"status\":\"ok\"}",2));
        Snapshot s=read(0,row("dup","unrecognized",1),row("dup","working",1),row("","done",1));
        assertEquals(1,s.sessions.size());assertEquals(State.UNKNOWN,s.sessions.get(0).state);
    }
    @Test public void boundsTitleProgressAndControlCharacters()throws Exception {
        Snapshot s=read(0,"{\"id\":\"a\",\"source\":\"codex\",\"title\":\"用\\n例\\u202e"+"🍋".repeat(140)+
              "\",\"state\":\"working\",\"completed\":90,\"total\":12,\"age\":-1,\"elapsed\":3840}");
        Session a=s.sessions.get(0);
        assertEquals("12/12",a.progress());assertEquals("1h4m",a.duration());assertEquals(0,a.age);
        assertEquals(96,a.title.codePointCount(0,a.title.length()));assertFalse(a.title.contains("\n"));
        assertFalse(a.title.contains("\u202e"));assertTrue(a.title.endsWith("…"));
    }
    @Test public void onlyLocalAddressesAndExactSecrets()throws Exception {
        String keys="|"+"e".repeat(64)+"|"+"8".repeat(64);
        for(String host:new String[]{"10.12.0.16","172.17.0.1","192.168.0.51","100.88.1.12","127.0.0.1"}) {
            Pairing p=new Pairing("ag1|"+host+":58768"+keys);
            assertEquals(host,p.host);assertFalse(p.longPolling());
        }
        for(String host:new String[]{"example.com","10.1.1.1/","172.32.0.1","127.0.0.2","010.0.0.1",
                "1.1.1.1","192.168.0.256","10.1.2.3@8.8.8.8","::1","169.254.169.254"}) {
            assertThrows(IOException.class,()->new Pairing("ag1|"+host+":58768"+keys));
        }
        assertThrows(IOException.class,()->new Pairing("ag1|10.1.2.3:66000"+keys));
        assertThrows(IOException.class,()->new Pairing("ag1|10.1.2.3:58768"+keys.substring(1)));
        assertThrows(IOException.class,()->new Pairing("ag1|10.1.2.3:58768"+keys+"\nGET /"));
    }
}
