package com.phonei.app;

import java.util.UUID;

/** Process-only, expiring, one-use proof of an internal wake or reviewed draft. */
final class AssistantSessionGate {
    static final String WAKE_KEY="com.phonei.app.internal.WAKE_TOKEN", DRAFT_KEY="com.phonei.app.internal.DRAFT_TOKEN";
    static final String DRAFT_ACTION="com.phonei.app.internal.REVIEW_VOICE_DRAFT";
    static final long WAKE_TTL=10_000L,DRAFT_TTL=30_000L,MAX_RECOGNITION=20_000L;
    static final int MAX_TEXT=2000;
    private String wake,draftToken,draft;
    private long wakeUntil,draftUntil;
    static boolean permitted(boolean selected,boolean optedIn,boolean unlocked,boolean mic,boolean local){
        return selected&&optedIn&&unlocked&&mic&&local;
    }
    static boolean captureAllowed(boolean selected,boolean visible,boolean unlocked,boolean mic,boolean local,boolean otherOwner){
        return selected&&visible&&unlocked&&mic&&local&&!otherOwner;
    }
    synchronized String offerWake(long now){
        wake=UUID.randomUUID().toString();wakeUntil=now+WAKE_TTL;return wake;
    }
    synchronized boolean takeWake(String value,long now){
        if(wake==null)return false;
        if(now>wakeUntil){wake=null;return false;}
        if(!wake.equals(value))return false;
        wake=null;return true;
    }
    synchronized void clearWake(){wake=null;}
    synchronized String offerDraft(String text,long now){
        if(text==null||text.trim().isEmpty()){clearDraft();return null;}
        draft=text.substring(0,Math.min(MAX_TEXT,text.length()));draftToken=UUID.randomUUID().toString();draftUntil=now+DRAFT_TTL;return draftToken;
    }
    synchronized String takeDraft(String value,long now){
        if(draftToken==null)return null;
        if(now>draftUntil){clearDraft();return null;}
        if(!draftToken.equals(value))return null;
        String result=draft;clearDraft();return result;
    }
    synchronized void clearDraft(String token){if(draftToken!=null&&draftToken.equals(token))clearDraft();}
    synchronized void clearDraft(){draftToken=null;draft=null;}
}
