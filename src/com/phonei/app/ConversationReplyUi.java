package com.phonei.app;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owner-thread projection of the shared queue. Source adapters only write queue
 * events and signal availability; they never post text or commit a transcript.
 * The same ticket identity governs network cancellation, temporary presentation,
 * and one final reply. No Android, endpoint, logging or persistence dependency.
 */
final class ConversationReplyUi implements AutoCloseable {
    static final int MAX_UTF16 = 24000, MAX_TEXT_BYTES = 48000;
    private static final int DRAIN_EVENTS = 8, DRAIN_BYTES = 8 * 1024;

    interface Owner {
        boolean isOwnerThread();
        /** Enqueue, never invoke inline. */
        void post(Runnable action);
    }

    interface Source {
        /** Launch I/O off-owner; on each accepted event call signal.run(). */
        void start(ConversationChunkQueue queue, ConversationChunkQueue.Ticket ticket, Runnable signal);
        /** Nonblocking wake for a worker waiting to retry one backpressured frame. */
        void capacityAvailable();
        /** Nonblocking abort, including closing upstream I/O. */
        void cancel();
    }

    interface Sink {
        /** Recheck foreground/home/unlocked and the reviewed credential revision. */
        boolean current(ConversationChunkQueue.Ticket ticket);
        /** Temporary text only. Never treat it as history, a command or an action. */
        void provisional(ConversationChunkQueue.Ticket ticket, String text);
        /** Clear only the temporary view belonging to this exact ticket. */
        void clear(ConversationChunkQueue.Ticket ticket);
        /** Exactly one successful, meaningful complete reply. */
        void complete(ConversationChunkQueue.Ticket ticket, String text);
        /** Fixed safe error enum, not raw transport/provider diagnostics. */
        void failure(ConversationChunkQueue.Ticket ticket, ConversationChunkQueue.Failure failure);
        default void cancelled(ConversationChunkQueue.Ticket ticket){}
    }

    private static final class Turn {
        final ConversationChunkQueue.Ticket ticket;
        final Source source;
        final Sink sink;
        final GatewayBearerGuard guard;
        final StringBuilder text = new StringBuilder();
        long sequence;
        int textBytes,rawChars;
        boolean meaningful;
        Turn(ConversationChunkQueue.Ticket ticket, Source source, Sink sink,GatewayBearerGuard guard) {
            this.ticket=ticket;
            this.source=source;
            this.sink=sink;this.guard=guard;
        }
        void closeGuard(){if(guard!=null)guard.close();}
        void retain(String value){
            text.append(value);
            meaningful=meaningful||value.codePoints().anyMatch(c->!Character.isWhitespace(c)&&!Character.isSpaceChar(c));
        }
    }

    private final ConversationChunkQueue queue;
    private final Owner owner;
    private final Map<ConversationChunkQueue.Ticket, Turn> turns = new IdentityHashMap<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private volatile boolean closed;

    ConversationReplyUi(Owner owner) {
        this(owner, new ConversationChunkQueue(ConversationChunkQueue.Limits.platform()));
    }

    ConversationReplyUi(Owner owner, ConversationChunkQueue queue) {
        this.owner=Objects.requireNonNull(owner);
        this.queue=Objects.requireNonNull(queue);
    }

    ConversationChunkQueue.Admission begin(UUID conversation, UUID request, Source source, Sink sink) {
        return begin(conversation,request,source,sink,null);
    }
    ConversationChunkQueue.Admission begin(UUID conversation, UUID request, Source source, Sink sink,GatewayBearerGuard guard) {
        requireOwner();
        Objects.requireNonNull(source);
        Objects.requireNonNull(sink);
        ConversationChunkQueue.Admission admission=queue.begin(conversation,request);
        if(admission.status!=ConversationChunkQueue.AdmissionStatus.STARTED){if(guard!=null)guard.close();return admission;}
        Turn turn=new Turn(admission.ticket,source,sink,guard);
        turns.put(turn.ticket,turn);
        if(!sink.current(turn.ticket)){abort(turn,null);return admission;}
        try {
            source.start(queue,turn.ticket,this::signal);
        } catch (RuntimeException failure) {
            abort(turn,ConversationChunkQueue.Failure.UNAVAILABLE);
        }
        return admission;
    }

    /** Call on Stop, navigation, screen-off/lock, credential change and pause. */
    boolean cancel(ConversationChunkQueue.Ticket ticket) {
        requireOwner();
        Turn turn=turns.get(ticket);
        if(turn==null)return false;
        abort(turn,null);
        return true;
    }

    private void signal() {
        if(!closed&&scheduled.compareAndSet(false,true))owner.post(this::drain);
    }

