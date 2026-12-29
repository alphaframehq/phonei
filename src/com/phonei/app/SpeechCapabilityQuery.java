package com.phonei.app;

/** Main-thread token for a single asynchronous, read-only capability check. */
final class SpeechCapabilityQuery {
    private long generation;
    private boolean pending;
    long begin(){pending=true;return ++generation;}
    boolean current(long token){return pending&&generation==token;}
    boolean complete(long token){
        if(!current(token))return false;
        pending=false;generation++;return true;
    }
    void cancel(){pending=false;generation++;}
}
