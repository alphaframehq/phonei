package com.phonei.app;
import java.util.*;

/** Standalone next-wave fixtures; the app still uses its existing one-reminder policy. */
public final class RoutineReminderBookTest {
    private static int count;
    private static final long NOW=1_000_000L,BASE=NOW+10*RoutineReminder.WINDOW_MS;
    private static UUID id(int n){return new UUID(1,n);}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);count++;}
    private static RoutineReminder record(int n,long due){
        return RoutineReminder.arm(id(n+100),id(n),1,id(n+200),due,NOW,true);
    }
    private static RoutineReminderBook.Plan plan(List<RoutineReminder> book,int route,int generation,long due,boolean enabled){
        return RoutineReminderBook.schedule(book,id(route),1,id(route+100),id(generation),due,NOW,enabled);
    }
    public static void main(String[] args){
        RoutineReminder a=record(1,BASE),b=record(2,BASE+RoutineReminder.WINDOW_MS);
        List<RoutineReminder> one=Collections.singletonList(a);
        RoutineReminderBook.Plan create=plan(one,2,202,b.dueMs,true);
        check(create.decision==RoutineReminderBook.Decision.CREATE,"adjacent nominal windows allowed");
        check(create.apply(one,id(2),1,NOW,true,false)==null,"no apply without explicit approval");
        List<RoutineReminder> two=create.apply(one,id(2),1,NOW,true,true);
        check(two!=null&&two.size()==2&&two.get(0).encode().equals(a.encode()),"independent route added, original unchanged");
        check(create.apply(one,id(2),1,NOW,false,true)==null&&create.apply(one,id(2),1,b.dueMs,true,true)==null,
            "recheck permission and future due at approval");
        check(create.apply(one,id(2),2,NOW,true,true)==null&&create.apply(one,id(3),1,NOW,true,true)==null,
            "approval tied to exact route/revision");
        RoutineReminderBook.Plan overlap=plan(two,3,203,BASE+1,true);
        check(overlap.decision==RoutineReminderBook.Decision.OVERLAP&&overlap.conflictingRoute.equals(id(1))
            &&overlap.apply(two,id(3),1,NOW,true,true)==null,"known overlap refuses implicit change");
        check(plan(two,3,203,BASE+2*RoutineReminder.WINDOW_MS,false).decision==RoutineReminderBook.Decision.DENIED,
            "disabled notifications refuse schedule");
        check(plan(two,2,202,BASE+3*RoutineReminder.WINDOW_MS,true).decision==RoutineReminderBook.Decision.STALE,
            "reused delivery generation is rejected");
        RoutineReminderBook.Plan replace=plan(two,2,302,BASE+3*RoutineReminder.WINDOW_MS,true);
        check(replace.decision==RoutineReminderBook.Decision.REPLACE&&replace.prior.encode().equals(b.encode())
            &&replace.next.reminderId.equals(b.reminderId)&&!replace.next.generation.equals(b.generation),
            "explicit replacement targets only previous revision/generation");
        List<RoutineReminder> replaced=replace.apply(two,id(2),1,NOW,true,true);
        check(replaced!=null&&replaced.get(0).encode().equals(a.encode())
            &&replace.apply(replaced,id(2),1,NOW,true,true)==null,"atomic snapshot prevents replay/stale replace");
        check(replace.apply(Collections.singletonList(a),id(2),1,NOW,true,true)==null,"changed collection invalidates plan");
        check(RoutineReminderBook.cancel(replaced,id(2),1,b.reminderId,b.generation).decision==RoutineReminderBook.Decision.STALE,
            "cancel of previous generation cannot cancel replacement");
        RoutineReminder next=replaced.get(1);
        RoutineReminderBook.Plan cancel=RoutineReminderBook.cancel(replaced,id(2),1,next.reminderId,next.generation);
        List<RoutineReminder> cancelled=cancel.apply(replaced,id(2),1,NOW,false,true);
        check(cancel.decision==RoutineReminderBook.Decision.CANCEL&&cancelled!=null
            &&cancelled.get(1).state==RoutineReminder.State.CANCELLED&&cancelled.get(0).encode().equals(a.encode()),
            "exact cancel works despite denied notifications and preserves unrelated route");
        check(cancel.apply(replaced,id(2),1,NOW,true,false)==null
            &&RoutineReminderBook.cancel(cancelled,id(2),1,next.reminderId,next.generation).decision==RoutineReminderBook.Decision.ALREADY_CANCELLED,
            "cancel requires confirmation; repeated cancel is explicit no-op");
        check(RoutineReminderBook.schedule(two,id(2),2,id(102),id(402),BASE+3*RoutineReminder.WINDOW_MS,NOW,true)
            .decision==RoutineReminderBook.Decision.STALE,"route edit requires caller invalidation, no implicit cross-revision replacement");
        check(plan(Arrays.asList(a,a),3,203,BASE+2*RoutineReminder.WINDOW_MS,true).decision==RoutineReminderBook.Decision.INVALID,
            "duplicate corrupt collection fails closed");
        List<RoutineReminder> full=new ArrayList<>();
        for(int i=1;i<=RoutineReminderBook.MAX_ACTIVE;i++)full.add(record(i,BASE+i*RoutineReminder.WINDOW_MS));
        check(plan(full,20,420,BASE+20*RoutineReminder.WINDOW_MS,true).decision==RoutineReminderBook.Decision.LIMIT,
            "active cap rejects a ninth reminder");
        check(plan(full,1,401,BASE+20*RoutineReminder.WINDOW_MS,true).decision==RoutineReminderBook.Decision.REPLACE,
            "same-route replacement does not consume additional active capacity");
        List<RoutineReminder> history=new ArrayList<>();
        for(int i=1;i<=RoutineReminderBook.MAX_STORED;i++)history.add(record(i,BASE+i*RoutineReminder.WINDOW_MS).cancel());
        check(plan(history,40,440,BASE+40*RoutineReminder.WINDOW_MS,true).decision==RoutineReminderBook.Decision.LIMIT,
            "storage cap requires explicit future purge instead of hidden deletion");
        check(create.apply(two,id(2),1,NOW,true,true)==null,"a plan cannot apply twice");
        boolean immutable=false;try{two.add(a);}catch(UnsupportedOperationException expected){immutable=true;}
        check(immutable,"proposal output cannot be mutated");
        System.out.println(count+" pure multi-reminder conflict/replacement checks passed (no runtime change)");
    }
}
