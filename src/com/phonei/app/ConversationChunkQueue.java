package com.phonei.app;

import java.util.*;

/** Shared in-memory processing queue. No Android, wire, audio, approval or persistence API.
 * A platform owner admits opaque requests and drains them fairly; adapters dispatch only to
 * the exact ticket. Strings are retained only until drained, cancelled or abandoned. Callers
 * must not enqueue credentials or treat input, output or a terminal as execution authority.
 */
final class ConversationChunkQueue implements AutoCloseable {
    enum Stream { INPUT, OUTPUT_TEXT, OUTPUT_SPEECH }
    enum Kind {
        TEXT_INPUT(Stream.INPUT), VOICE_PARTIAL(Stream.INPUT), VOICE_FINAL(Stream.INPUT),
        OUTPUT_TEXT(Stream.OUTPUT_TEXT), OUTPUT_SPEECH_TEXT(Stream.OUTPUT_SPEECH),
        COMPLETE(null), ERROR(null), CANCELLED(null);
        final Stream stream;
        Kind(Stream stream){this.stream=stream;}
        boolean terminal(){return stream==null;}
    }
    enum Failure { TIMEOUT, INCOMPLETE, REFUSAL, INVALID, UNAVAILABLE, RATE_LIMIT, LIMIT, OVERLOADED, SOURCE_FAILED }
    enum Result { ACCEPTED, BACKPRESSURE, STALE, DUPLICATE, GAP, INVALID, LIMIT, TERMINAL, CLOSED }
    enum AdmissionStatus { STARTED, CLOSED, INVALID, ACTIVE_CONVERSATION, DUPLICATE_REQUEST, BUSY, GENERATION_EXHAUSTED }

    static final class Limits {
        final int active,globalEvents,globalBytes,requestEvents,requestBytes,chunkBytes,totalChunks,totalBytes;
        Limits(int active,int globalEvents,int globalBytes,int requestEvents,int requestBytes,int chunkBytes,
               int totalChunks,int totalBytes){
            // Reserve a full share, including one terminal event, for every admitted request.
            // No request can borrow another request's share and starve it.
            if(active<1||active>8||globalEvents<2||globalEvents>128||globalBytes<1||globalBytes>256*1024
                    ||requestEvents<2||requestEvents>globalEvents/active||requestBytes<1||requestBytes>globalBytes/active
                    ||chunkBytes<1||chunkBytes>requestBytes||chunkBytes>8*1024
                    ||totalChunks<1||totalChunks>4096||totalBytes<chunkBytes||totalBytes>1024*1024)
                throw new IllegalArgumentException("Invalid bounded processing limits");
            this.active=active;this.globalEvents=globalEvents;this.globalBytes=globalBytes;
            this.requestEvents=requestEvents;this.requestBytes=requestBytes;this.chunkBytes=chunkBytes;
            this.totalChunks=totalChunks;this.totalBytes=totalBytes;
        }
        static Limits platform(){return new Limits(4,64,64*1024,16,16*1024,4*1024,2048,256*1024);}
        static Limits foreground(){return new Limits(1,64,64*1024,64,64*1024,4*1024,2048,256*1024);}
    }
    static final class Ticket {
        final UUID conversationId,requestId;
        final long generation;
        private Ticket(UUID conversationId,UUID requestId,long generation){
            this.conversationId=conversationId;this.requestId=requestId;this.generation=generation;
        }
    }
    static final class Admission {
        final AdmissionStatus status;
        final Ticket ticket;
        private Admission(AdmissionStatus status,Ticket ticket){this.status=status;this.ticket=ticket;}
    }
    /** Partial voice text is a replacement snapshot, never an appended or submitted command.
     * Data ordinal is zero-based per source stream; sequence is one-based across accepted events
     * of this ticket. Cross-ticket drain order is deliberately fair, not wall-clock order.
     * A local terminal has ordinal -1 and no source stream. No raw provider error is retained.
     */
    static final class Event {
        final Ticket ticket;
        final long sequence,ordinal;
        final Kind kind;
        final Stream stream;
        final String text;
        final Failure failure;
        final int utf8Bytes;
        private Event(Ticket ticket,long sequence,Kind kind,Stream stream,long ordinal,String text,Failure failure,int bytes){
            this.ticket=ticket;this.sequence=sequence;this.kind=kind;this.stream=stream;this.ordinal=ordinal;
            this.text=text;this.failure=failure;this.utf8Bytes=bytes;
        }
        boolean terminal(){return kind.terminal();}
    }
    static final class Stats {
        final int activeRequests,pendingEvents,pendingBytes;
        private Stats(int active,int events,int bytes){activeRequests=active;pendingEvents=events;pendingBytes=bytes;}
    }
    private static final class Slot {
        final Ticket ticket;
        final ArrayDeque<Event> pending=new ArrayDeque<>();
        final long[] nextOrdinal=new long[Stream.values().length];
        long sequence,lastDrained,terminalSequence;
        int queuedBytes,acceptedChunks,acceptedBytes;
        boolean sealed,cancelled,terminalDrained;
        Slot(Ticket ticket){this.ticket=ticket;}
    }
    private final Limits limits;
    private final Map<Ticket,Slot> slots=new LinkedHashMap<>();
    private final ArrayDeque<Ticket> turns=new ArrayDeque<>();
    private long generation;
    private int pendingEvents,pendingBytes;
    private boolean closed;

