package com.phonei.app;

import java.util.*;

/**
 * Bounded downstream speech policy, separate from the global text queue.
 * G is the admitted request ticket (use ConversationChunkQueue.Ticket in the
 * adapter). Identity, explicit consent and monotonic generation are required.
 * No platform speech calls, actions, network, logs or persistence.
 */
final class TtsPlaybackCoordinator<G> implements AutoCloseable {
    enum Source { REVIEWED_ASSISTANT_TEXT, STT_DRAFT, ACTION_REVIEW, OTHER }
    enum State { IDLE, ACCEPTING, DRAINING, COMPLETE, DENIED, STOPPED, FAILED, CLOSED }
    enum Reason { NONE, NOT_AUTHORIZED, USER_STOP, INTERRUPTED, SOURCE_CANCELLED, SOURCE_ERROR,
        OVERLOADED, LIMIT, INVALID_SEGMENT, ORDER_GAP, ENGINE_ERROR, START_TIMEOUT, PLAYBACK_TIMEOUT, CLOSED }
    enum Start { STARTED, DENIED, STALE, BUSY, STOP_PENDING, INVALID, CLOSED }
    enum Offer { ACCEPTED, SKIPPED_WHITESPACE, STALE, DUPLICATE, GAP, INVALID, LIMIT, OVERLOADED, SEALED }
    enum Callback { ACCEPTED, DUPLICATE, STALE, INVALID_TIME, TIMED_OUT }
    static final class Limits {
        final int outstanding,bytes,segmentChars,totalSegments,totalBytes;
        final long startTimeoutMs,playbackTimeoutMs;
        Limits(int outstanding,int bytes,int segmentChars,int totalSegments,int totalBytes,long startTimeoutMs,long playbackTimeoutMs){
            if(outstanding<1||outstanding>32||bytes<1||bytes>32768||segmentChars<1||segmentChars>256
                ||totalSegments<outstanding||totalSegments>4096||totalBytes<bytes||totalBytes>262144
                ||startTimeoutMs<1||startTimeoutMs>30000||playbackTimeoutMs<1||playbackTimeoutMs>120000)
                throw new IllegalArgumentException("invalid speech bounds");
            this.outstanding=outstanding;this.bytes=bytes;this.segmentChars=segmentChars;
            this.totalSegments=totalSegments;this.totalBytes=totalBytes;
            this.startTimeoutMs=startTimeoutMs;this.playbackTimeoutMs=playbackTimeoutMs;
        }
        static Limits foreground(){return new Limits(8,6144,256,256,48000,5000,30000);}
    }
    static final class Utterance<G> {
        final G ticket;
        final long generation,ordinal;
        final String id,text;
        final int utf8Bytes;
        private Utterance(G ticket,long generation,long ordinal,String id,String text,int utf8Bytes){
            this.ticket=ticket;this.generation=generation;this.ordinal=ordinal;this.id=id;
            this.text=text;this.utf8Bytes=utf8Bytes;
        }
    }
    /** Engine stop acknowledgement is a serialized adapter barrier, not sound proof.
     * Contains no content; a new generation cannot be admitted until acknowledged.
     */
    static final class StopRequest<G> {
        final G ticket;
        final long generation;
        final String utteranceId;
        final Reason reason;
        private StopRequest(G ticket,long generation,String id,Reason reason){
            this.ticket=ticket;this.generation=generation;utteranceId=id;this.reason=reason;
        }
    }
    private final Limits limits;
    private final String namespace="phonei-tts-"+UUID.randomUUID();
    private final ArrayDeque<Utterance<G>> waiting=new ArrayDeque<>();
    private G current;
    private long lastGeneration,lastNow=-1,nextOrdinal,dispatchAt,startedAt=-1;
    private int outstandingBytes,totalSegments,totalBytes;
    // O(1), content-free evidence for the currently admitted generation only.
    // An actual start and done can both arrive between two owner/UI observations;
    // never infer a start from speak(), a dispatch, or even an accepted done.
    private int acceptedStarts,acceptedDones;
    synchronized int acceptedStarts(){return acceptedStarts;}
    synchronized int acceptedDones(){return acceptedDones;}
    private State state=State.IDLE;
    private Reason reason=Reason.NONE;
    private Utterance<G> inFlight;
    private boolean claimed;
    private StopRequest<G> stopRequest;
    TtsPlaybackCoordinator(){this(Limits.foreground());}
    TtsPlaybackCoordinator(Limits limits){this.limits=Objects.requireNonNull(limits);}
    synchronized State state(){return state;}
    synchronized Reason reason(){return reason;}
    synchronized int outstandingCount(){return waiting.size()+(inFlight==null?0:1);}
    synchronized int outstandingBytes(){return outstandingBytes;}
    synchronized Start start(G ticket,long generation,Source source,boolean explicitlyAuthorized,long nowMs){
        if(state==State.CLOSED)return Start.CLOSED;
        if(ticket==null||generation<=0||source==null||nowMs<0)return Start.INVALID;
        if(ticket==current||generation<=lastGeneration)return Start.STALE;
        if(stopRequest!=null)return Start.STOP_PENDING;
        if(active())return Start.BUSY;
        if(!time(nowMs))return Start.INVALID;
        current=ticket;lastGeneration=generation;nextOrdinal=0;acceptedStarts=0;acceptedDones=0;
        totalSegments=0;totalBytes=0;outstandingBytes=0;reason=Reason.NONE;
        if(!explicitlyAuthorized||source!=Source.REVIEWED_ASSISTANT_TEXT){
            state=State.DENIED;reason=Reason.NOT_AUTHORIZED;return Start.DENIED;
        }
        state=State.ACCEPTING;return Start.STARTED;
    }
    synchronized Offer offer(G ticket,long ordinal,String segment){
        if(!same(ticket))return Offer.STALE;
        if(state!=State.ACCEPTING)return Offer.SEALED;
        if(ordinal<0){terminate(State.FAILED,Reason.INVALID_SEGMENT);return Offer.INVALID;}
        if(ordinal<nextOrdinal)return Offer.DUPLICATE;
        if(ordinal>nextOrdinal){terminate(State.FAILED,Reason.ORDER_GAP);return Offer.GAP;}
        if(segment==null||segment.isEmpty()){terminate(State.FAILED,Reason.INVALID_SEGMENT);return Offer.INVALID;}
        if(segment.length()>limits.segmentChars){terminate(State.FAILED,Reason.LIMIT);return Offer.LIMIT;}
        int size=utf8Length(segment);
        if(size<0){terminate(State.FAILED,Reason.INVALID_SEGMENT);return Offer.INVALID;}
        if(totalSegments>=limits.totalSegments||size>limits.totalBytes-totalBytes){
            terminate(State.FAILED,Reason.LIMIT);return Offer.LIMIT;
        }
        boolean silent=whitespaceOnly(segment);
        if(!silent&&(outstandingCount()>=limits.outstanding||size>limits.bytes-outstandingBytes)){
            // Stop speech for the response rather than blocking text, skipping the
            // middle, or silently dropping/retaining a retryable unbounded queue.
            terminate(State.FAILED,Reason.OVERLOADED);return Offer.OVERLOADED;
        }
        nextOrdinal++;totalSegments++;totalBytes+=size;
        if(silent)return Offer.SKIPPED_WHITESPACE;
        Utterance<G> item=new Utterance<>(current,lastGeneration,ordinal,
            namespace+":"+lastGeneration+":"+ordinal,segment,size);
        waiting.addLast(item);outstandingBytes+=size;
        return Offer.ACCEPTED;
    }
    /** Call only after verified upstream completion and last segmenter's batch. */
    synchronized boolean finishInput(G ticket){
        if(!same(ticket)||state!=State.ACCEPTING)return false;
        state=State.DRAINING;completeIfDrained();return true;
    }
    /** Adapter obtains one utterance, then claims it immediately before engine.speak. */
    synchronized Utterance<G> poll(G ticket,long nowMs){
        if(!same(ticket)||!active()||!time(nowMs)||expire(nowMs)||inFlight!=null)return null;
        inFlight=waiting.pollFirst();
        if(inFlight==null){completeIfDrained();return null;}
        dispatchAt=nowMs;startedAt=-1;claimed=false;return inFlight;
    }
    synchronized boolean maySpeak(Utterance<G> utterance){
        return active()&&stopRequest==null&&!claimed&&utterance!=null&&inFlight==utterance;
    }
    /** Exact one-time dispatch permit. Invoke on the same serialized owner as
     * engine stop/speak, immediately before the platform call. */
    synchronized boolean claimSpeak(Utterance<G> utterance,long nowMs){
        if(!maySpeak(utterance)||!time(nowMs)||expire(nowMs))return false;
        claimed=true;dispatchAt=nowMs;return true;
    }
    synchronized Callback onStart(String id,long nowMs){
        Callback status=callbackStatus(id,nowMs);if(status!=Callback.ACCEPTED)return status;
        if(startedAt>=0)return Callback.DUPLICATE;
        startedAt=nowMs;acceptedStarts++;return Callback.ACCEPTED;
    }
    synchronized Callback onDone(String id,long nowMs){
        Callback status=callbackStatus(id,nowMs);if(status!=Callback.ACCEPTED)return status;
        acceptedDones++;outstandingBytes-=inFlight.utf8Bytes;inFlight=null;startedAt=-1;claimed=false;
        completeIfDrained();return Callback.ACCEPTED;
    }
    /** Also covers an immediate engine.speak() rejection for the exact issued ID. */
    synchronized Callback onError(String id,long nowMs){
        Callback status=callbackStatus(id,nowMs);if(status!=Callback.ACCEPTED)return status;
        terminate(State.FAILED,Reason.ENGINE_ERROR);return Callback.ACCEPTED;
    }
    synchronized boolean tick(G ticket,long nowMs){
        return same(ticket)&&active()&&time(nowMs)&&expire(nowMs);
    }
    synchronized boolean stop(G ticket,Reason why){
        if(!same(ticket)||!active()||!(why==Reason.USER_STOP||why==Reason.INTERRUPTED
                ||why==Reason.SOURCE_CANCELLED||why==Reason.SOURCE_ERROR))return false;
        terminate(State.STOPPED,why);return true;
    }
    synchronized StopRequest<G> pendingStop(){return stopRequest;}
    /**
     * Acknowledge only after the adapter has invoked engine.stop (or discarded
     * that engine) on its serialized owner. Stale acknowledgements cannot clear
     * a different generation's barrier.
     */
    synchronized boolean acknowledgeStop(StopRequest<G> request){
        if(request==null||request!=stopRequest)return false;
        stopRequest=null;return true;
    }
    @Override public synchronized void close(){
        if(state==State.CLOSED)return;
        terminate(State.CLOSED,Reason.CLOSED);
    }
    private boolean same(G ticket){return ticket!=null&&ticket==current;}
    private boolean active(){return state==State.ACCEPTING||state==State.DRAINING;}
    private boolean time(long now){
        if(now<0||now<lastNow)return false;lastNow=now;return true;
    }
    private Callback callbackStatus(String id,long now){
        // Reject stale IDs before they can change clocks, deadlines or state.
        if(!active()||inFlight==null||!claimed||id==null||!inFlight.id.equals(id))return Callback.STALE;
        if(!time(now))return Callback.INVALID_TIME;
        return expire(now)?Callback.TIMED_OUT:Callback.ACCEPTED;
    }
    private boolean expire(long now){
        if(inFlight==null)return false;
        if(startedAt<0&&now-dispatchAt>=limits.startTimeoutMs){
            terminate(State.FAILED,Reason.START_TIMEOUT);return true;
        }
        if(startedAt>=0&&now-startedAt>=limits.playbackTimeoutMs){
            terminate(State.FAILED,Reason.PLAYBACK_TIMEOUT);return true;
        }
        return false;
    }
    private void completeIfDrained(){
        if(state==State.DRAINING&&waiting.isEmpty()&&inFlight==null){state=State.COMPLETE;reason=Reason.NONE;}
    }
    private void terminate(State terminal,Reason why){
        if(inFlight!=null&&claimed&&stopRequest==null)
            stopRequest=new StopRequest<>(inFlight.ticket,inFlight.generation,inFlight.id,why);
        waiting.clear();inFlight=null;outstandingBytes=0;startedAt=-1;claimed=false;state=terminal;reason=why;
    }
    private static int utf8Length(String value){
        int bytes=0;
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(c<0x80)bytes++;else if(c<0x800)bytes+=2;
            else if(Character.isHighSurrogate(c)){
                if(++i>=value.length()||!Character.isLowSurrogate(value.charAt(i)))return -1;bytes+=4;
            }else if(Character.isLowSurrogate(c))return -1;else bytes+=3;
        }
        return bytes;
    }
    private static boolean whitespaceOnly(String value){
        for(int i=0;i<value.length();){
            int cp=value.codePointAt(i);i+=Character.charCount(cp);
            if(!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp))return false;
        }
        return true;
    }
}
