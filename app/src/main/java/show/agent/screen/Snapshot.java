package show.agent.screen;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** A read-only, phone-sized projection. No commands, tool output or conversation history. */
final class Snapshot {
    enum Link {
        UNPAIRED("未连接"), CONNECTING("连接中"), LIVE("已连接"), RETRY("重连中"),
        LOST("连接中断"), INVALID("请重新配对"), BRIDGE("Glance 离线"),
        PAUSED("电脑已暂停"), STOPPED("已停止"), DEMO("效果预览");
        final String label;
        Link(String label) { this.label=label; }
    }

    enum State {
        WAITING("等你批准",0xffff8709,"your","turn."),
        QUESTION("有问题问你",0xfffec5fb,"over","to you."),
        ERROR("需要检查",0xffff884c,"check","in."),
        DONE("已完成",0xffabff84,"all","set."),
        WORKING("进行中",0xffe878d0,"on","it."),
        STALE("没有动静",0xffffe0a8,"still","there?"),
        IDLE("空闲",0xffffe0a8,"all","quiet."),
        UNKNOWN("状态未知",0xffc2c0b3,"not","sure.");
        final String label, first, second;
        final int color;
        State(String label,int color,String first,String second) {
            this.label=label; this.color=color; this.first=first; this.second=second;
        }
        boolean urgent() { return this==WAITING || this==QUESTION || this==ERROR; }
        static State parse(String name) {
            try { return valueOf(name.toUpperCase(Locale.ROOT)); }
            catch(IllegalArgumentException e) { return UNKNOWN; }
        }
    }

    static final class Session {
        final String id, source, project, title, detail;
        final State state;
        final int elapsed, age, completed, total, agents;
        Session(String id, String source, String project, String title, String detail,
                State state, int elapsed, int age, int completed, int total, int agents) {
            this.id=id; this.source=source; this.project=project;
            this.title=title.isEmpty() ? (project.isEmpty() ? source : project) : title;
            this.detail=detail; this.state=state; this.elapsed=elapsed; this.age=age;
            this.completed=Math.min(total,completed); this.total=total; this.agents=agents;
        }
        String duration() {
            if(elapsed<60) return elapsed+"s";
            if(elapsed<3600) return elapsed/60+"m";
            return elapsed/3600+"h"+(elapsed%3600/60==0?"":elapsed%3600/60+"m");
        }
        String progress() {
            return total==0 ? "" : completed+"/"+total;
        }
    }

    final Link link;
    final List<Session> sessions;
    final long seenAt;
    final DisplayConfig screen;
    Snapshot(Link link,List<Session> sessions,long now) {
        this(link,sessions,now,DisplayConfig.LEGACY);
    }
    Snapshot(Link link,List<Session> sessions,long now,DisplayConfig screen) {
        this.screen=screen;
        this.link=link; this.sessions=Collections.unmodifiableList(sessions); this.seenAt=now;
    }
    Scene scene(){return screen.shown(this);}
    static Snapshot showcase(Scene scene,long now){
        Snapshot demo=demo(now);
        return new Snapshot(Link.DEMO,demo.sessions,now,DisplayConfig.example(scene));
    }
    static Snapshot empty(Link link,long now) {return new Snapshot(link,Collections.emptyList(),now);}
    static String field(JSONObject item,String name,int max) {
        Object v=item.opt(name);
        if(!(v instanceof String)) return "";
        String s=((String)v).replaceAll("[\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069]+"," ").trim();
        return s.codePointCount(0,s.length())<=max ? s : s.substring(0,s.offsetByCodePoints(0,max-1))+"…";
    }
    private static int integer(JSONObject item,String name) {
        return (int)Math.min(315360000L,Math.max(0,item.optLong(name,0)));
    }
    static Snapshot parse(String input,long now) throws JSONException {
        JSONObject data = new JSONObject(input);
        if(data.getInt("v")!=1) throw new JSONException("Incompatible version");
        String status=data.getString("status");
        if("offline".equals(status)) return empty(Link.BRIDGE,now);
        if("paused".equals(status)) return empty(Link.PAUSED,now);
        if(!"ok".equals(status)) throw new JSONException("Unknown connection status");
        JSONArray array=data.getJSONArray("sessions");
        ArrayList<Session> rows=new ArrayList<>();
        HashSet<String> ids=new HashSet<>();
        for(int i=0;i<array.length() && rows.size()<100;i++) {
            JSONObject o=array.getJSONObject(i);
            String id=field(o,"id",96), src=field(o,"source",32);
            if(id.isEmpty() || !ids.add(id)) continue;
            State state=State.parse(field(o,"state",24));
            int age=integer(o,"age");
            if(state==State.WORKING && age>=300) state=State.STALE;
            rows.add(new Session(id,src.isEmpty() ? "agent":src,field(o,"project",64),
                    field(o,"title",96),field(o,"detail",160),state,integer(o,"elapsed"),
                    age,integer(o,"completed"),integer(o,"total"),integer(o,"agents")));
        }
        // Preserve upstream order within each class. Active work shouldn't be crowded out by history.
        rows.sort((a,b)->Integer.compare(priority(a),priority(b)));
        DisplayConfig screen=new DisplayConfig(data.optJSONObject("screen"));
        if(screen.hidden)rows.clear();
        return new Snapshot(Link.LIVE,rows,now,screen);
    }
    private static int priority(Session s) {
        if(s.state.urgent()) return 0;
        if(s.state==State.DONE && s.age<14) return 1;
        if(s.state==State.WORKING) return 2;
        return 3;
    }
    int indexOf(String id) {
        for(int i=0;i<sessions.size();i++) if(sessions.get(i).id.equals(id)) return i;
        return -1;
    }
    int count(State state) {
        int n=0;
        for(Session s:sessions) if(state==null ? s.state.urgent():s.state==state) n++;
        return n;
    }
    int limit(){return Math.min(6,sessions.size());}
    static Snapshot demo(long now) {
        ArrayList<Session> list=new ArrayList<>();
        String[] sources={"codex","claude","gemini","codex","claude","opencode"};
        String[] titles={"重构支付接口","迁移测试数据库","选择首页文案","修复结算测试","发布更新说明","检查构建日志"};
        String[] details={"","允许执行迁移吗？","选用哪版文案？","3 个测试未通过","","五分钟没有新消息"};
        int[] minutes={6,12,3,9,42,17};
        State[] states={State.WORKING,State.WAITING,State.QUESTION,State.ERROR,State.DONE,State.STALE};
        for(int i=0;i<sources.length;i++) {
            list.add(new Session("demo"+i,sources[i],"示例项目",titles[i],details[i],
                    states[i],60*minutes[i],i==5?300:0,0,0,0));
        }
        return new Snapshot(Link.DEMO,list,now);
    }
}
