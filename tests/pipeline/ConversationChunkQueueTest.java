package com.phonei.app;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Synthetic, deterministic queue fixtures. No network, microphone, TTS, user data or device actions. */
public final class ConversationChunkQueueTest {
    private static int checks;
    private static UUID id(int n){return new UUID(11,n);}
    private static void check(boolean value,String what){checks++;if(!value)throw new AssertionError(what);}
    private static ConversationChunkQueue.Ticket begin(ConversationChunkQueue q,int conversation,int request){
        ConversationChunkQueue.Admission a=q.begin(id(conversation),id(request));
        check(a.status==ConversationChunkQueue.AdmissionStatus.STARTED&&a.ticket!=null,"admitted synthetic request");return a.ticket;
    }
    private static ConversationChunkQueue.Event terminal(List<ConversationChunkQueue.Event> events){
        check(!events.isEmpty()&&events.get(events.size()-1).terminal(),"terminal last");return events.get(events.size()-1);
    }
    private static void acknowledge(ConversationChunkQueue q,ConversationChunkQueue.Event event){
        check(q.mayDeliver(event)&&q.acknowledgeTerminal(event.ticket,event.sequence),"exact drained terminal acknowledged");
        check(!q.mayDeliver(event)&&!q.current(event.ticket)&&!q.acknowledgeTerminal(event.ticket,event.sequence),"retired ticket stale");
    }
    private static void orderAndUnicode(){
        ConversationChunkQueue q=new ConversationChunkQueue(new ConversationChunkQueue.Limits(1,5,12,5,12,8,12,40));
        ConversationChunkQueue.Ticket t=begin(q,1,101);
        check(t.conversationId.equals(id(1))&&t.requestId.equals(id(101))&&t.generation==1,"opaque identities and generation");
        check(q.begin(id(2),id(102)).status==ConversationChunkQueue.AdmissionStatus.BUSY,"foreground global one request");
        check(q.begin(id(1),id(102)).status==ConversationChunkQueue.AdmissionStatus.ACTIVE_CONVERSATION,"same conversation one request");
        check(q.begin(id(2),id(101)).status==ConversationChunkQueue.AdmissionStatus.DUPLICATE_REQUEST,"same active request cannot duplicate");
        check(q.begin(null,id(2)).status==ConversationChunkQueue.AdmissionStatus.INVALID,"invalid conversation rejected");
        check(q.offer(t,ConversationChunkQueue.Kind.VOICE_PARTIAL,1,"x")==ConversationChunkQueue.Result.GAP,"out of order source rejected");
        check(q.offer(t,ConversationChunkQueue.Kind.VOICE_PARTIAL,0,"ह")==ConversationChunkQueue.Result.ACCEPTED,"three-byte Hindi snapshot");
        check(q.offer(t,ConversationChunkQueue.Kind.VOICE_PARTIAL,0,"x")==ConversationChunkQueue.Result.DUPLICATE,"duplicate ordinal rejected");
        check(q.offer(t,ConversationChunkQueue.Kind.VOICE_FINAL,1,"🙂")==ConversationChunkQueue.Result.ACCEPTED,"four-byte final transcript");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"é")==ConversationChunkQueue.Result.ACCEPTED,"independent two-byte output ordinal");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_SPEECH_TEXT,0,"a")==ConversationChunkQueue.Result.ACCEPTED,"one-byte speech stream ordinal");
        check(q.stats().pendingEvents==4&&q.stats().pendingBytes==10,"exact UTF-8 accounting");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"z")==ConversationChunkQueue.Result.BACKPRESSURE,"event capacity reserves terminal");
        check(q.drainFair(2,2).isEmpty(),"small byte budget never skips request head");
        List<ConversationChunkQueue.Event> first=q.drainFair(2,7);
        check(first.size()==2&&first.get(0).sequence==1&&first.get(1).sequence==2&&first.get(0).text.equals("ह")&&first.get(1).text.equals("🙂"),"ordered Unicode drain");
        check(first.get(0).stream==ConversationChunkQueue.Stream.INPUT&&first.get(0).ordinal==0&&first.get(1).ordinal==1,"source ordinals retained");
        check(q.mayDeliver(first.get(0))&&q.stats().pendingEvents==2&&q.stats().pendingBytes==3,"drained data drops pending budget");
        try{first.clear();throw new AssertionError("mutable result");}catch(UnsupportedOperationException expected){checks++;}
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"\uD800")==ConversationChunkQueue.Result.INVALID,"malformed high surrogate rejected");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"\uDC00")==ConversationChunkQueue.Result.INVALID,"malformed low surrogate rejected");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"🙂🙂🙂")==ConversationChunkQueue.Result.LIMIT,"byte oversize without splitting");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"🙂🙂")==ConversationChunkQueue.Result.ACCEPTED,"same rejected ordinal can be explicitly resubmitted within limit");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,2,"é")==ConversationChunkQueue.Result.BACKPRESSURE,"pending byte cap independent of event cap");
        check(q.complete(t,ConversationChunkQueue.Stream.OUTPUT_TEXT,3)==ConversationChunkQueue.Result.GAP,"sourced terminal cannot skip a delta");
        check(q.complete(t,ConversationChunkQueue.Stream.OUTPUT_TEXT,2)==ConversationChunkQueue.Result.ACCEPTED,"terminal fits despite pending budget");
        check(q.complete(t,ConversationChunkQueue.Stream.OUTPUT_TEXT,3)==ConversationChunkQueue.Result.TERMINAL
            &&q.cancel(t)==ConversationChunkQueue.Result.TERMINAL,"first terminal immutable");
        check(!q.acknowledgeTerminal(t,6),"cannot acknowledge an undrained terminal");
        List<ConversationChunkQueue.Event> rest=q.drainFair(20,12);
        check(rest.size()==4&&rest.get(0).sequence==3&&rest.get(1).sequence==4&&rest.get(2).sequence==5&&rest.get(2).utf8Bytes==8,"accepted order across source streams, no gaps on rejection");
        ConversationChunkQueue.Event end=terminal(rest);
        check(end.kind==ConversationChunkQueue.Kind.COMPLETE&&end.sequence==6&&end.ordinal==2&&end.text==null&&end.utf8Bytes==0,"one typed zero-byte sourced terminal");
        check(q.stats().pendingBytes==0&&q.stats().pendingEvents==0&&q.stats().activeRequests==1,"drain retains generation until ack");
        check(q.begin(id(1),id(103)).status==ConversationChunkQueue.AdmissionStatus.ACTIVE_CONVERSATION,"unacknowledged delivery cannot be displaced");
        check(!q.acknowledgeTerminal(t,5),"wrong terminal sequence rejected");
        acknowledge(q,end);check(!q.mayDeliver(first.get(0)),"old drained data stale after terminal ack");
        ConversationChunkQueue.Ticket next=begin(q,1,103);
        check(next.generation==2&&q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"late")==ConversationChunkQueue.Result.STALE,"new generation ignores old callback");
        q.close();check(!q.current(next)&&q.stats().activeRequests==0&&q.offer(next,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"x")==ConversationChunkQueue.Result.CLOSED,"close invalidates all pending work");
        check(q.begin(id(1),id(104)).status==ConversationChunkQueue.AdmissionStatus.CLOSED,"closed admission blocked");
    }
    private static void fairnessAndIsolation(){
        ConversationChunkQueue q=new ConversationChunkQueue(new ConversationChunkQueue.Limits(3,12,24,4,8,4,8,32));
        ConversationChunkQueue.Ticket a=begin(q,1,101),b=begin(q,2,102),c=begin(q,3,103);
        check(q.begin(id(4),id(104)).status==ConversationChunkQueue.AdmissionStatus.BUSY,"global admission cap");
        for(int i=0;i<2;i++)check(q.offer(a,ConversationChunkQueue.Kind.OUTPUT_TEXT,i,"aaaa")==ConversationChunkQueue.Result.ACCEPTED,"synthetic A quota");
        check(q.offer(a,ConversationChunkQueue.Kind.OUTPUT_TEXT,2,"a")==ConversationChunkQueue.Result.BACKPRESSURE,"A cannot borrow B or C share");
        for(int i=0;i<2;i++){
            check(q.offer(b,ConversationChunkQueue.Kind.OUTPUT_TEXT,i,"bbbb")==ConversationChunkQueue.Result.ACCEPTED,"independent B quota");
            check(q.offer(c,ConversationChunkQueue.Kind.OUTPUT_TEXT,i,"cccc")==ConversationChunkQueue.Result.ACCEPTED,"independent C quota");
        }
        check(q.stats().pendingBytes==24&&q.stats().activeRequests==3,"global pending byte bound");
        List<ConversationChunkQueue.Event> one=q.drainFair(2,8),two=q.drainFair(2,8),three=q.drainFair(2,8);
        check(one.get(0).ticket==a&&one.get(1).ticket==b&&two.get(0).ticket==c&&two.get(1).ticket==a&&three.get(0).ticket==b&&three.get(1).ticket==c,"round-robin fairness carries cursor between batches");
        for(List<ConversationChunkQueue.Event> batch:Arrays.asList(one,two,three))for(ConversationChunkQueue.Event e:batch)
            check(q.mayDeliver(e)&&e.text.charAt(0)==(e.ticket==a?'a':e.ticket==b?'b':'c'),"content bound to exact ticket");
        check(q.stats().pendingBytes==0&&q.stats().pendingEvents==0,"all drained accounting");
        check(q.offer(a,ConversationChunkQueue.Kind.TEXT_INPUT,0,"a")==ConversationChunkQueue.Result.ACCEPTED,"input adapter independent ordinal");
        check(q.offer(b,ConversationChunkQueue.Kind.OUTPUT_SPEECH_TEXT,0,"b")==ConversationChunkQueue.Result.ACCEPTED,"speech adapter independent ordinal");
        check(q.offer(c,ConversationChunkQueue.Kind.OUTPUT_TEXT,2,"c")==ConversationChunkQueue.Result.ACCEPTED,"backend stream continues in order");
        check(q.cancel(a)==ConversationChunkQueue.Result.ACCEPTED&&q.fail(b,ConversationChunkQueue.Failure.OVERLOADED)==ConversationChunkQueue.Result.ACCEPTED
            &&q.complete(c,ConversationChunkQueue.Stream.OUTPUT_TEXT,3)==ConversationChunkQueue.Result.ACCEPTED,"independent terminals reserved for all requests");
        check(!q.mayDeliver(one.get(0))&&q.mayDeliver(one.get(1)),"cancel invalidates only A's previously drained content");
        List<ConversationChunkQueue.Event> end=q.drainFair(20,24);
        check(end.size()==5&&end.stream().filter(e->e.terminal()).count()==3,"cancel drops A backlog, B/C retain ordered data then terminals");
        for(ConversationChunkQueue.Event e:end)if(e.terminal())acknowledge(q,e);
        check(q.stats().activeRequests==0,"all slots released independently");q.close();
    }
    private static void reservedShares(){
        ConversationChunkQueue q=new ConversationChunkQueue(new ConversationChunkQueue.Limits(3,12,24,4,8,4,8,32));
        ConversationChunkQueue.Ticket[] tickets={begin(q,1,101),begin(q,2,102),begin(q,3,103)};
        for(ConversationChunkQueue.Ticket t:tickets){
            for(int i=0;i<3;i++)check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,i,"x")==ConversationChunkQueue.Result.ACCEPTED,
                "each of three reserved data shares remains available despite other terminals");
            check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,3,"x")==ConversationChunkQueue.Result.BACKPRESSURE,"per-request terminal slot reserved");
            check(q.complete(t,ConversationChunkQueue.Stream.OUTPUT_TEXT,3)==ConversationChunkQueue.Result.ACCEPTED,"one terminal in reserved share");
        }
        check(q.stats().pendingEvents==12&&q.stats().pendingBytes==9,"all global event slots used but never exceeded");
        List<ConversationChunkQueue.Event> all=q.drainFair(100,24);
        check(all.size()==12&&all.stream().filter(ConversationChunkQueue.Event::terminal).count()==3,"all three terminal records drain once");
        for(int i=0;i<12;i++)check(all.get(i).ticket==tickets[i%3]&&all.get(i).sequence==i/3+1,"deterministic across-request fair rounds");
        for(ConversationChunkQueue.Event e:all)if(e.terminal())acknowledge(q,e);
        check(q.stats().pendingEvents==0&&q.stats().pendingBytes==0&&q.stats().activeRequests==0,"all shares fully returned");q.close();

        ConversationChunkQueue count=new ConversationChunkQueue(new ConversationChunkQueue.Limits(1,4,12,4,12,4,2,20));
        ConversationChunkQueue.Ticket t=begin(count,1,111);
        for(int i=0;i<2;i++){
            check(count.offer(t,ConversationChunkQueue.Kind.TEXT_INPUT,i,"a")==ConversationChunkQueue.Result.ACCEPTED,"count budget used independently");
            count.drainFair(1,4);
        }
        check(count.offer(t,ConversationChunkQueue.Kind.TEXT_INPUT,2,"a")==ConversationChunkQueue.Result.LIMIT,"cumulative event count cap independent of bytes");
        check(count.fail(t,ConversationChunkQueue.Stream.INPUT,2,null)==ConversationChunkQueue.Result.INVALID,"missing typed failure refused");
        check(count.fail(t,ConversationChunkQueue.Stream.INPUT,2,ConversationChunkQueue.Failure.LIMIT)==ConversationChunkQueue.Result.ACCEPTED,"sourced error exact next sequence");
        acknowledge(count,terminal(count.drainFair(1,0)));count.close();
    }
    private static void capacityAndAbandon(){
        ConversationChunkQueue q=new ConversationChunkQueue(new ConversationChunkQueue.Limits(1,4,12,4,12,4,3,7));
        ConversationChunkQueue.Ticket t=begin(q,1,101);
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"abc")==ConversationChunkQueue.Result.ACCEPTED,"first cumulative chunk");
        check(q.drainFair(1,4).size()==1,"drain frees pending but not cumulative budget");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"abc")==ConversationChunkQueue.Result.ACCEPTED,"second cumulative chunk");
        check(q.drainFair(1,4).size()==1,"second drained");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,2,"ab")==ConversationChunkQueue.Result.LIMIT,"cumulative bytes prevent endless stream");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,2,"a")==ConversationChunkQueue.Result.ACCEPTED,"explicit smaller third chunk within both budgets");
        check(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,3,"a")==ConversationChunkQueue.Result.LIMIT,"cumulative count/byte limit");
        check(q.fail(t,ConversationChunkQueue.Failure.LIMIT)==ConversationChunkQueue.Result.ACCEPTED,"local fixed failure terminal reserved");
        check(q.fail(t,ConversationChunkQueue.Failure.SOURCE_FAILED)==ConversationChunkQueue.Result.TERMINAL,"duplicate error denied");
        List<ConversationChunkQueue.Event> failed=q.drainFair(4,12);ConversationChunkQueue.Event error=terminal(failed);
        check(error.kind==ConversationChunkQueue.Kind.ERROR&&error.failure==ConversationChunkQueue.Failure.LIMIT&&error.text==null&&error.ordinal==-1,"safe error enum only");
        acknowledge(q,error);
        ConversationChunkQueue.Ticket next=begin(q,1,102);
        check(q.offer(next,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"x")==ConversationChunkQueue.Result.ACCEPTED,"next request active");
        ConversationChunkQueue.Event drained=q.drainFair(1,4).get(0);
        check(q.offer(next,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"y")==ConversationChunkQueue.Result.ACCEPTED,"queued old content");
        check(q.cancel(next,ConversationChunkQueue.Stream.OUTPUT_TEXT,1)==ConversationChunkQueue.Result.DUPLICATE,"duplicate sourced cancel rejected");
        check(q.cancel(next,ConversationChunkQueue.Stream.OUTPUT_TEXT,2)==ConversationChunkQueue.Result.ACCEPTED,"sourced cancel exact ordinal");
        check(!q.mayDeliver(drained)&&q.stats().pendingEvents==1&&q.stats().pendingBytes==0,"cancel invalidates drained and drops backlog");
        ConversationChunkQueue.Event cancelled=terminal(q.drainFair(1,0));
        check(cancelled.kind==ConversationChunkQueue.Kind.CANCELLED&&cancelled.sequence==3&&cancelled.ordinal==2,"only cancel event, explicit sequence gap from dropped backlog");
        acknowledge(q,cancelled);
        ConversationChunkQueue.Ticket finalTicket=begin(q,1,103);
        check(q.offer(finalTicket,ConversationChunkQueue.Kind.VOICE_PARTIAL,0,"x")==ConversationChunkQueue.Result.ACCEPTED,"local draft partial");
        ConversationChunkQueue.Event old=q.drainFair(1,4).get(0);
        check(q.abandon(finalTicket)&&!q.abandon(finalTicket)&&!q.mayDeliver(old)&&!q.current(finalTicket),"explicit lifecycle abandonment suppresses all prior callbacks");
        check(q.stats().activeRequests==0&&q.stats().pendingEvents==0&&q.stats().pendingBytes==0,"abandon releases all accounting");
        q.close();
        for(int i:new int[]{0,9}){try{new ConversationChunkQueue.Limits(i,12,24,4,8,4,8,32);throw new AssertionError("invalid active limit");}catch(IllegalArgumentException expected){checks++;}}
        try{new ConversationChunkQueue.Limits(2,3,8,2,4,4,8,32);throw new AssertionError("invalid reserve");}catch(IllegalArgumentException expected){checks++;}
    }
    private static void races()throws Exception{
        for(int run=0;run<32;run++){
            ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=begin(q,1,1000+run);
            CountDownLatch start=new CountDownLatch(1);AtomicReference<ConversationChunkQueue.Result> a=new AtomicReference<>(),b=new AtomicReference<>();
            Thread first=new Thread(()->{await(start);a.set(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"a"));});
            Thread second=new Thread(()->{await(start);b.set(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,0,"b"));});
            first.start();second.start();start.countDown();first.join(5000);second.join(5000);
            check(!first.isAlive()&&!second.isAlive(),"same-ordinal producers terminate");
            check((a.get()==ConversationChunkQueue.Result.ACCEPTED&&b.get()==ConversationChunkQueue.Result.DUPLICATE)
                ||(b.get()==ConversationChunkQueue.Result.ACCEPTED&&a.get()==ConversationChunkQueue.Result.DUPLICATE),"race accepts exactly one same ordinal");
            check(q.stats().pendingEvents==1,"duplicate race has one pending event");
            ConversationChunkQueue.Event before=q.drainFair(1,4).get(0);
            CountDownLatch cancelStart=new CountDownLatch(1);AtomicReference<ConversationChunkQueue.Result> offer=new AtomicReference<>(),cancel=new AtomicReference<>();
            Thread producer=new Thread(()->{await(cancelStart);offer.set(q.offer(t,ConversationChunkQueue.Kind.OUTPUT_TEXT,1,"c"));});
            Thread stopper=new Thread(()->{await(cancelStart);cancel.set(q.cancel(t));});
            producer.start();stopper.start();cancelStart.countDown();producer.join(5000);stopper.join(5000);
            check(!producer.isAlive()&&!stopper.isAlive(),"producer/cancel race terminates");
            check(cancel.get()==ConversationChunkQueue.Result.ACCEPTED&&(offer.get()==ConversationChunkQueue.Result.ACCEPTED||offer.get()==ConversationChunkQueue.Result.TERMINAL),"cancel races without accepting post-terminal data");
            check(q.stats().pendingEvents==1&&q.stats().pendingBytes==0&&!q.mayDeliver(before),"cancel race drops every queued or dispatched data event");
            ConversationChunkQueue.Event e=terminal(q.drainFair(4,0));check(e.kind==ConversationChunkQueue.Kind.CANCELLED,"one cancellation terminal");acknowledge(q,e);q.close();
        }
    }
    private static void await(CountDownLatch latch){try{latch.await();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}}
    public static void main(String[] args)throws Exception{
        orderAndUnicode();fairnessAndIsolation();reservedShares();capacityAndAbandon();races();
        System.out.println(checks+" shared conversation queue sequencing, isolation, bounds and cancellation checks passed (synthetic only)");
    }
}
