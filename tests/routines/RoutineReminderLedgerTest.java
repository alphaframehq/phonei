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
    private static void expiryTransactionChecks(){
        Map<UUID,Long> routes=new LinkedHashMap<>();
        for(int i=1;i<=9;i++)routes.put(id(i),1L);
        RoutineReminderLedger ledger=RoutineReminderLedger.empty();
        for(int i=1;i<=8;i++){
            RoutineReminderBook.Plan add=RoutineReminderBook.schedule(ledger.records,id(i),1,id(i+100),id(i+200),DUE+i*RoutineReminder.WINDOW_MS,NOW,true);
            RoutineReminderLedger.Change change=RoutineReminderLedger.preparePlan(ledger.encode(),ledger.encode(),routes,add,NOW,true,true);
            check(change!=null,"synthetic full-ledger arm fixture");
            ledger=RoutineReminderLedger.restore(change.commit(ledger.encode(),routes).wire,routes);
            check(ledger!=null&&ledger.records.size()==i,"synthetic fixture round-trip");
        }
        final String oldWire=ledger.encode();long now=DUE+8*RoutineReminder.WINDOW_MS+RoutineReminder.GRACE_MS;
        RoutineReminderBook.Plan sweep=RoutineReminderBook.schedule(ledger.records,id(9),1,id(109),id(209),now+RoutineReminder.WINDOW_MS,now,true);
        check(RoutineReminderLedger.preparePlan(oldWire,oldWire,routes,sweep,now,false,true)==null
            &&RoutineReminderLedger.preparePlan(oldWire,oldWire,routes,sweep,now,true,false)==null,
            "no ledger expiry without confirmed new schedule and permission");
        check(RoutineReminderLedger.preparePlan(oldWire,oldWire,routes,sweep,NOW,true,true)==null,
            "clock rollback rejected in durable proposal path");
        RoutineReminderLedger.Change change=RoutineReminderLedger.preparePlan(oldWire,oldWire,routes,sweep,now,true,true);
        check(change!=null&&change.prior==null&&change.next.routeId.equals(id(9)),"one explicitly scheduled platform generation only");
        RoutineReminderLedger.State next=change.commit(oldWire,routes);
        RoutineReminderLedger restored=RoutineReminderLedger.restore(next.wire,next.routes);
        check(restored!=null&&restored.revision==ledger.revision+1&&restored.records.size()==9,
            "expiry cleanup and new generation share one ledger revision CAS");
        check(restored.records.stream().filter(r->r.state==RoutineReminder.State.EXPIRED).count()==8
            &&restored.records.stream().filter(r->r.state==RoutineReminder.State.ARMED).count()==1,
            "full lost-alarm ledger recovers only active capacity, no history deletion");
        for(RoutineReminder old:ledger.records){
            RoutineReminder terminal=restored.records.stream().filter(r->r.reminderId.equals(old.reminderId)).findFirst().get();
            check(terminal.generation.equals(old.generation)&&terminal.routeRevision==old.routeRevision&&terminal.dueMs==old.dueMs
                &&terminal.claim(old.reminderId,old.generation,old.routeId,old.routeRevision,now,true)==terminal
                &&!terminal.canPost(old.generation,old.routeId,old.routeRevision,now,true),"late old callback denied after restore");
        }
        check(change.commit(next.wire,routes)==null,"same transaction cannot repeat");
        Map<UUID,Long> revised=new LinkedHashMap<>(routes);revised.put(id(1),2L);
        check(change.commit(oldWire,revised)==null,"concurrent route revision defeats expiry CAS");
        RoutineReminder first=ledger.records.get(0);
        RoutineReminder concurrent=first.claim(first.reminderId,first.generation,first.routeId,first.routeRevision,first.dueMs,true);
        RoutineReminderLedger.State changed=RoutineReminderLedger.prepareDelivery(oldWire,oldWire,routes,first,concurrent).commit(oldWire,routes);
        check(change.commit(changed.wire,routes)==null,"concurrent delivery claim defeats expiry CAS");
        RoutineReminderLedger changedLedger=RoutineReminderLedger.restore(changed.wire,routes);
        check(changedLedger!=null&&changedLedger.records.stream().anyMatch(r->r.state==RoutineReminder.State.CLAIMED),"restored concurrent claim remains uncertain");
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
        expiryTransactionChecks();
        System.out.println(count+" pure reminder ledger codec/CAS/expiry checks passed (no device actions)");
    }
}
