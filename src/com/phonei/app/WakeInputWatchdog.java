package com.phonei.app;

/** Foreground-only capture bounds; tracks timing/counts, never stores PCM or features. */
final class WakeInputWatchdog {
    static final long ENROLL_MS=8_000, LISTEN_MS=60_000, NO_INPUT_MS=5_000;
    static final int ZERO_LIMIT=WakeFeatures.RATE*3;
    enum Result { ACTIVE, EXPIRED, INPUT_FAILED, INPUT_SILENCED }
    private final long started,duration;
    private long lastInput;
    private int zeros;
    private Result result=Result.ACTIVE;
    WakeInputWatchdog(long now,boolean enrollment){
        started=lastInput=now;duration=enrollment?ENROLL_MS:LISTEN_MS;
    }
    Result beforeRead(long now,boolean silenced){
        if(result!=Result.ACTIVE)return result;
        if(silenced)return result=Result.INPUT_SILENCED;
        if(now<lastInput)return result=Result.INPUT_FAILED;
        if(now-started>=duration)return result=Result.EXPIRED;
        if(now-lastInput>=NO_INPUT_MS)return result=Result.INPUT_FAILED;
        return result;
    }
    Result afterRead(long now,short[] pcm,int count){
        if(beforeRead(now,false)!=Result.ACTIVE)return result;
        if(pcm==null||count<0||count>pcm.length||count>WakeFeatures.FRAME)return result=Result.INPUT_FAILED;
        if(count==0)return result;
        lastInput=now;
        // Only exact sustained zero is a silencing signal, not low-energy sound.
        for(int i=0;i<count;i++){
            if(pcm[i]==0){if(++zeros>=ZERO_LIMIT)return result=Result.INPUT_SILENCED;}
            else zeros=0;
        }
        return result;
    }
}
