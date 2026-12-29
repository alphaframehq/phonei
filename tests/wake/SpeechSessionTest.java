package com.phonei.app;

/** Deterministic token/eligibility checks; no microphone or Android service is used. */
public final class SpeechSessionTest {
    private static int checks;
    public static void main(String[] args){
        SpeechSession session=new SpeechSession();
        check(session.idle(),"permission alone leaves session idle");
        long first=session.begin();
        check(session.current(first),"explicit tap authorizes one current token");
        session.invalidate(); // Stop, navigation, pause, screen off, timeout
        check(session.idle()&&!session.current(first),"stop invalidates result, error and meter callbacks");
        check(session.reserveFollowup(first)<0,"stale result cannot reserve delayed wake handoff");
        long second=session.begin();
        check(second!=first&&session.current(second)&&!session.current(first),"new session rejects old token");
        check(session.reserveFollowup(first)<0&&session.current(second),"old callback cannot invalidate newer session");
        long pending=session.reserveFollowup(second);
        check(pending!=second&&session.pending(pending)&&session.handoffPending()&&!session.current(second),
            "matched wake result consumed before delayed command");
        check(session.reserveFollowup(second)<0&&session.pending(pending),"duplicate result rejected during handoff");
        session.invalidate();
        check(!session.pending(pending)&&session.idle(),"Stop while wake handoff pending prevents auto-rearm");
        long third=session.begin(),pending2=session.reserveFollowup(third),fourth=session.begin();
        check(!session.pending(pending2)&&session.current(fourth),"new tap invalidates delayed wake token");
        session.invalidate();session.invalidate();
        check(!session.current(fourth)&&session.idle(),"repeat stop remains safe");
        check(SpeechSession.ready(true,true,true,true,false),"eligible local capture allowed");
        check(!SpeechSession.ready(false,true,true,true,false),"background, off Home, lock or screen off blocks callback");
        check(!SpeechSession.ready(true,false,true,true,false),"revoked microphone blocks callback");
        check(!SpeechSession.ready(true,true,false,true,false),"missing local recognizer blocks callback");
        check(!SpeechSession.ready(true,true,true,false,false),"missing screen-off guard blocks capture");
        check(!SpeechSession.ready(true,true,true,true,true),"analysis-only shared draft blocks voice");
        // Route permission-only and subsequent explicit start separately, never carry a pending mode.
        SpeechSession granted=new SpeechSession();
        check(granted.idle()&&!granted.handoffPending(),"grant without fresh tap never arms token");
        long explicit=granted.begin();
        check(granted.current(explicit),"explicit retry after grant starts new token");
        System.out.println(checks+" one-shot speech session checks passed");
    }
    private static void check(boolean value,String label){
        if(!value)throw new AssertionError(label);
        checks++;
    }
}
