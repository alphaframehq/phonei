package com.phonei.app;

import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Notification-only, one-shot reminder metadata. No routine execution or OS scheduling. */
final class RoutineReminder {
    enum State { ARMED, CLAIMED, POST_REQUESTED, SUPPRESSED, CANCELLED, EXPIRED }
    static final long WINDOW_MS=10*60*1000L;
    static final long GRACE_MS=24*60*60*1000L;
    static final long MAX_AHEAD_MS=366*24*60*60*1000L;
    private static final String ID="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern WIRE=Pattern.compile("1\\|("+ID+")\\|("+ID+")\\|("+ID+")\\|([1-9][0-9]{0,18})\\|([1-9][0-9]{0,18})\\|"
        +"(ARMED|CLAIMED|POST_REQUESTED|SUPPRESSED|CANCELLED|EXPIRED)");
    final UUID reminderId,routeId,generation;
    final long routeRevision,dueMs;
    final State state;
    // A claim permit exists only in the receiver's live call; never serialize it.
    private final boolean liveClaim;

    private RoutineReminder(UUID reminderId,UUID routeId,UUID generation,long revision,long due,State state){
        this(reminderId,routeId,generation,revision,due,state,false);
    }
    private RoutineReminder(UUID reminderId,UUID routeId,UUID generation,long revision,long due,State state,boolean liveClaim){
        this.reminderId=reminderId;this.routeId=routeId;this.generation=generation;
        routeRevision=revision;dueMs=due;this.state=state;this.liveClaim=liveClaim;
    }

    static RoutineReminder arm(UUID reminderId,UUID routeId,long revision,UUID generation,long due,long now,boolean notificationsEnabled){
        if(!notificationsEnabled||!valid(reminderId)||!valid(routeId)||!valid(generation)
                ||revision<1||!validDue(due)||now<0||due<=now||due-now>MAX_AHEAD_MS)return null;
        return new RoutineReminder(reminderId,routeId,generation,revision,due,State.ARMED);
    }

    /** Rescheduling is explicit and invalidates the old delivery generation. */
    RoutineReminder reschedule(UUID currentRouteId,long currentRevision,UUID newGeneration,long due,long now,boolean notificationsEnabled){
        if(!matchesRoute(currentRouteId,currentRevision)||generation.equals(newGeneration))return null;
        return arm(reminderId,routeId,routeRevision,newGeneration,due,now,notificationsEnabled);
    }

    RoutineReminder cancel(){return state==State.CANCELLED?this:withState(State.CANCELLED);}

    /** An unclaimed one-shot generation past its delivery grace can never post again.
     * Keep its identity and history; this is neither a delivery claim nor a rearm. A claimed
     * generation stays uncertain because the process might already have requested a notification.
     */
    RoutineReminder expireUnclaimed(long now){
        return state==State.ARMED&&now>=dueMs+GRACE_MS?withState(State.EXPIRED):this;
    }

    /**
     * Claim at most once. The Android adapter must persist the changed record before posting.
     * A lost process after CLAIMED must not retry a post without explicit rescheduling.
     */
    RoutineReminder claim(UUID eventId,UUID eventGeneration,UUID currentRouteId,long currentRevision,long now,boolean notificationsEnabled){
        if(state!=State.ARMED||!reminderId.equals(eventId)||!generation.equals(eventGeneration)||now<0)return this;
        if(!matchesRoute(currentRouteId,currentRevision))return cancel();
        if(now<dueMs)return this;
        RoutineReminder expired=expireUnclaimed(now);if(expired!=this)return expired;
        if(!notificationsEnabled)return withState(State.SUPPRESSED);
        return new RoutineReminder(reminderId,routeId,generation,routeRevision,dueMs,State.CLAIMED,true);
    }

    /** No success/delivery claim: Android only accepted a notification post request. */
    RoutineReminder recordPost(UUID expectedGeneration,boolean submitted){
        if(state!=State.CLAIMED||!liveClaim||!generation.equals(expectedGeneration))return this;
        return withState(submitted?State.POST_REQUESTED:State.SUPPRESSED);
    }

    /** Used immediately before posting and only after an atomic, durable claim. */
    boolean canPost(UUID expectedGeneration,UUID currentRouteId,long currentRevision,long now,boolean notificationsEnabled){
        return state==State.CLAIMED&&liveClaim&&generation.equals(expectedGeneration)&&matchesRoute(currentRouteId,currentRevision)
            &&now>=dueMs&&now<dueMs+GRACE_MS&&notificationsEnabled;
    }

    /** Only a validated delivery/cancellation may replace a stored generation. */
    static boolean validReplacement(RoutineReminder before,RoutineReminder after){
        if(before==null||after==null||!before.reminderId.equals(after.reminderId)||!before.routeId.equals(after.routeId)
                ||!before.generation.equals(after.generation)||before.routeRevision!=after.routeRevision||before.dueMs!=after.dueMs)return false;
        if(after.state==State.CANCELLED)return true;
        if(before.state==State.ARMED)return (after.state==State.CLAIMED&&after.liveClaim)
            ||after.state==State.SUPPRESSED||after.state==State.EXPIRED;
        if(before.state==State.CLAIMED)return before.liveClaim
            &&(after.state==State.POST_REQUESTED||after.state==State.SUPPRESSED);
        return false;
    }
    private boolean matchesRoute(UUID currentRouteId,long currentRevision){
        return routeId.equals(currentRouteId)&&routeRevision==currentRevision;
    }
    private RoutineReminder withState(State value){return new RoutineReminder(reminderId,routeId,generation,routeRevision,dueMs,value);}
    private static boolean valid(UUID id){return id!=null&&(id.getMostSignificantBits()!=0||id.getLeastSignificantBits()!=0);}
    private static boolean validDue(long value){return value>0&&value<=Long.MAX_VALUE-GRACE_MS;}

    /** Serialize only opaque local identities, revision, UTC due time and state. */
    String encode(){return "1|"+reminderId+"|"+routeId+"|"+generation+"|"+routeRevision+"|"+dueMs+"|"+state.name();}
    static RoutineReminder restore(String raw,UUID currentRouteId,long currentRevision){
        if(raw==null||raw.length()>180||!valid(currentRouteId)||currentRevision<1)return null;
        Matcher m=WIRE.matcher(raw);if(!m.matches())return null;
        try{
            UUID reminderId=UUID.fromString(m.group(1)),routeId=UUID.fromString(m.group(2)),generation=UUID.fromString(m.group(3));
            long revision=Long.parseLong(m.group(4)),due=Long.parseLong(m.group(5));
            if(!valid(reminderId)||!valid(generation)||!validDue(due)||!routeId.equals(currentRouteId)||revision!=currentRevision)return null;
            return new RoutineReminder(reminderId,routeId,generation,revision,due,State.valueOf(m.group(6)));
        }catch(IllegalArgumentException malformed){return null;}
    }

    /** A fixed UTC instant, never silently resolve a nonexistent or ambiguous wall clock time. */
    static Long resolveLocalTime(LocalDateTime local,ZoneId zone,ZoneOffset selectedOffset){
        if(local==null||zone==null)return null;
        List<ZoneOffset> offsets=zone.getRules().getValidOffsets(local);
        ZoneOffset offset=selectedOffset;
        if(offset==null){if(offsets.size()!=1)return null;offset=offsets.get(0);}
        if(!offsets.contains(offset))return null;
        try{long due=local.toInstant(offset).toEpochMilli();return validDue(due)?due:null;}
        catch(DateTimeException|ArithmeticException invalid){return null;}
    }
}