    ConversationChunkQueue(){this(Limits.foreground());}
    ConversationChunkQueue(Limits limits){this.limits=Objects.requireNonNull(limits);}
    /** Only one request per opaque conversation, and no unbounded history of IDs. */
    synchronized Admission begin(UUID conversationId,UUID requestId){
        if(closed)return admission(AdmissionStatus.CLOSED,null);
        if(!valid(conversationId)||!valid(requestId))return admission(AdmissionStatus.INVALID,null);
        for(Ticket ticket:slots.keySet()){
            if(ticket.requestId.equals(requestId))return admission(AdmissionStatus.DUPLICATE_REQUEST,null);
            if(ticket.conversationId.equals(conversationId))return admission(AdmissionStatus.ACTIVE_CONVERSATION,null);
        }
        if(slots.size()>=limits.active)return admission(AdmissionStatus.BUSY,null);
        if(generation==Long.MAX_VALUE)return admission(AdmissionStatus.GENERATION_EXHAUSTED,null);
        Ticket ticket=new Ticket(conversationId,requestId,++generation);
        slots.put(ticket,new Slot(ticket));turns.addLast(ticket);
        return admission(AdmissionStatus.STARTED,ticket);
    }
    /** Non-blocking offer. A declined chunk consumes no ordinal or sequence. No retry is hidden. */
    synchronized Result offer(Ticket ticket,Kind kind,long ordinal,String text){
        Slot slot=slots.get(ticket);Result state=producerState(slot);if(state!=Result.ACCEPTED)return state;
        if(kind==null||kind.terminal())return Result.INVALID;
        Result order=order(slot,kind.stream,ordinal);if(order!=Result.ACCEPTED)return order;
        int bytes=utf8Length(text,limits.chunkBytes);
        if(bytes<0)return bytes==-1?Result.INVALID:Result.LIMIT;
        if(slot.acceptedChunks>=limits.totalChunks||bytes>limits.totalBytes-slot.acceptedBytes)return Result.LIMIT;
        if(slot.pending.size()>=limits.requestEvents-1||bytes>limits.requestBytes-slot.queuedBytes
                ||pendingEvents>=limits.globalEvents||bytes>limits.globalBytes-pendingBytes)
            return Result.BACKPRESSURE;
        enqueue(slot,new Event(ticket,++slot.sequence,kind,kind.stream,ordinal,text,null,bytes));
        slot.nextOrdinal[kind.stream.ordinal()]++;slot.acceptedChunks++;slot.acceptedBytes+=bytes;
        return Result.ACCEPTED;
    }
    /** Streaming adapters consume their protocol start locally; first source ordinal is zero.
     * A source completion or safe sourced error must have the next ordinal on that stream.
     */
    synchronized Result complete(Ticket ticket,Stream stream,long ordinal){return sourcedTerminal(ticket,stream,ordinal,Kind.COMPLETE,null);}
    synchronized Result fail(Ticket ticket,Stream stream,long ordinal,Failure failure){
        return sourcedTerminal(ticket,stream,ordinal,Kind.ERROR,failure);
    }
    synchronized Result cancel(Ticket ticket,Stream stream,long ordinal){return sourcedTerminal(ticket,stream,ordinal,Kind.CANCELLED,null);}
    /** A coordinator can terminate on malformed transport or exhausted budgets without inventing
     * a source ordinal. This emits one fixed-status error, not a retry or a raw provider string.
     */
    synchronized Result fail(Ticket ticket,Failure failure){
        Slot slot=slots.get(ticket);Result state=producerState(slot);if(state!=Result.ACCEPTED)return state;
        if(failure==null)return Result.INVALID;
        return seal(slot,Kind.ERROR,null,-1,failure);
    }
    /** Cancel before a terminal is accepted; discard undelivered chunks and invalidate already
     * drained data. A previously sealed terminal is immutable; abandon() can invalidate the
     * complete old generation if its consumer is leaving, without minting a second terminal.
     */
    synchronized Result cancel(Ticket ticket){
        Slot slot=slots.get(ticket);Result state=producerState(slot);if(state!=Result.ACCEPTED)return state;
        return seal(slot,Kind.CANCELLED,null,-1,null);
    }
    private Result sourcedTerminal(Ticket ticket,Stream stream,long ordinal,Kind kind,Failure failure){
        Slot slot=slots.get(ticket);Result state=producerState(slot);if(state!=Result.ACCEPTED)return state;
        if(kind==Kind.ERROR&&failure==null)return Result.INVALID;
        Result order=order(slot,stream,ordinal);if(order!=Result.ACCEPTED)return order;
        slot.nextOrdinal[stream.ordinal()]++;
        return seal(slot,kind,stream,ordinal,failure);
    }
    private Result seal(Slot slot,Kind kind,Stream stream,long ordinal,Failure failure){
        if(kind==Kind.CANCELLED){clearPending(slot);slot.cancelled=true;}
        slot.sealed=true;slot.terminalSequence=++slot.sequence;
        enqueue(slot,new Event(slot.ticket,slot.terminalSequence,kind,stream,ordinal,null,failure,0));
        return Result.ACCEPTED;
    }
    private Result producerState(Slot slot){
        if(closed)return Result.CLOSED;
        if(slot==null)return Result.STALE;
        return slot.sealed?Result.TERMINAL:Result.ACCEPTED;
    }
    private static Result order(Slot slot,Stream stream,long ordinal){
        if(stream==null||ordinal<0)return Result.INVALID;
        long next=slot.nextOrdinal[stream.ordinal()];
        if(ordinal<next)return Result.DUPLICATE;
        if(ordinal>next)return Result.GAP;
        return Result.ACCEPTED;
    }
    private void enqueue(Slot slot,Event event){
        slot.pending.addLast(event);slot.queuedBytes+=event.utf8Bytes;
        pendingEvents++;pendingBytes+=event.utf8Bytes;
    }
    /** A single platform consumer drains at most one event per request per round. In-request
     * order never changes. A too-small byte budget does not split or skip that request's head;
     * callers should allow at least one maximum-sized chunk to guarantee forward progress.
     */
    synchronized List<Event> drainFair(int eventBudget,int byteBudget){
        if(closed||eventBudget<1||byteBudget<0||turns.isEmpty())return Collections.emptyList();
        int cap=Math.min(eventBudget,limits.globalEvents),remaining=Math.min(byteBudget,limits.globalBytes);
        List<Event> result=new ArrayList<>();int idle=0;
        while(result.size()<cap&&idle<turns.size()){
            Ticket ticket=turns.removeFirst();turns.addLast(ticket);
            Slot slot=slots.get(ticket);Event next=slot.pending.peekFirst();
            if(next==null||next.utf8Bytes>remaining){idle++;continue;}
            slot.pending.removeFirst();slot.queuedBytes-=next.utf8Bytes;pendingEvents--;pendingBytes-=next.utf8Bytes;
            remaining-=next.utf8Bytes;slot.lastDrained=next.sequence;
            if(next.terminal())slot.terminalDrained=true;
            result.add(next);idle=0;
        }
        return Collections.unmodifiableList(result);
    }
    /** Adapters must check immediately before rendering or TTS, and enforce monotonically
     * increasing delivered sequence themselves. Never use this as authorization for an action.
     * Once a terminal is acknowledged/abandoned or the queue closes, its entire ticket is stale.
     */
    synchronized boolean mayDeliver(Event event){
        Slot slot=event==null?null:slots.get(event.ticket);
        if(closed||slot==null||event.sequence<1||event.sequence>slot.lastDrained)return false;
        if(event.terminal())return slot.terminalDrained&&event.sequence==slot.terminalSequence;
        return !slot.cancelled;
    }
    /** Consumers release a request after its exact terminal was drained and handled. Until then
     * the generation remains current for already dispatched events and consumes an active slot.
     */
    synchronized boolean acknowledgeTerminal(Ticket ticket,long sequence){
        Slot slot=slots.get(ticket);
        if(closed||slot==null||!slot.terminalDrained||sequence!=slot.terminalSequence)return false;
        remove(slot);return true;
    }
    /** Lifecycle/navigation owner explicitly abandons a request; no later callback is current. */
    synchronized boolean abandon(Ticket ticket){
        Slot slot=slots.get(ticket);if(slot==null)return false;remove(slot);return true;
    }
    synchronized boolean current(Ticket ticket){return !closed&&slots.containsKey(ticket);}
    synchronized Stats stats(){return new Stats(slots.size(),pendingEvents,pendingBytes);}
    private void clearPending(Slot slot){
        pendingEvents-=slot.pending.size();pendingBytes-=slot.queuedBytes;
        slot.pending.clear();slot.queuedBytes=0;
    }
    private void remove(Slot slot){clearPending(slot);slots.remove(slot.ticket);turns.remove(slot.ticket);}
    @Override public synchronized void close(){
        closed=true;for(Slot slot:slots.values())clearPending(slot);slots.clear();turns.clear();
    }
    private static Admission admission(AdmissionStatus status,Ticket ticket){return new Admission(status,ticket);}
    private static boolean valid(UUID id){return id!=null&&(id.getMostSignificantBits()!=0||id.getLeastSignificantBits()!=0);}
    /** Exact UTF-8 length without allocating a potential oversized byte array. Reject malformed
     * UTF-16 rather than silently charging replacement bytes. -1 invalid; -2 too large.
     */
    private static int utf8Length(String text,int limit){
        if(text==null||text.isEmpty())return -1;
        if(text.length()>limit)return -2;
        int size=0;
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);int bytes;
            if(c<0x80)bytes=1;else if(c<0x800)bytes=2;
            else if(Character.isHighSurrogate(c)){
                if(++i==text.length()||!Character.isLowSurrogate(text.charAt(i)))return -1;
                bytes=4;
            }else if(Character.isLowSurrogate(c))return -1;else bytes=3;
            if(bytes>limit-size)return -2;size+=bytes;
        }
        return size;
    }
}
