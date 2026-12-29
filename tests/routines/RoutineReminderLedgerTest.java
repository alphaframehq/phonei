package com.phonei.app;
import java.util.*;

/** Standalone ledger proposal and codec checks. No device, receiver or storage I/O. */
public final class RoutineReminderLedgerTest {
    private static int count;
    private static final long NOW=1_000_000L,DUE=NOW+2*RoutineReminder.WINDOW_MS;
    private static UUID id(int n){return new UUID(2,n);}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);count++;}
    private static Map<UUID,Long> routes(){Map<UUID,Long> map=new LinkedHashMap<>();map.put(id(1),1L);map.put(id(2),1L);return map;}
    private static RoutineReminderBook.Plan schedule(RoutineReminderLedger ledger,int route,int generation,long due){
        return RoutineReminderBook.schedule(ledger.records,id(route),1,id(route+100),id(generation),due,NOW,true);
    }
    public static void main(String[] args){
        Map<UUID,Long> routes=routes();
        String empty=RoutineReminderLedger.empty().encode();
        check(empty.equals("1|1|0")&&RoutineReminderLedger.restore(empty,routes)!=null,"canonical empty ledger");
        RoutineReminderBook.Plan plan=schedule(RoutineReminderLedger.empty(),1,201,DUE);
        check(RoutineReminderLedger.preparePlan(empty,empty,routes,plan,NOW,true,false)==null,"unconfirmed plan has no write proposal");
        check(RoutineReminderLedger.preparePlan(empty,empty,routes,plan,NOW,false,true)==null,"permission refusal blocks transaction");
        RoutineReminderLedger.Change change=RoutineReminderLedger.preparePlan(empty,empty,routes,plan,NOW,true,true);
        RoutineReminderLedger.State one=change.commit(empty,routes);
        RoutineReminderLedger ledger=RoutineReminderLedger.restore(one.wire,one.routes);
        check(ledger!=null&&ledger.revision==2&&ledger.records.size()==1&&ledger.encode().equals(one.wire),"first write round trips and increments revision");
        check(change.commit(one.wire,routes)==null&&change.commit(empty,Collections.emptyMap())==null,"write proposal requires exact prior wire and route metadata");
        check(RoutineReminderLedger.restore(one.wire,Collections.emptyMap())==null,"missing authoritative route invalidates ledger");
        Map<UUID,Long> changed=routes();changed.put(id(1),2L);
        check(RoutineReminderLedger.restore(one.wire,changed)==null,"stale route revision invalidates ledger");
        RoutineReminderLedger imported=RoutineReminderLedger.importLegacy(ledger.records.get(0),routes);
        check(imported!=null&&imported.records.size()==1&&imported.records.get(0).encode().equals(ledger.records.get(0).encode())
            &&RoutineReminderLedger.restore(imported.encode(),routes)!=null,"legacy import preserves exact armed generation without rearm");
        check(RoutineReminderLedger.importLegacy(ledger.records.get(0),changed)==null,"stale legacy record fails closed");
        String row=ledger.records.get(0).encode();
        for(String malformed:Arrays.asList("2"+one.wire.substring(1),one.wire+"\n","1|2|2\n"+row,
                "1|2|2\n"+row+"\n"+row,"1|02|1\n"+row,one.wire+"|approval")){
            check(RoutineReminderLedger.restore(malformed,routes)==null,"malformed or duplicate record rejected");
        }
        RoutineReminderBook.Plan second=schedule(ledger,2,202,DUE+RoutineReminder.WINDOW_MS);
        RoutineReminderLedger.Change secondChange=RoutineReminderLedger.preparePlan(one.wire,one.wire,routes,second,NOW,true,true);
        RoutineReminderLedger.State two=secondChange.commit(one.wire,routes);
        RoutineReminderLedger pair=RoutineReminderLedger.restore(two.wire,two.routes);
        check(pair!=null&&pair.records.size()==2&&pair.revision==3,"two independent records round trip");
        String[] rows=two.wire.split("\n");
        check(RoutineReminderLedger.restore(rows[0]+"\n"+rows[2]+"\n"+rows[1],routes)==null,"noncanonical ordering rejected");
        check(RoutineReminderLedger.preparePlan(one.wire,two.wire,routes,second,NOW,true,true)==null,"stale expected wire cannot prepare write");
        RoutineReminder first=pair.records.stream().filter(r->r.routeId.equals(id(1))).findFirst().get();
        RoutineReminder claim=first.claim(first.reminderId,first.generation,id(1),1,DUE,true);
        RoutineReminderLedger.Change delivery=RoutineReminderLedger.prepareDelivery(two.wire,two.wire,routes,first,claim);
        RoutineReminderLedger.State claimed=delivery.commit(two.wire,routes);
        RoutineReminderLedger restoredClaim=RoutineReminderLedger.restore(claimed.wire,routes);
        RoutineReminder diskClaim=restoredClaim.records.stream().filter(r->r.routeId.equals(id(1))).findFirst().get();
        check(diskClaim.state==RoutineReminder.State.CLAIMED&&!diskClaim.canPost(first.generation,id(1),1,DUE,true),
            "restored claim cannot produce post permit");
        RoutineReminder post=claim.recordPost(first.generation,true);
        check(RoutineReminderLedger.prepareDelivery(claimed.wire,claimed.wire,routes,diskClaim,post)==null,
            "restored claim cannot create completion transaction");
        RoutineReminderLedger.Change liveCompletion=RoutineReminderLedger.prepareDelivery(claimed.wire,claimed.wire,routes,claim,post);
        check(liveCompletion!=null&&liveCompletion.commit(claimed.wire,routes)!=null,"live claim may propose exact post status");
        RoutineReminderBook.Plan cancel=RoutineReminderBook.cancel(restoredClaim.records,id(1),1,first.reminderId,first.generation);
        RoutineReminderLedger.State cancelled=RoutineReminderLedger.preparePlan(claimed.wire,claimed.wire,routes,cancel,DUE,false,true)
            .commit(claimed.wire,routes);
        check(cancelled!=null&&liveCompletion.commit(cancelled.wire,routes)==null,"cancellation defeats stale completion CAS");
        RoutineReminderLedger afterCancel=RoutineReminderLedger.restore(cancelled.wire,routes);
        RoutineReminder terminal=afterCancel.records.stream().filter(r->r.routeId.equals(id(1))).findFirst().get();
        check(RoutineReminderLedger.prepareForget(cancelled.wire,cancelled.wire,routes,terminal,false)==null
            &&RoutineReminderLedger.prepareForget(two.wire,two.wire,routes,first,true)==null,
            "forget requires explicit confirmation and a terminal record");
        RoutineReminderLedger.Change forget=RoutineReminderLedger.prepareForget(cancelled.wire,cancelled.wire,routes,terminal,true);
        RoutineReminderLedger.State forgotten=forget.commit(cancelled.wire,routes);
        check(forgotten!=null&&RoutineReminderLedger.restore(forgotten.wire,routes).records.size()==1
            &&forget.prior.reminderId.equals(first.reminderId),"forget releases only exact terminal record");
        RoutineReminderLedger.Change edited=RoutineReminderLedger.prepareInvalidation(two.wire,two.wire,routes,changed,id(1));
        RoutineReminderLedger.State invalidated=edited.commit(two.wire,routes);
        RoutineReminderLedger afterEdit=RoutineReminderLedger.restore(invalidated.wire,invalidated.routes);
        check(afterEdit.records.size()==1&&afterEdit.records.get(0).routeId.equals(id(2))&&edited.prior.routeId.equals(id(1))
            &&edited.next==null,"route edit transaction removes only its reminder and returns exact invalidated token");
        check(edited.commit(two.wire,changed)==null,"route metadata changes before commit reject invalidation CAS");
        Map<UUID,Long> both=routes();both.put(id(1),2L);both.put(id(2),2L);
        check(RoutineReminderLedger.prepareInvalidation(two.wire,two.wire,routes,both,id(1))==null,
            "invalidation cannot silently alter another route");
        Map<UUID,Long> deleted=routes();deleted.remove(id(1));
        check(RoutineReminderLedger.prepareInvalidation(two.wire,two.wire,routes,deleted,id(1)).commit(two.wire,routes)!=null,
            "explicit deletion produces atomic route/ledger proposal");
        String max="1|"+Long.MAX_VALUE+"|0";
        check(RoutineReminderLedger.restore(max,routes)!=null
            &&RoutineReminderLedger.preparePlan(max,max,routes,plan,NOW,true,true)==null,"ledger revision overflow fails closed");
        boolean immutable=false;try{one.routes.put(id(3),1L);}catch(UnsupportedOperationException expected){immutable=true;}
        check(immutable,"transaction route metadata immutable");
        System.out.println(count+" pure reminder ledger codec/CAS checks passed (no runtime change)");
    }
}
