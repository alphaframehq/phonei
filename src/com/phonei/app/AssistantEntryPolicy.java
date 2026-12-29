package com.phonei.app;

/** Pure role-status presentation; role membership never grants a Phonei action or microphone. */
final class AssistantEntryPolicy {
    static final String ASSIST_ACTION="android.intent.action.ASSIST";
    enum Status { SELECTED, NOT_SELECTED, UNAVAILABLE, UNKNOWN }
    static boolean isAssist(String action){return ASSIST_ACTION.equals(action);}
    static Status status(int sdk,Boolean available,Boolean held){
        if(sdk<29||available==null)return Status.UNKNOWN;
        if(!available)return Status.UNAVAILABLE;
        if(held==null)return Status.UNKNOWN;
        return held?Status.SELECTED:Status.NOT_SELECTED;
    }
    static boolean offerSettings(Status status){return status!=Status.UNAVAILABLE;}
    private AssistantEntryPolicy(){}
}
