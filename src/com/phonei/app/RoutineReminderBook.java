package com.phonei.app;

import java.util.*;

/** Pure planning for a future reminder collection. No storage, alarm, UI or execution API. */
final class RoutineReminderBook {
    static final int MAX_ACTIVE=8,MAX_STORED=32;
    enum Decision { CREATE, REPLACE, CANCEL, ALREADY_CANCELLED, INVALID, DENIED, STALE, LIMIT, OVERLAP }

    static final class Plan {
        final Decision decision;
        final RoutineReminder prior,next;
        final UUID conflictingRoute;
        private final List<String> snapshot;

        private Plan(Decision d,RoutineReminder prior,RoutineReminder next,UUID conflict,List<String> snapshot){
            decision=d;this.prior=prior;this.next=next;conflictingRoute=conflict;this.snapshot=snapshot;
        }

        /**
         * Return a proposed replacement collection only after explicit confirmation against the
         * exact current snapshot and route revision. This is not durable storage or scheduling.
         * The future adapter must atomically persist it, then cancel only the prior generation.
         */
        List<RoutineReminder> apply(List<RoutineReminder> actual,UUID routeId,long revision,
                long now,boolean notificationEnabled,boolean confirmed){
            if(!confirmed||next==null||snapshot==null
                    ||!(decision==Decision.CREATE||decision==Decision.REPLACE||decision==Decision.CANCEL)
                    ||!next.routeId.equals(routeId)||next.routeRevision!=revision)return null;
            List<String> current=wireSnapshot(actual);
            if(!snapshot.equals(current))return null;
            if(decision!=Decision.CANCEL&&RoutineReminder.arm(next.reminderId,next.routeId,next.routeRevision,
                    next.generation,next.dueMs,now,notificationEnabled)==null)return null;
            List<RoutineReminder> result=new ArrayList<>();
            boolean replaced=false;
            for(RoutineReminder item:actual){
                if(prior!=null&&prior.encode().equals(item.encode())){
                    result.add(next);replaced=true;
                }else result.add(item);
            }
            if(prior==null)result.add(next);else if(!replaced)return null;
            return Collections.unmodifiableList(result);
        }
    }

    static Plan schedule(List<RoutineReminder> actual,UUID routeId,long revision,UUID newReminderId,
            UUID generation,long due,long now,boolean notificationEnabled){
        List<String> snapshot=wireSnapshot(actual);
        if(snapshot==null)return fail(Decision.INVALID,null);
        if(!notificationEnabled)return fail(Decision.DENIED,null);
        RoutineReminder prior=null;
        int active=0;
        for(RoutineReminder item:actual){
            if(item.routeId.equals(routeId))prior=item;
            if(active(item))active++;
            if(item.generation.equals(generation))return fail(Decision.STALE,null);
        }
        if(prior!=null&&prior.routeRevision!=revision)return fail(Decision.STALE,null);
        if(prior==null&&actual.size()>=MAX_STORED)return fail(Decision.LIMIT,null);
        if((prior==null||!active(prior))&&active>=MAX_ACTIVE)return fail(Decision.LIMIT,null);
        UUID reminderId=prior==null?newReminderId:prior.reminderId;
        RoutineReminder next=RoutineReminder.arm(reminderId,routeId,revision,generation,due,now,true);
        if(next==null)return fail(Decision.INVALID,null);
        for(RoutineReminder item:actual){
            if(item==prior)continue;
            if(item.reminderId.equals(reminderId))return fail(Decision.INVALID,null);
            // This prevents known overlapping requested windows, not overlap after OS delays.
            if(active(item)&&Math.abs(item.dueMs-due)<RoutineReminder.WINDOW_MS)
                return fail(Decision.OVERLAP,item.routeId);
        }
        return new Plan(prior==null?Decision.CREATE:Decision.REPLACE,prior,next,null,snapshot);
    }

    static Plan cancel(List<RoutineReminder> actual,UUID routeId,long revision,UUID reminderId,UUID generation){
        List<String> snapshot=wireSnapshot(actual);
        if(snapshot==null)return fail(Decision.INVALID,null);
        for(RoutineReminder item:actual){
            if(!item.routeId.equals(routeId))continue;
            if(item.routeRevision!=revision||!item.reminderId.equals(reminderId)||!item.generation.equals(generation))
                return fail(Decision.STALE,null);
            if(item.state==RoutineReminder.State.CANCELLED)return fail(Decision.ALREADY_CANCELLED,null);
            return new Plan(Decision.CANCEL,item,item.cancel(),null,snapshot);
        }
        return fail(Decision.STALE,null);
    }

    private static boolean active(RoutineReminder item){
        return item.state==RoutineReminder.State.ARMED||item.state==RoutineReminder.State.CLAIMED;
    }

    private static Plan fail(Decision decision,UUID conflict){
        return new Plan(decision,null,null,conflict,null);
    }

    private static List<String> wireSnapshot(List<RoutineReminder> actual){
        if(actual==null||actual.size()>MAX_STORED)return null;
        Set<UUID> routes=new HashSet<>(),ids=new HashSet<>(),generations=new HashSet<>();
        List<String> result=new ArrayList<>();
        int active=0;
        for(RoutineReminder item:actual){
            if(item==null||RoutineReminder.restore(item.encode(),item.routeId,item.routeRevision)==null
                    ||!routes.add(item.routeId)||!ids.add(item.reminderId)||!generations.add(item.generation))return null;
            if(active(item))active++;
            result.add(item.encode());
        }
        if(active>MAX_ACTIVE)return null;
        Collections.sort(result);
        return result;
    }
}