    private void drain() {
        requireOwner();
        scheduled.set(false);
        if(closed)return;
        List<ConversationChunkQueue.Event> events=queue.drainFair(DRAIN_EVENTS,DRAIN_BYTES);
        Set<Turn> changed=new LinkedHashSet<>();
        Set<Turn> capacity=new LinkedHashSet<>();
        for(ConversationChunkQueue.Event event:events){
            Turn turn=turns.get(event.ticket);
            if(turn==null)continue;
            capacity.add(turn);
            if(!queue.mayDeliver(event))continue;
            if(!turn.sink.current(turn.ticket)){abort(turn,null); continue;}
            // Cancel discards pending events by design, so its sequence can jump.
            if(event.kind!=ConversationChunkQueue.Kind.CANCELLED&&event.sequence!=turn.sequence+1){
                abort(turn,ConversationChunkQueue.Failure.INVALID);continue;
            }
            turn.sequence=event.sequence;
            if(event.terminal()){
                changed.remove(turn);
                terminal(turn,event);
                continue;
            }
            if(event.kind!=ConversationChunkQueue.Kind.OUTPUT_TEXT){
                abort(turn,ConversationChunkQueue.Failure.INVALID);continue;
            }
            if(event.text.length()>MAX_UTF16-turn.rawChars||event.utf8Bytes>MAX_TEXT_BYTES-turn.textBytes){
                abort(turn,ConversationChunkQueue.Failure.LIMIT);continue;
            }
            turn.rawChars+=event.text.length();turn.textBytes+=event.utf8Bytes;
            try{
                String safe=turn.guard==null?event.text:turn.guard.push(event.text);
                if(!safe.isEmpty()){turn.retain(safe);changed.add(turn);}
            }catch(GatewayBearerGuard.Blocked blocked){abort(turn,ConversationChunkQueue.Failure.INVALID);}
        }
        for(Turn turn:changed){
            if(turns.get(turn.ticket)!=turn)continue;
            if(!turn.sink.current(turn.ticket)){abort(turn,null);continue;}
            turn.sink.provisional(turn.ticket,turn.text.toString());
        }
        // Render before granting more source capacity. One UI post is bounded.
        for(Turn turn:capacity){
            if(turns.get(turn.ticket)!=turn||!queue.current(turn.ticket))continue;
            try { turn.source.capacityAvailable(); }
            catch (RuntimeException ignored) { abort(turn,ConversationChunkQueue.Failure.UNAVAILABLE); }
        }
        if(queue.stats().pendingEvents>0)signal();
    }

    private void terminal(Turn turn, ConversationChunkQueue.Event event) {
        if(!queue.acknowledgeTerminal(turn.ticket,event.sequence)){abort(turn,ConversationChunkQueue.Failure.INVALID);return;}
        turns.remove(turn.ticket);
        try{
            turn.sink.clear(turn.ticket);
            if(!turn.sink.current(turn.ticket)){turn.sink.cancelled(turn.ticket);return;}
            if(event.kind==ConversationChunkQueue.Kind.COMPLETE){
                try{if(turn.guard!=null)turn.retain(turn.guard.finish());}
                catch(GatewayBearerGuard.Blocked blocked){
                    turn.sink.failure(turn.ticket,ConversationChunkQueue.Failure.INVALID);return;
                }
                if(turn.meaningful)turn.sink.complete(turn.ticket,turn.text.toString());
                else turn.sink.failure(turn.ticket,ConversationChunkQueue.Failure.INCOMPLETE);
            }else if(event.kind!=ConversationChunkQueue.Kind.CANCELLED){
                turn.sink.failure(turn.ticket,event.failure==null?ConversationChunkQueue.Failure.INCOMPLETE:event.failure);
            }else turn.sink.cancelled(turn.ticket);
        }finally{turn.closeGuard();}
    }

    private void abort(Turn turn, ConversationChunkQueue.Failure failure) {
        if(turns.remove(turn.ticket)!=turn)return;
        queue.abandon(turn.ticket);turn.closeGuard();
        try {turn.source.cancel();}catch(RuntimeException ignored){/* Drop old generation regardless. */}
        turn.sink.clear(turn.ticket);
        if(failure!=null&&turn.sink.current(turn.ticket))turn.sink.failure(turn.ticket,failure);
        else turn.sink.cancelled(turn.ticket);
    }

    @Override public void close(){
        requireOwner();
        if(closed)return;
        closed=true;
        for(Turn turn:new ArrayList<>(turns.values()))abort(turn,null);
        queue.close();
    }
    private void requireOwner(){
        if(!owner.isOwnerThread())throw new IllegalStateException("reply UI owner thread required");
    }
}
