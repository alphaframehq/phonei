package com.phonei.app;

import java.io.*;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Independent, private, deterministic body-boundary fixture. No network or user data.
 * A complete in-band done is not application completion until HTTP entity EOF is observed. */
public final class GatewayTerminalBoundaryTest {
    private static final UUID C=UUID.fromString("12345678-1234-4321-8123-123456789abc");
    private static final UUID R=UUID.fromString("2bc45678-1234-4321-8123-123456789abc");
    private static int checks;
    private enum Ending { EOF, TRUNCATED, TIMEOUT, TRAILING }
    private static void check(boolean result,String what){checks++;if(!result)throw new AssertionError(what);}
    private static String frame(int seq,String type,String extra){return "{\"v\":1,\"request_id\":\""+R+"\",\"seq\":"+seq+",\"type\":\""+type+"\""+extra+"}\n";}
    private static String start(){return frame(0,"start","");}
    private static String delta(){return frame(1,"delta",",\"text\":\"fixture\"");}
    private static String done(){return frame(2,"done","");}
    /** Models HTTP entity reads returning available data without waiting for future EOF. */
    private static final class GatedEntity extends InputStream {
        final byte[] body;final Ending ending;
        final CountDownLatch boundaryRead=new CountDownLatch(1), release=new CountDownLatch(1);
        final AtomicInteger closes=new AtomicInteger(), boundaryAttempts=new AtomicInteger();
        int offset;
        GatedEntity(String text,Ending ending){body=text.getBytes(StandardCharsets.UTF_8);this.ending=ending;}
        @Override public int read()throws IOException{
            if(offset<body.length)return body[offset++]&255;
            return boundary();
        }
        @Override public int read(byte[] out,int off,int len)throws IOException{
            if(len==0)return 0;
            if(offset<body.length){int n=Math.min(len,body.length-offset);System.arraycopy(body,offset,out,off,n);offset+=n;return n;}
            int next=boundary();if(next<0)return -1;out[off]=(byte)next;return 1;
        }
        private int boundary()throws IOException{
            boundaryAttempts.incrementAndGet();boundaryRead.countDown();
            try{if(!release.await(5,TimeUnit.SECONDS))throw new SocketTimeoutException("synthetic boundary blocked");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("synthetic interruption");}
            switch(ending){case EOF:return -1;case TRUNCATED:throw new EOFException("synthetic incomplete HTTP entity");
                case TIMEOUT:throw new SocketTimeoutException("synthetic EOF timeout");case TRAILING:return 'X';default:throw new AssertionError();}
        }
        @Override public void close(){closes.incrementAndGet();release.countDown();}
    }
    private static final class Run implements AutoCloseable {
        final ConversationChunkQueue q=new ConversationChunkQueue();
        final ConversationChunkQueue.Ticket ticket=q.begin(C,R).ticket;
        final GatewayNdjsonIngress.Capacity capacity=new GatewayNdjsonIngress.Capacity();
        final GatedEntity entity;final Thread worker;
        final AtomicReference<Throwable> escaped=new AtomicReference<>();final AtomicInteger signals=new AtomicInteger();
        Run(String text,Ending ending){
            entity=new GatedEntity(text,ending);
            worker=new Thread(()->{try{GatewayNdjsonIngress.transfer(entity,q,ticket,capacity,signals::incrementAndGet);}
                catch(Throwable e){escaped.set(e);}});worker.setDaemon(true);worker.start();
        }
        void waitAtBoundary()throws InterruptedException{
            check(entity.boundaryRead.await(3,TimeUnit.SECONDS)&&worker.isAlive(),"transport must really wait for HTTP EOF after wire done");
        }
        void finish()throws InterruptedException{entity.release.countDown();worker.join(4000);check(!worker.isAlive()&&escaped.get()==null,"ingress exited cleanly");}
        ConversationChunkQueue.Event only(){
            List<ConversationChunkQueue.Event> events=q.drainFair(8,8192);
            check(events.size()==1&&events.get(0).ticket==ticket,"exact one current event");return events.get(0);
        }
        @Override public void close(){capacity.cancel();entity.release.countDown();q.close();try{worker.join(4000);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
    }
    private static void doneBoundary(Ending ending)throws Exception{
        try(Run run=new Run(start()+delta()+done(),ending)){
            run.waitAtBoundary();
            ConversationChunkQueue.Event prefix=run.only();
            check(prefix.kind==ConversationChunkQueue.Kind.OUTPUT_TEXT&&prefix.ordinal==0&&prefix.text.equals("fixture"),"real first delta available even before body completion");
            check(run.q.mayDeliver(prefix)&&run.q.stats().pendingEvents==0&&run.signals.get()==1,"no app terminal or completion signal before boundary proof");
            run.finish();ConversationChunkQueue.Event end=run.only();
            ConversationChunkQueue.Kind kind=ending==Ending.EOF?ConversationChunkQueue.Kind.COMPLETE:ConversationChunkQueue.Kind.ERROR;
            ConversationChunkQueue.Failure failure=ending==Ending.EOF?null:ending==Ending.TRUNCATED?ConversationChunkQueue.Failure.INCOMPLETE:
                ending==Ending.TIMEOUT?ConversationChunkQueue.Failure.TIMEOUT:ConversationChunkQueue.Failure.INVALID;
            check(end.kind==kind&&end.failure==failure&&end.text==null,"app terminal accurately reflects HTTP boundary outcome: "+ending);
            check(run.signals.get()==2&&run.entity.closes.get()==1&&run.entity.boundaryAttempts.get()==1,"one boundary read, terminal signal and owned close");
            check(run.q.acknowledgeTerminal(run.ticket,end.sequence)&&run.q.drainFair(8,8192).isEmpty(),"single terminal retires exact generation");
        }
    }
    private static void stopAtDone()throws Exception{
        try(Run run=new Run(start()+delta()+done(),Ending.EOF)){
            run.waitAtBoundary();ConversationChunkQueue.Event prefix=run.only();
            check(run.q.abandon(run.ticket),"explicit owner abandon old ticket while waiting for HTTP EOF");run.capacity.cancel();
            ConversationChunkQueue.Ticket next=run.q.begin(C,UUID.fromString("3bc45678-1234-4321-8123-123456789abc")).ticket;
            check(next!=null&&!run.q.mayDeliver(prefix),"old already drained data invalidated; replacement admitted");
            run.finish();check(run.q.current(next)&&run.q.stats().pendingEvents==0&&run.signals.get()==1,"late clean EOF cannot complete cancelled or replacement request");
            check(run.entity.closes.get()==1,"aborted body closed");
        }
    }
    private static void parserFailureNoDrain()throws Exception{
        try(Run run=new Run(start()+frame(1,"unknown",""),Ending.TRUNCATED)){
            run.worker.join(3000);check(!run.worker.isAlive()&&run.escaped.get()==null,"local malformed frame terminates without waiting for body EOF");
            ConversationChunkQueue.Event event=run.only();check(event.kind==ConversationChunkQueue.Kind.ERROR&&event.failure==ConversationChunkQueue.Failure.INVALID,"typed local parse failure");
            check(run.entity.boundaryAttempts.get()==0&&run.entity.closes.get()==1,"local failure did not read/drain remainder");
            check(run.q.acknowledgeTerminal(run.ticket,event.sequence),"local failure retired");
        }
    }
    public static void main(String[] args)throws Exception{
        for(Ending ending:Ending.values())doneBoundary(ending);stopAtDone();parserFailureNoDrain();
        System.out.println(checks+" independent HTTP entity terminal-boundary checks passed (synthetic only)");
    }
}
