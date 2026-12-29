package com.phonei.app;

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Adapts the reviewed pull decoder to the single app queue. The decoder's one-slot
 * staging queue is drained immediately, not a second app pipeline or reply buffer.
 * A wire terminal is not forwarded until the bounded HTTP entity reaches EOF. */
final class GatewayNdjsonIngress {
    private static final long WAIT_NS=TimeUnit.SECONDS.toNanos(3);
    static final class Capacity {
        private boolean cancelled;
        private long epoch;
        synchronized void cancel(){cancelled=true;notifyAll();}
        synchronized boolean cancelled(){return cancelled;}
        synchronized void available(){epoch++;notifyAll();}
        synchronized long epoch(){return epoch;}
        synchronized boolean await(long before,long deadline)throws InterruptedException{
            while(!cancelled&&epoch==before){
                long left=deadline-System.nanoTime();
                if(left<=0)return false;
                TimeUnit.NANOSECONDS.timedWait(this,left);
            }
            return !cancelled;
        }
    }

    static void transfer(InputStream body,ConversationChunkQueue queue,ConversationChunkQueue.Ticket request,
                         Capacity capacity,Runnable signal){
        try(InputStream entity=new BufferedInputStream(body,4096);
            ConversationChunkQueue staged=new ConversationChunkQueue(new ConversationChunkQueue.Limits(1,2,1024,2,1024,1024,1024,48000))){
            ConversationChunkQueue.Ticket input=staged.begin(request.conversationId,request.requestId).ticket;
            // Keep HTTP entity ownership here so original bridge closing a parsed
            // terminal cannot hide a trailing frame or unterminated HTTP entity.
            try(NdjsonStreamBridge bridge=new NdjsonStreamBridge(new FilterInputStream(entity){
                @Override public void close(){/* This view borrows, never owns, the entity. */}
            },staged,input)){
                while(current(queue,request,capacity)){
                    NdjsonStreamBridge.Progress progress=bridge.pump();
                    if(progress==NdjsonStreamBridge.Progress.START)continue;
                    if(progress==NdjsonStreamBridge.Progress.STOPPED)return;
                    if(progress==NdjsonStreamBridge.Progress.BUSY||progress==NdjsonStreamBridge.Progress.BACKPRESSURE){
                        fail(queue,request,capacity,signal,ConversationChunkQueue.Failure.INVALID);return;
                    }
                    List<ConversationChunkQueue.Event> read=staged.drainFair(1,1024);
                    if(read.size()!=1){
                        fail(queue,request,capacity,signal,ConversationChunkQueue.Failure.INVALID);return;
                    }
                    ConversationChunkQueue.Event event=read.get(0);
                    if(!staged.mayDeliver(event)||!current(queue,request,capacity))return;
                    if(event.terminal()){
                        // A local parser failure (stream==null) must not drain
                        // the rest of the HTTP body. A wire terminal must end it.
                        if(event.stream!=null&&entity.read()!=-1){
                            fail(queue,request,capacity,signal,ConversationChunkQueue.Failure.INVALID);return;
                        }
                        if(!current(queue,request,capacity))return;
                        ConversationChunkQueue.Result result;
                        if(event.kind==ConversationChunkQueue.Kind.COMPLETE)
                            result=queue.complete(request,event.stream,event.ordinal);
                        else if(event.kind==ConversationChunkQueue.Kind.CANCELLED)
                            result=queue.cancel(request,event.stream,event.ordinal);
                        else if(event.stream==null)
                            result=queue.fail(request,event.failure);
                        else result=queue.fail(request,event.stream,event.ordinal,event.failure);
                        staged.acknowledgeTerminal(input,event.sequence);
                        if(result==ConversationChunkQueue.Result.ACCEPTED)signal.run();
                        return;
                    }
                    if(!deliver(queue,request,event,capacity,signal))return;
                }
            }
        }catch(SocketTimeoutException timeout){fail(queue,request,capacity,signal,ConversationChunkQueue.Failure.TIMEOUT);}
        catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();fail(queue,request,capacity,signal,ConversationChunkQueue.Failure.UNAVAILABLE);
        }catch(IOException failure){fail(queue,request,capacity,signal,ConversationChunkQueue.Failure.INCOMPLETE);}
    }

    private static boolean deliver(ConversationChunkQueue queue,ConversationChunkQueue.Ticket request,
                                   ConversationChunkQueue.Event event,Capacity c,Runnable signal)throws InterruptedException{
        long deadline=System.nanoTime()+WAIT_NS;
        while(current(queue,request,c)){
            long before=c.epoch();
            ConversationChunkQueue.Result result=queue.offer(request,event.kind,event.ordinal,event.text);
            switch(result){
                case ACCEPTED:signal.run();return true;
                case BACKPRESSURE:
                    signal.run();
                    if(c.await(before,deadline))break;
                    fail(queue,request,c,signal,ConversationChunkQueue.Failure.OVERLOADED);return false;
                case LIMIT:fail(queue,request,c,signal,ConversationChunkQueue.Failure.LIMIT);return false;
                case STALE:case TERMINAL:case CLOSED:return false;
                default:fail(queue,request,c,signal,ConversationChunkQueue.Failure.INVALID);return false;
            }
        }
        return false;
    }

    private static boolean current(ConversationChunkQueue queue,ConversationChunkQueue.Ticket t,Capacity c){
        return !c.cancelled()&&queue.current(t);
    }
    private static void fail(ConversationChunkQueue q,ConversationChunkQueue.Ticket t,Capacity c,Runnable signal,
                             ConversationChunkQueue.Failure reason){
        if(current(q,t,c)&&q.fail(t,reason)==ConversationChunkQueue.Result.ACCEPTED)signal.run();
    }
}

