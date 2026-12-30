package com.phonei.app;

import java.util.*;

/**
 * Serialized adapter around TtsPlaybackCoordinator. The engine/clock/owner
 * are injectable, so no speech engine is needed to test lifecycle or callbacks.
 * G is the admitted ConversationChunkQueue.Ticket at the integration site.
 */
final class StreamingTtsAdapter<G> implements AutoCloseable {
    enum Init { READY, NO_OFFLINE_VOICE, UNAVAILABLE }
    enum Status { IDLE, INITIALIZING, READY, SPEAKING, COMPLETE, DENIED, INVALID_LOCALE,
        NO_OFFLINE_VOICE, INIT_FAILED, INIT_TIMEOUT, SPEECH_OVERLOADED, SPEECH_LIMIT,
        SPEECH_SOURCE_ERROR, ENGINE_ERROR, START_TIMEOUT, PLAYBACK_TIMEOUT, STOPPED,
        STOP_UNCONFIRMED, CLOSED }
    // Content-free evidence only. No engine/package/voice name, utterance ID,
    // raw exception, audio, text or credentials are exposed or retained.
    enum Diagnostic { NONE, INIT_UNAVAILABLE, NO_OFFLINE_VOICE, INIT_DEADLINE, SPEAK_REJECTED,
        SPEAK_NOT_READY, SPEAK_VOICE_CHANGED, SPEAK_LENGTH_LIMIT, SPEAK_EXCEPTION,
        CALLBACK_GENERIC, CALLBACK_SYNTHESIS, CALLBACK_SERVICE, CALLBACK_OUTPUT,
        CALLBACK_NETWORK, CALLBACK_NETWORK_TIMEOUT, CALLBACK_INVALID_REQUEST,
        CALLBACK_NOT_INSTALLED, CALLBACK_STOPPED, CALLBACK_UNKNOWN,
        START_DEADLINE, PLAYBACK_DEADLINE }
    interface Owner {
        boolean isOwnerThread();
        long nowMs();
        /** Must enqueue, including when called from owner, not execute inline. */
        void post(Runnable action);
        void postDelayed(Runnable action,long delayMs);
        void remove(Runnable action);
    }
    interface Listener {
        void initialized(Init result);
        void started(String utteranceId);
        void done(String utteranceId);
        void error(String utteranceId);
        default void error(String utteranceId,Diagnostic reason){error(utteranceId);}
    }
    interface Engine {
        /** No network voice discovery/downloading, no PCM or raw-content logging. */
        boolean speak(String utteranceId,String text);
        default Diagnostic rejectedSpeak(){return Diagnostic.SPEAK_REJECTED;}
        boolean stop();
        /** True only when shutdown/discard was invoked without failure. */
        boolean shutdown();
    }
    interface Factory { Engine open(Locale locale,Listener callbacks); }
    interface StatusListener { void changed(Status status); }
    private final TtsPlaybackCoordinator<G> player;
    private final Owner owner;
    private final Factory factory;
    private final StatusListener statusListener;
    private final long initTimeoutMs,tickMs;
    private final Runnable timer=this::tick;
    private G ticket;
    private Object engineEpoch;
    private Engine engine;
    private long initAt;
    // Relative milliseconds for this exact admitted generation, -1 if not observed.
    private long initReadyMs=-1,firstDispatchMs=-1,firstStartMs=-1,failureMs=-1;
    private Diagnostic diagnostic=Diagnostic.NONE;
    Diagnostic diagnostic(){requireOwner();return diagnostic;}
    private long elapsed(){return Math.min(120000,Math.max(0,owner.nowMs()-initAt));}
    private void record(Diagnostic reason){
        if(diagnostic==Diagnostic.NONE&&reason!=null&&reason!=Diagnostic.NONE){
            diagnostic=reason;failureMs=elapsed();
        }
    }
    private boolean initializing,ready,timerPending,closed;
    private Status status=Status.IDLE;
    StreamingTtsAdapter(Owner owner,Factory factory,StatusListener listener){
        this(owner,factory,listener,new TtsPlaybackCoordinator<>(),5000,100);
    }
    StreamingTtsAdapter(Owner owner,Factory factory,StatusListener listener,TtsPlaybackCoordinator<G> player,
                        long initTimeoutMs,long tickMs){
        this.owner=Objects.requireNonNull(owner);this.factory=Objects.requireNonNull(factory);
        statusListener=Objects.requireNonNull(listener);this.player=Objects.requireNonNull(player);
        if(initTimeoutMs<1||initTimeoutMs>30000||tickMs<1||tickMs>1000)throw new IllegalArgumentException("invalid adapter deadlines");
        this.initTimeoutMs=initTimeoutMs;this.tickMs=tickMs;
    }
    Status status(){requireOwner();return status;}
    TtsPlaybackCoordinator.Start start(G request,long generation,TtsPlaybackCoordinator.Source source,
                                       boolean explicitlyAuthorized,Locale locale){
        requireOwner();
        if(closed)return TtsPlaybackCoordinator.Start.CLOSED;
        if(locale==null||locale.getLanguage().isEmpty()||locale.toLanguageTag().length()>64){
            if(!active()&&player.pendingStop()==null)change(Status.INVALID_LOCALE);
            return TtsPlaybackCoordinator.Start.INVALID;
        }
        TtsPlaybackCoordinator.Start result=player.start(request,generation,source,explicitlyAuthorized,owner.nowMs());
        if(result==TtsPlaybackCoordinator.Start.DENIED){change(Status.DENIED);return result;}
        if(result!=TtsPlaybackCoordinator.Start.STARTED)return result;
        ticket=request;initAt=owner.nowMs();initializing=true;ready=false;
        diagnostic=Diagnostic.NONE;initReadyMs=firstDispatchMs=firstStartMs=failureMs=-1;
        Object epoch=new Object();engineEpoch=epoch;
        change(Status.INITIALIZING);
        // A status listener may synchronously close or interrupt this generation.
        if(!current(epoch)||!initializing)return result;
        Engine opened=null;
        try{
            opened=factory.open(locale,new Listener(){
                public void initialized(Init value){owner.post(()->onInit(epoch,value));}
                public void started(String id){owner.post(()->callback(epoch,id,0,Diagnostic.NONE));}
                public void done(String id){owner.post(()->callback(epoch,id,1,Diagnostic.NONE));}
                public void error(String id){error(id,Diagnostic.CALLBACK_GENERIC);}
                public void error(String id,Diagnostic reason){owner.post(()->callback(epoch,id,2,reason));}
            });
        }catch(RuntimeException failure){/* unavailable engine */}
        if(!current(epoch)||!initializing){
            if(opened!=null)try{opened.shutdown();}catch(RuntimeException ignored){}
            return result;
        }
        engine=opened;
        if(engine==null){failInit(Status.INIT_FAILED);return result;}
        schedule();return result;
    }
    TtsPlaybackCoordinator.Offer offer(G request,long ordinal,String sentence){
        requireOwner();
        boolean wasCurrent=active()&&request==ticket;
        TtsPlaybackCoordinator.Offer result=player.offer(request,ordinal,sentence);
        if(wasCurrent){
            settle(null);
            if(active())pump();
        }
        return result;
    }
    /** Only after genuine successful upstream completion and all segmenter batches. */
    boolean finishInput(G request){
        requireOwner();boolean ok=player.finishInput(request);
        if(ok){settle(null);if(active())pump();}
        return ok;
    }
    boolean stop(G request,TtsPlaybackCoordinator.Reason reason){
        requireOwner();boolean ok=player.stop(request,reason);
        if(ok)settle(null);
        return ok;
    }
    @Override public void close(){
        requireOwner();if(closed)return;closed=true;player.close();settle(Status.CLOSED);
    }
    private void requireOwner(){if(!owner.isOwnerThread())throw new IllegalStateException("speech owner thread required");}
    private boolean active(){
        TtsPlaybackCoordinator.State state=player.state();
        return state==TtsPlaybackCoordinator.State.ACCEPTING||state==TtsPlaybackCoordinator.State.DRAINING;
    }
    private boolean current(Object epoch){return !closed&&active()&&epoch!=null&&epoch==engineEpoch;}
    private void onInit(Object epoch,Init value){
        requireOwner();if(!current(epoch)||!initializing)return;
        if(owner.nowMs()-initAt>=initTimeoutMs){failInit(Status.INIT_TIMEOUT);return;}
        if(value!=Init.READY){failInit(value==Init.NO_OFFLINE_VOICE?Status.NO_OFFLINE_VOICE:Status.INIT_FAILED);return;}
        initializing=false;ready=true;initReadyMs=elapsed();change(Status.READY);pump();
    }
    private void failInit(Status failure){
        record(failure==Status.INIT_TIMEOUT?Diagnostic.INIT_DEADLINE
            :failure==Status.NO_OFFLINE_VOICE?Diagnostic.NO_OFFLINE_VOICE:Diagnostic.INIT_UNAVAILABLE);
        player.stop(ticket,TtsPlaybackCoordinator.Reason.SOURCE_ERROR);
        settle(failure);
    }
    private void callback(Object epoch,String id,int kind,Diagnostic detail){
        requireOwner();if(!current(epoch)||!ready)return;
        long now=owner.nowMs();
        TtsPlaybackCoordinator.Callback result=kind==0?player.onStart(id,now):kind==1?player.onDone(id,now):player.onError(id,now);
        if(result==TtsPlaybackCoordinator.Callback.ACCEPTED){
            if(kind==0&&firstStartMs<0)firstStartMs=elapsed();
            if(kind==2)record(detail==null||detail==Diagnostic.NONE?Diagnostic.CALLBACK_GENERIC:detail);
        }
        if(result==TtsPlaybackCoordinator.Callback.ACCEPTED||result==TtsPlaybackCoordinator.Callback.TIMED_OUT){
            settle(null);
            if(active()&&kind!=0)pump();
        }
        // Stale/duplicate/invalid-time callbacks cannot schedule playback.
    }
    private void pump(){
        requireOwner();
        if(!active()||!ready||engine==null)return;
        TtsPlaybackCoordinator.Utterance<G> item=player.poll(ticket,owner.nowMs());
        if(item==null){settle(null);if(active()&&player.outstandingCount()==0)change(Status.READY);return;}
        // No other owner action can interleave claim and the actual platform call.
        if(!player.claimSpeak(item,owner.nowMs())){settle(null);return;}
        if(firstDispatchMs<0)firstDispatchMs=elapsed();
        boolean ok;Diagnostic detail=Diagnostic.SPEAK_REJECTED;
        try{
            ok=engine.speak(item.id,item.text);
            if(!ok)detail=engine.rejectedSpeak();
        }catch(RuntimeException error){ok=false;detail=Diagnostic.SPEAK_EXCEPTION;}
        if(ok){change(Status.SPEAKING);schedule();}
        else{
            if(player.onError(item.id,owner.nowMs())==TtsPlaybackCoordinator.Callback.ACCEPTED)
                record(detail==null||detail==Diagnostic.NONE?Diagnostic.SPEAK_REJECTED:detail);
            settle(null);
        }
    }
    private void tick(){
        requireOwner();timerPending=false;
        if(!active())return;
        if(initializing&&owner.nowMs()-initAt>=initTimeoutMs)failInit(Status.INIT_TIMEOUT);
        else{
            player.tick(ticket,owner.nowMs());settle(null);
            if(active()){pump();schedule();}
        }
    }
    private void schedule(){
        if(active()&&(initializing||player.outstandingCount()>0)&&!timerPending){timerPending=true;owner.postDelayed(timer,tickMs);}
    }
    private void cancelTimer(){if(timerPending){timerPending=false;owner.remove(timer);}}
    private void settle(Status override){
        if(active())return;
        if(player.reason()==TtsPlaybackCoordinator.Reason.START_TIMEOUT)record(Diagnostic.START_DEADLINE);
        if(player.reason()==TtsPlaybackCoordinator.Reason.PLAYBACK_TIMEOUT)record(Diagnostic.PLAYBACK_DEADLINE);
        cancelTimer();initializing=false;ready=false;engineEpoch=null;
        TtsPlaybackCoordinator.StopRequest<G> barrier=player.pendingStop();
        Engine old=engine;engine=null;
        boolean stopped=false,discarded=false;
        if(old!=null){
            if(barrier!=null)try{stopped=old.stop();}catch(RuntimeException ignored){}
            try{discarded=old.shutdown();}catch(RuntimeException ignored){}
        }
        if(barrier!=null){
            if(stopped||discarded)player.acknowledgeStop(barrier);
            else{change(Status.STOP_UNCONFIRMED);return;}
        }
        if(override!=null){change(override);return;}
        switch(player.state()){
            case COMPLETE:change(Status.COMPLETE);break;
            case DENIED:change(Status.DENIED);break;
            case CLOSED:change(Status.CLOSED);break;
            case STOPPED:change(player.reason()==TtsPlaybackCoordinator.Reason.SOURCE_ERROR
                ?Status.SPEECH_SOURCE_ERROR:Status.STOPPED);break;
            case FAILED:
                switch(player.reason()){
                    case OVERLOADED:change(Status.SPEECH_OVERLOADED);break;
                    case LIMIT:change(Status.SPEECH_LIMIT);break;
                    case INVALID_SEGMENT:case ORDER_GAP:case SOURCE_ERROR:change(Status.SPEECH_SOURCE_ERROR);break;
                    case START_TIMEOUT:change(Status.START_TIMEOUT);break;
                    case PLAYBACK_TIMEOUT:change(Status.PLAYBACK_TIMEOUT);break;
                    default:change(Status.ENGINE_ERROR);
                }break;
            default:break;
        }
    }
    private void change(Status next){
        if(status==next)return;status=next;
        try{statusListener.changed(next);}catch(RuntimeException ignored){}
    }
}
