package com.phonei.app;

/**
 * A one-use handoff between two instances of one Android Activity on configuration change.
 * Never parcel, serialize, store statically or add operational state. No reference to the
 * old Activity, a View, an Intent, an API client, a callback or the source Rows survives.
 */
final class CoreSessionState {
    static final int MAX_MESSAGES=80, MAX_MESSAGE_CHARS=65536;
    static final long MAX_AGE_MS=30000;
    interface Rows {
        String role(int index);
        String text(int index);
    }
    static final class Transcript {
        private final String[] roles,texts;
        final int privatePrefix;
        private Transcript(String[] roles,String[] texts,int prefix){
            this.roles=roles;this.texts=texts;this.privatePrefix=prefix;
        }
        int size(){return roles.length;}
        String role(int i){return roles[i];}
        String text(int i){return texts[i];}
    }
    private Transcript pending;
    private final Object historyEra;
    private final int taskId;
    private final long capturedAt;
    private final boolean historyEnabled;
    private CoreSessionState(Transcript transcript,Object era,boolean enabled,int taskId,long now){
        pending=transcript;historyEra=era;historyEnabled=enabled;this.taskId=taskId;capturedAt=now;
    }
    static CoreSessionState capture(boolean changingWhileVisible,boolean unlocked,Object era,
            boolean historyEnabled,int count,int privatePrefix,Rows source,int taskId,long now){
        if(!changingWhileVisible||!unlocked||era==null||source==null||count<=0||count>MAX_MESSAGES
                ||privatePrefix<0||privatePrefix>count||taskId<0||now<0)return null;
        String[] roles=new String[count],texts=new String[count];
        for(int i=0;i<count;i++){
            String role=source.role(i),text=source.text(i);
            if(!("user".equals(role)||"assistant".equals(role))||text==null||text.length()>MAX_MESSAGE_CHARS)return null;
            roles[i]=role;texts[i]=text;
        }
        return new CoreSessionState(new Transcript(roles,texts,historyEnabled?privatePrefix:count),era,historyEnabled,taskId,now);
    }
    Transcript take(boolean unlocked,Object currentEra,boolean currentHistoryEnabled,int currentTaskId,long now){
        Transcript snapshot=pending;pending=null; // discard on *any* attempted handoff
        return unlocked&&historyEra==currentEra&&historyEnabled==currentHistoryEnabled&&taskId==currentTaskId
            &&now>=capturedAt&&now-capturedAt<=MAX_AGE_MS?snapshot:null;
    }
    /**
     * A user might have typed an arbitrary string as normal chat before later using
     * it as a provider credential. Observe exact known matches while the credential
     * is still available; retain no rows or keys here, including after invalidation.
     * Conservative for the lifetime of this Activity; never rewrites saved history.
     */
    static final class CredentialBoundary {
        private boolean blocked;
        void inspect(int count,java.util.function.IntFunction<String> text,
                java.util.function.Predicate<String> knownCredential){
            if(blocked)return;
            if(count<0||count>MAX_MESSAGES){blocked=true;return;}
            for(int i=0;i<count;i++)if(knownCredential.test(text.apply(i))){blocked=true;return;}
        }
        boolean permitsHandoff(){return !blocked;}
    }
    /** Last Activity callback is insufficient: actual screen and owner must still be valid. */
    static boolean foregroundOwner(boolean foreground,boolean expectedPage,boolean interactive,boolean unlocked){
        return foreground&&expectedPage&&interactive&&unlocked;
    }

    /** An existing identical final notice already conveys the explicit review/no-replay
     * requirement. A retained conversation by itself never counts as that notice. */
    static boolean needsRecoveryNotice(String lastRole,String lastText,String notice){
        return !"assistant".equals(lastRole)||!notice.equals(lastText);
    }
    /** Android selection offsets use UTF-16. Never restore between a surrogate pair. */
    static int caret(CharSequence value,int offset){
        int n=value.length();int pos=Math.max(0,Math.min(n,offset));
        if(pos>0&&pos<n&&Character.isHighSurrogate(value.charAt(pos-1))&&Character.isLowSurrogate(value.charAt(pos)))pos--;
        return pos;
    }
}
