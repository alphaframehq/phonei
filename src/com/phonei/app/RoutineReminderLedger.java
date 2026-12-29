package com.phonei.app;

import java.util.*;
import java.util.regex.*;

/** Canonical, bounded multi-reminder transaction proposals; not a persistence or Android adapter. */
final class RoutineReminderLedger {
    private static final Pattern HEADER=Pattern.compile("1\\|([1-9][0-9]{0,18})\\|(0|[1-9][0-9]?)");
    private static final int MAX_WIRE=64+RoutineReminderBook.MAX_STORED*181;
    final long revision;
    final List<RoutineReminder> records;

    private RoutineReminderLedger(long revision,List<RoutineReminder> records){
        this.revision=revision;
        List<RoutineReminder> ordered=new ArrayList<>(records);
        ordered.sort(Comparator.comparing(RoutineReminder::encode));
        this.records=Collections.unmodifiableList(ordered);
    }

    static RoutineReminderLedger empty(){return new RoutineReminderLedger(1,Collections.emptyList());}
    /** Import an already valid legacy record without arming or changing its generation. */
    static RoutineReminderLedger importLegacy(RoutineReminder record,Map<UUID,Long> routes){
        return validated(1,Collections.singletonList(record),routes);
    }

    String encode(){
        StringBuilder wire=new StringBuilder("1|").append(revision).append('|').append(records.size());
        for(RoutineReminder item:records)wire.append('\n').append(item.encode());
        return wire.toString();
    }

    /** Route metadata comes from the caller's authoritative local collection, never from the wire. */
    static RoutineReminderLedger restore(String wire,Map<UUID,Long> currentRoutes){
        if(wire==null||wire.length()>MAX_WIRE||!validRoutes(currentRoutes))return null;
        String[] rows=wire.split("\n",-1);
        Matcher header=HEADER.matcher(rows[0]);if(!header.matches())return null;
        try{
            long revision=Long.parseLong(header.group(1));
            int count=Integer.parseInt(header.group(2));
            if(count>RoutineReminderBook.MAX_STORED||rows.length!=count+1)return null;
            List<RoutineReminder> result=new ArrayList<>();
            for(int i=1;i<rows.length;i++){
                String[] parts=rows[i].split("\\|",-1);
                if(parts.length!=7)return null;
                UUID route=UUID.fromString(parts[2]);
                Long routeRevision=currentRoutes.get(route);
                if(routeRevision==null)return null;
                RoutineReminder record=RoutineReminder.restore(rows[i],route,routeRevision);
                if(record==null)return null;
                result.add(record);
            }
            RoutineReminderLedger restored=validated(revision,result,currentRoutes);
            return restored!=null&&wire.equals(restored.encode())?restored:null;
        }catch(IllegalArgumentException malformed){return null;}
    }

    static final class State {
        final String wire;
        final Map<UUID,Long> routes;
        private State(String wire,Map<UUID,Long> routes){
            this.wire=wire;
            this.routes=Collections.unmodifiableMap(new LinkedHashMap<>(routes));
        }
    }

    static final class Change {
        final RoutineReminder prior,next;
        private final State expected,replacement;
        private Change(State expected,State replacement,RoutineReminder prior,RoutineReminder next){
            this.expected=expected;this.replacement=replacement;this.prior=prior;this.next=next;
        }

        /** A pure compare-and-swap result: future caller must durably commit both fields atomically. */
        State commit(String currentWire,Map<UUID,Long> currentRoutes){
            if(!expected.wire.equals(currentWire)||!expected.routes.equals(currentRoutes))return null;
            return replacement;
        }
    }

    /** Plans cannot write anything without current snapshot, metadata and explicit confirmation. */
    static Change preparePlan(String expectedWire,String currentWire,Map<UUID,Long> routes,
            RoutineReminderBook.Plan plan,long now,boolean notificationsEnabled,boolean confirmed){
        RoutineReminderLedger current=matching(expectedWire,currentWire,routes);
        if(current==null||plan==null||plan.next==null)return null;
        Long revision=routes.get(plan.next.routeId);
        if(revision==null)return null;
        List<RoutineReminder> proposed=plan.apply(current.records,plan.next.routeId,revision,now,notificationsEnabled,confirmed);
        if(proposed==null)return null;
        return change(current,currentWire,routes,routes,proposed,plan.prior,plan.next);
    }

