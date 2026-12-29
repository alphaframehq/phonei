package com.phonei.app;

/** Main-thread state for one explicit, foreground on-device speech session. */
final class SpeechSession {
    private enum Stage { IDLE, LISTENING, FOLLOWUP }
    private long generation;
    private Stage stage=Stage.IDLE;

    long begin(){stage=Stage.LISTENING;return ++generation;}
    void invalidate(){generation++;stage=Stage.IDLE;}
    boolean current(long token){return stage==Stage.LISTENING&&token==generation;}
    boolean handoffPending(){return stage==Stage.FOLLOWUP;}
    boolean idle(){return stage==Stage.IDLE;}
    boolean pending(long token){return handoffPending()&&token==generation;}

    // Consume the wake result before the short next-listen delay; late old callbacks are stale.
    long reserveFollowup(long token){
        if(!current(token))return -1L;
        stage=Stage.FOLLOWUP;return ++generation;
    }

    static boolean ready(boolean visibleUnlockedInteractiveHome,boolean microphone,boolean localRecognition,
                         boolean screenOffGuard,boolean sharedDraft){
        return visibleUnlockedInteractiveHome&&microphone&&localRecognition&&screenOffGuard&&!sharedDraft;
    }
}
