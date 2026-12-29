package com.phonei.app;

/** Chat tail-follow state is independent of one transient IME/layout measurement. */
final class TranscriptTailPolicy {
    private boolean following;
    void appendedOrRestored(){following=true;}
    void userBrowse(){following=false;}
    boolean wantsUpdates(boolean atTail){return following||atTail;}
    boolean following(){return following;}
    boolean wantsAppend(boolean explicitTurn,boolean empty,boolean atTail){return explicitTurn||empty||wantsUpdates(atTail);}
    static int bottomOffset(int childHeight,int viewportHeight,int paddingTop,int paddingBottom){
        long usable=Math.max(0L,(long)viewportHeight-Math.max(0,paddingTop)-Math.max(0,paddingBottom));
        return (int)Math.min(Integer.MAX_VALUE,Math.max(0L,(long)Math.max(0,childHeight)-usable));
    }
}