    /**
     * A genuine current delivery claim/completion or exact cancellation; a restored CLAIMED
     * record lacks the live permit and cannot be used to fabricate a successful completion.
     */
    static Change prepareDelivery(String expectedWire,String currentWire,Map<UUID,Long> routes,
            RoutineReminder before,RoutineReminder after){
        RoutineReminderLedger current=matching(expectedWire,currentWire,routes);
        if(current==null||!RoutineReminder.validReplacement(before,after))return null;
        List<RoutineReminder> proposed=new ArrayList<>();
        boolean found=false;
        for(RoutineReminder item:current.records){
            if(item.encode().equals(before.encode())){proposed.add(after);found=true;}
            else proposed.add(item);
        }
        if(!found)return null;
        return change(current,currentWire,routes,routes,proposed,before,after);
    }

    /** Explicitly discard a terminal record to release bounded history capacity. */
    static Change prepareForget(String expectedWire,String currentWire,Map<UUID,Long> routes,
            RoutineReminder old,boolean confirmed){
        RoutineReminderLedger current=matching(expectedWire,currentWire,routes);
        if(!confirmed||current==null||old==null||old.state==RoutineReminder.State.ARMED
                ||old.state==RoutineReminder.State.CLAIMED)return null;
        List<RoutineReminder> proposed=new ArrayList<>();boolean found=false;
        for(RoutineReminder item:current.records){
            if(item.encode().equals(old.encode()))found=true;else proposed.add(item);
        }
        return found?change(current,currentWire,routes,routes,proposed,old,null):null;
    }
    /** Explicit route edit/delete invalidates only that prior record in one future atomic transaction. */
    static Change prepareInvalidation(String expectedWire,String currentWire,Map<UUID,Long> beforeRoutes,
            Map<UUID,Long> afterRoutes,UUID changedRoute){
        RoutineReminderLedger current=matching(expectedWire,currentWire,beforeRoutes);
        if(current==null||changedRoute==null||!validRoutes(afterRoutes))return null;
        Long oldRevision=beforeRoutes.get(changedRoute),newRevision=afterRoutes.get(changedRoute);
        if(oldRevision==null||(newRevision!=null&&newRevision<=oldRevision))return null;
        Map<UUID,Long> oldOthers=new HashMap<>(beforeRoutes),newOthers=new HashMap<>(afterRoutes);
        oldOthers.remove(changedRoute);newOthers.remove(changedRoute);
        if(!oldOthers.equals(newOthers))return null;
        List<RoutineReminder> proposed=new ArrayList<>();RoutineReminder removed=null;
        for(RoutineReminder item:current.records){
            if(item.routeId.equals(changedRoute))removed=item;else proposed.add(item);
        }
        return change(current,currentWire,beforeRoutes,afterRoutes,proposed,removed,null);
    }

    private static RoutineReminderLedger matching(String expected,String actual,Map<UUID,Long> routes){
        return expected!=null&&expected.equals(actual)?restore(actual,routes):null;
    }

    private static Change change(RoutineReminderLedger previous,String wire,Map<UUID,Long> oldRoutes,
            Map<UUID,Long> nextRoutes,List<RoutineReminder> proposed,RoutineReminder prior,RoutineReminder next){
        if(previous.revision==Long.MAX_VALUE)return null;
        RoutineReminderLedger successor=validated(previous.revision+1,proposed,nextRoutes);
        if(successor==null)return null;
        return new Change(new State(wire,oldRoutes),new State(successor.encode(),nextRoutes),prior,next);
    }

    private static RoutineReminderLedger validated(long revision,List<RoutineReminder> proposed,Map<UUID,Long> routes){
        if(revision<1||proposed==null||proposed.size()>RoutineReminderBook.MAX_STORED||!validRoutes(routes))return null;
        Set<UUID> routeIds=new HashSet<>(),reminderIds=new HashSet<>(),generations=new HashSet<>();
        int active=0;
        for(RoutineReminder reminder:proposed){
            if(reminder==null||!routeIds.add(reminder.routeId)||!reminderIds.add(reminder.reminderId)
                    ||!generations.add(reminder.generation))return null;
            Long routeRevision=routes.get(reminder.routeId);
            if(routeRevision==null||RoutineReminder.restore(reminder.encode(),reminder.routeId,routeRevision)==null)return null;
            if(reminder.state==RoutineReminder.State.ARMED||reminder.state==RoutineReminder.State.CLAIMED)active++;
        }
        if(active>RoutineReminderBook.MAX_ACTIVE)return null;
        return new RoutineReminderLedger(revision,proposed);
    }

    private static boolean validRoutes(Map<UUID,Long> routes){
        if(routes==null||routes.size()>100)return false;
        for(Map.Entry<UUID,Long> entry:routes.entrySet()){
            UUID id=entry.getKey();Long revision=entry.getValue();
            if(id==null||(id.getMostSignificantBits()==0&&id.getLeastSignificantBits()==0)||revision==null||revision<1)return false;
        }
        return true;
    }
}
