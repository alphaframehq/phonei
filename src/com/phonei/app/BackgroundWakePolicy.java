package com.phonei.app;

/** Pure consent, duration and lifecycle rules for the user-started microphone service. */
final class BackgroundWakePolicy {
    static final long FIFTEEN_MIN=15*60_000L, ONE_HOUR=60*60_000L, UNTIL_STOPPED=0L;
    static final long MATCH_COOLDOWN=30_000L;
    enum State { IDLE, STARTING, LISTENING, STOPPING }
    enum Reason { NONE, USER_STOPPED, NOT_VISIBLE, LOCKED, MIC_PERMISSION, MIC_BUSY, NOTIFICATIONS, TRAINING, INPUT_FAILED, INPUT_SILENCED, EXPIRED, WAKE_HANDOFF, SYSTEM_REJECTED }
    static boolean durationAllowed(long ms){return ms==FIFTEEN_MIN||ms==ONE_HOUR||ms==UNTIL_STOPPED;}
    static boolean active(State s){return s!=State.IDLE;}
    /** Only the already-authorized visible Activity start on Android O / O MR1.
     * This selects launch transport, never consent, capture or foreground status. */
    static boolean legacyVisibleServiceStart(int api){return api==26||api==27;}
    static Reason startBlock(boolean visible,boolean unlocked,boolean mic,boolean notifications,boolean trained,long duration){
        if(!visible)return Reason.NOT_VISIBLE;
        if(!unlocked)return Reason.LOCKED;
        if(!mic)return Reason.MIC_PERMISSION;
        if(!notifications)return Reason.NOTIFICATIONS;
        if(!trained)return Reason.TRAINING;
        if(!durationAllowed(duration))return Reason.SYSTEM_REJECTED;
        return Reason.NONE;
    }
    static Reason runtimeBlock(boolean mic,boolean notifications,boolean silenced,long elapsed,long duration){
        if(!mic)return Reason.MIC_PERMISSION;
        if(!notifications)return Reason.NOTIFICATIONS;
        if(silenced)return Reason.INPUT_SILENCED;
        if(duration>0&&elapsed>=duration)return Reason.EXPIRED;
        return Reason.NONE;
    }
    /** A newer user Stop wins over a queued worker completion for the same recorder. */
    static Reason completionReason(long generation,long currentGeneration,State state,Reason current,Reason completed){
        return generation==currentGeneration&&state==State.STOPPING&&current==Reason.USER_STOPPED?current:completed;
    }
    static boolean matchAllowed(long now,long previous){return previous<0||now-previous>=MATCH_COOLDOWN;}
    static boolean trained(float[][] values){
        if(values==null||values.length!=3)return false;
        for(float[] row:values){
            if(row==null||row.length!=WakeFeatures.STEPS*WakeFeatures.BANDS+1
                ||!Float.isFinite(row[0])||row[0]<=0)return false;
            for(float n:row)if(!Float.isFinite(n))return false;
        }
        return WakeFeatures.distance(values[0],values[1])<=.48&&WakeFeatures.distance(values[1],values[2])<=.48
            &&WakeFeatures.distance(values[0],values[2])<=.48;
    }
    private BackgroundWakePolicy(){}
}
