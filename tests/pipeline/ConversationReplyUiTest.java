package com.phonei.app;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

public final class ConversationReplyUiTest {
    static int checks;
    static void check(boolean condition, String label) {
        checks++;
        if(!condition)throw new AssertionError(label);
    }
    static UUID id(){return UUID.randomUUID();}
    static final class Owner implements ConversationReplyUi.Owner {
        final Thread thread=Thread.currentThread();
        final ArrayBlockingQueue<Runnable> jobs=new ArrayBlockingQueue<>(16);
        public boolean isOwnerThread(){return Thread.currentThread()==thread;}
        public void post(Runnable r){if(!jobs.offer(r))throw new AssertionError("unbounded posts");}
        void one() throws Exception {
            Runnable r=jobs.poll(2,TimeUnit.SECONDS);
            if(r==null)throw new AssertionError("timed out waiting for owner work");
            r.run();
        }
        void until(BooleanSupplier condition) throws Exception {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(!condition.getAsBoolean()){
                if(System.nanoTime()>deadline)throw new AssertionError("timed out waiting for condition");
                one();
            }
        }
        void flush(){Runnable r;while((r=jobs.poll())!=null)r.run();}
    }
    static final class FakeSink implements ConversationReplyUi.Sink {
        boolean allowed=true;
        String provisional="",finalText;
        ConversationChunkQueue.Failure error;
        int provisionalCalls,commits,clears;
        public boolean current(ConversationChunkQueue.Ticket t){return allowed;}
        public void provisional(ConversationChunkQueue.Ticket t,String text){provisional=text;provisionalCalls++;}
        public void clear(ConversationChunkQueue.Ticket t){provisional="";clears++;}
        public void complete(ConversationChunkQueue.Ticket t,String text){finalText=text;commits++;}
        public void failure(ConversationChunkQueue.Ticket t,ConversationChunkQueue.Failure reason){error=reason;}
    }
    static class Source implements ConversationReplyUi.Source {
        ConversationChunkQueue queue;
        ConversationChunkQueue.Ticket ticket;
        Runnable signal;
        int cancels,capacity;
        public void start(ConversationChunkQueue queue,ConversationChunkQueue.Ticket ticket,Runnable signal){
            this.queue=queue;this.ticket=ticket;this.signal=signal;
        }
        public void capacityAvailable(){capacity++;}
        public void cancel(){cancels++;}
        ConversationChunkQueue.Result delta(long n,String text){
            ConversationChunkQueue.Result result=queue.offer(ticket,ConversationChunkQueue.Kind.OUTPUT_TEXT,n,text);
            if(result==ConversationChunkQueue.Result.ACCEPTED)signal.run();
            return result;
        }
        ConversationChunkQueue.Result done(long n){
            ConversationChunkQueue.Result result=queue.complete(ticket,ConversationChunkQueue.Stream.OUTPUT_TEXT,n);
            if(result==ConversationChunkQueue.Result.ACCEPTED)signal.run();
            return result;
        }
        void fail(long n,ConversationChunkQueue.Failure failure){
            if(queue.fail(ticket,ConversationChunkQueue.Stream.OUTPUT_TEXT,n,failure)==ConversationChunkQueue.Result.ACCEPTED)signal.run();
        }
    }
    static void firstBeforeSecond() throws Exception {
        Owner owner=new Owner();
        ConversationReplyUi replies=new ConversationReplyUi(owner);
        FakeSink ui=new FakeSink();
        Source source=new Source();
        ConversationChunkQueue.Admission turn=replies.begin(id(),id(),source,ui);
        CountDownLatch releaseB=new CountDownLatch(1);
        AtomicReference<Throwable> problem=new AtomicReference<>();
        Thread upstream=new Thread(()->{
            try {
                if(source.delta(0,"first")!=ConversationChunkQueue.Result.ACCEPTED)throw new AssertionError("first write");
                if(!releaseB.await(2,TimeUnit.SECONDS))throw new AssertionError("UI did not display while producer withheld B");
                if(source.delta(1," second 😀")!=ConversationChunkQueue.Result.ACCEPTED)throw new AssertionError("second write");
                if(source.done(2)!=ConversationChunkQueue.Result.ACCEPTED)throw new AssertionError("terminal write");
            }catch(Throwable e){problem.set(e);}
        });
        upstream.start();
        try {
            owner.one();
            check(turn.status==ConversationChunkQueue.AdmissionStatus.STARTED,"admitted");
            check(ui.provisional.equals("first"),"first visible while B withheld");
            check(ui.commits==0&&ui.finalText==null,"no history or speech before done");
        }finally{releaseB.countDown();upstream.join(2500);}
        check(problem.get()==null,"producer finished without error");
        owner.until(()->ui.commits==1);
        check(ui.finalText.equals("first second 😀"),"ordered full result");
        check(ui.provisional.isEmpty()&&ui.clears==1,"provisional cleared");
        check(source.done(2)==ConversationChunkQueue.Result.STALE,"second terminal rejected");
        owner.flush();check(ui.commits==1,"no duplicate terminal");
        check(source.queue.stats().activeRequests==0,"terminal releases admission");
        replies.close();
    }
    static void cancelAndFresh() throws Exception {
        Owner owner=new Owner();
        ConversationReplyUi replies=new ConversationReplyUi(owner);
        UUID conversation=id();
        Source old=new Source();FakeSink oldUi=new FakeSink();
        ConversationChunkQueue.Admission first=replies.begin(conversation,id(),old,oldUi);
        old.delta(0,"before");owner.one();
        old.delta(1,"must not arrive");old.done(2);
        check(replies.cancel(first.ticket),"owner cancels even after queued terminal");
        check(old.cancels==1&&oldUi.provisional.isEmpty(),"cancel closes source and clears view");
        Source fresh=new Source();FakeSink freshUi=new FakeSink();
        check(replies.begin(conversation,id(),fresh,freshUi).status==ConversationChunkQueue.AdmissionStatus.STARTED,"same conversation fresh admission");
        check(old.delta(2,"old")==ConversationChunkQueue.Result.STALE,"stale producer blocked");
        fresh.delta(0,"fresh");fresh.done(1);owner.flush();
        check(oldUi.commits==0&&oldUi.provisionalCalls==1,"old terminal and chunks not delivered");
        check(freshUi.commits==1&&freshUi.finalText.equals("fresh"),"fresh terminal commits");
        replies.close();
    }
    static void boundedFairDrain() {
        Owner owner=new Owner();
        ConversationReplyUi replies=new ConversationReplyUi(owner);
        Source noisy=new Source(), beside=new Source();
        FakeSink noisyUi=new FakeSink(), besideUi=new FakeSink();
        replies.begin(id(),id(),noisy,noisyUi);replies.begin(id(),id(),beside,besideUi);
        for(int i=0;i<15;i++)check(noisy.delta(i,"x")==ConversationChunkQueue.Result.ACCEPTED,"admitted bounded text");
        check(noisy.delta(15,"last")==ConversationChunkQueue.Result.BACKPRESSURE,"full share backpressures only noisy request");
        check(beside.delta(0,"fast")==ConversationChunkQueue.Result.ACCEPTED,"neighbor has reserved space");
        check(owner.jobs.size()==1,"one owner wake for burst");
        owner.jobs.remove().run();
        check(besideUi.provisional.equals("fast")&&noisyUi.provisionalCalls==1,"fair bounded drain renders one update per turn");
        check(noisy.capacity==1,"owner releases source capacity");
        check(noisy.delta(15,"last")==ConversationChunkQueue.Result.ACCEPTED,"same ordinal succeeds after backpressure");
        noisy.done(16);beside.done(1);owner.flush();
        check(noisyUi.finalText.equals("xxxxxxxxxxxxxxxlast")&&besideUi.finalText.equals("fast"),"both commit in order");
        replies.close();
    }
    static void failureAndRevocation() {
        Owner owner=new Owner();
        ConversationReplyUi replies=new ConversationReplyUi(owner);
        Source s=new Source();FakeSink ui=new FakeSink();
        replies.begin(id(),id(),s,ui);
        s.delta(0,"unverified");owner.flush();s.fail(1,ConversationChunkQueue.Failure.RATE_LIMIT);owner.flush();
        check(ui.commits==0&&ui.provisional.isEmpty()&&ui.error==ConversationChunkQueue.Failure.RATE_LIMIT,"error clears transient and never commits");
        Source w=new Source();FakeSink wUi=new FakeSink();
        replies.begin(id(),id(),w,wUi);w.delta(0," \u00a0");w.done(1);owner.flush();
        check(wUi.commits==0&&wUi.error==ConversationChunkQueue.Failure.INCOMPLETE,"whitespace terminal rejected");
        Source late=new Source();FakeSink old=new FakeSink();
        replies.begin(id(),id(),late,old);late.delta(0,"stale");late.done(1);old.allowed=false;owner.flush();
        check(old.provisionalCalls==0&&old.commits==0&&late.cancels==1,"revoked owner drops queued delivery");
        Source source=new Source();FakeSink fresh=new FakeSink();
        replies.begin(id(),id(),source,fresh);source.delta(0,"queued");replies.close();owner.flush();
        check(source.cancels==1&&fresh.commits==0&&fresh.provisionalCalls==0,"close suppresses pending owner task");
        check(replies.begin(id(),id(),new Source(),new FakeSink()).status==ConversationChunkQueue.AdmissionStatus.CLOSED,"closed permanent");
    }
    public static void main(String[] args) throws Exception {
        firstBeforeSecond();cancelAndFresh();boundedFairDrain();failureAndRevocation();
        System.out.println("ConversationReplyUi: "+checks+" checks passed");
    }
}

