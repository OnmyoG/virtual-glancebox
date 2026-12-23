package show.agent.screen;

import static show.agent.screen.Snapshot.*;

/** Times are monotonic milliseconds. Changing counters never restarts a title page. */
final class Rotation {
    static final long LOST_AFTER=20_000L, HOLD=14_000L;
    Snapshot data;
    int index;
    long focusAt;
    Rotation(Snapshot first,long now) { data=first; focusAt=now; }
    Session current() { return index<data.sessions.size() ? data.sessions.get(index) : null; }
    void accept(Snapshot next,long now) {
        Session old=current();
        int keep=old==null ? -1 : next.indexOf(old.id);
        int chosen=keep;
        if(keep<0 || keep>=next.limit()) chosen=0;
        else {
            Session updated=next.sessions.get(keep);
            // Only interrupt on a new request or a newly completed turn.
            if(!updated.state.urgent() && data.link!=Link.DEMO) {
                for(int i=0;i<next.limit();i++) {
                    Session s=next.sessions.get(i);
                    int before=data.indexOf(s.id);
                    boolean changed=before<0 || data.sessions.get(before).state!=s.state;
                    if(changed && (s.state.urgent() || (s.state==State.DONE && s.age<14))) {
                        chosen=i; break;
                    }
                }
            }
        }
        data=next; index=chosen;
        Session s=current();
        if((old==null)!=(s==null) || (s!=null && (!s.id.equals(old.id) || s.state!=old.state ||
                !s.title.equals(old.title) || !s.detail.equals(old.detail)))) focusAt=now;
    }
    void unavailable(long now) {
        if((data.link==Link.LIVE || data.link==Link.RETRY) && now-data.seenAt<LOST_AFTER)
            data=new Snapshot(Link.RETRY,data.sessions,data.seenAt,data.screen);
        else if(data.link!=Link.CONNECTING || now-data.seenAt>=LOST_AFTER)
            accept(Snapshot.empty(Link.LOST,now),now);
    }
    void tick(long now) {
        if((data.link==Link.LIVE || data.link==Link.RETRY || data.link==Link.CONNECTING)
                && now-data.seenAt>=LOST_AFTER) {
            accept(Snapshot.empty(Link.LOST,now),now); return;
        }
        if(data.limit()>1 && now-focusAt>=HOLD) select((index+1)%data.limit(),now);
    }
    void select(int pos,long now) {
        if(pos>=0 && pos<data.limit()) {index=pos; focusAt=now;}
    }
    long age(long now) {return Math.max(0,now-focusAt);}
}
