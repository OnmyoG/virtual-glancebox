package show.agent.screen;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Arrays;
import static show.agent.screen.Snapshot.*;

/** Scene names are the desktop's public work_now / standby_now values. */
enum Scene {
    FIREFLIES("fireflies","萤火虫"), BUOYS("buoys","浮标"), STORM("storm","Agent 天气"),
    SAND("sand","流沙"), BOXES("boxes","推箱子"), STREAM("stream","代码流"),
    DESK("desk","工作台"), POSTER("poster","海报"), GLOW("glow","余光"), CARD("card","对话卡片"),
    TANK("tank","鱼缸"), GARDEN("garden","花园"), SKY("sky","天空"), LAVA("lava","熔岩灯"),
    RAIN("rain","代码雨"), SYSTEM("system","系统状态"), CLOCK("clock","时钟"), WORDS("words","文字钟"),
    QUOTA("quota","订阅额度表"), POWER("power","电源");

    final String key,name;
    Scene(String key,String name){this.key=key;this.name=name;}
    boolean work(){return ordinal()<=CARD.ordinal();}
    boolean motion(){return this!=DESK && this!=SYSTEM && this!=CARD && this!=QUOTA;}
    static Scene parse(String value,boolean work) {
        for(Scene s:values())if(s.work()==work && s.key.equals(value))return s;
        return work?CARD:CLOCK;
    }
}

final class DisplayConfig {
    static final DisplayConfig LEGACY=new DisplayConfig(null);
    final Scene work,idle;
    final String source;
    final boolean hidden,off,remaining,charging;
    final int charge,used,resetHours,done,minutes;
    final int[] cpu,ram;
    DisplayConfig(JSONObject raw){
        JSONObject o=raw==null?new JSONObject():raw;
        work=Scene.parse(o.optString("work"),true);idle=Scene.parse(o.optString("idle"),false);
        source=o.optString("source","legacy");
        hidden=o.optBoolean("hidden");off=o.optBoolean("off");
        remaining=o.optBoolean("remaining");charging=o.optBoolean("charging");
        charge=percent(o.optInt("charge",-1));used=percent(o.optInt("used",-1));
        resetHours=Math.max(0,Math.min(744,o.optInt("resetHours")));
        done=Math.max(0,Math.min(99999,o.optInt("done")));
        minutes=Math.max(0,Math.min(99999,o.optInt("minutes")));
        cpu=series(o.optJSONArray("cpu"));ram=series(o.optJSONArray("ram"));
    }
    // Do not regenerate eight images for a metric that the current scene
    // doesn't display. In particular an idle aquarium ignores CPU samples.
    int renderKey(Scene visible){
        if(off)return -1;
        if(visible==null)return 0;
        switch(visible){
            case SYSTEM:return 31*Arrays.hashCode(cpu)+Arrays.hashCode(ram);
            case LAVA:return cpuNow();
            case DESK:case POSTER:case BUOYS:return 101*cpuNow()+ramNow();
            case TANK:case GARDEN:return done;
            case SAND:return minutes;
            case POWER:return charge*2+(charging?1:0);
            case QUOTA:return (used*2+(remaining?1:0))*1000+resetHours;
            default:return 0;
        }
    }
    private static int percent(int v){return v>=0 && v<=100?v:-1;}
    private static int[] series(JSONArray a){
        if(a==null)return new int[0];
        int n=Math.min(45,a.length());
        int[] out=new int[n];
        for(int i=0;i<n;i++)out[i]=Math.min(100,Math.max(0,a.optInt(a.length()-n+i)));
        return out;
    }
    int cpuNow(){return cpu.length==0?-1:cpu[cpu.length-1];}
    int ramNow(){return ram.length==0?-1:ram[ram.length-1];}
    Scene shown(Snapshot data){
        if(data.link!=Link.LIVE && data.link!=Link.RETRY && data.link!=Link.DEMO)return null;
        if(off)return null;
        if(!hidden) {
            for(Session s:data.sessions){
                if(s.state.urgent() || s.state==State.WORKING || s.state==State.STALE ||
                        s.state==State.UNKNOWN || (s.state==State.DONE && s.age<20))return work;
            }
        }
        return idle;
    }
    String label(){
        if(off)return "小屏已关闭";
        if(hidden)return "仅待机 · "+idle.name;
        return work.name+" / "+idle.name;
    }
    static DisplayConfig example(Scene s) {
        try{
            JSONObject o=new JSONObject().put("source","demo").put("work",s.work()?s.key:"fireflies")
                    .put("idle",s.work()?"tank":s.key).put("hidden",!s.work())
                    .put("charge",78).put("charging",true).put("used",37).put("resetHours",68)
                    .put("done",6).put("minutes",132);
            JSONArray cpu=new JSONArray(),mem=new JSONArray();
            for(int i=0;i<45;i++){
                cpu.put((int)(45+18*Math.sin(i*.57)+14*Math.cos(i*.27)+6*Math.cos(i*2.3)));
                mem.put((int)(55+.35*i+4*Math.sin(i*.45)));
            }
            o.put("cpu",cpu).put("ram",mem);
            return new DisplayConfig(o);
        }catch(org.json.JSONException impossible){throw new AssertionError(impossible);}
    }
}
