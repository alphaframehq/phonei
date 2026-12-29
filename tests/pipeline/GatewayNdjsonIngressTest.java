package com.phonei.app;

import java.io.*;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

public final class GatewayNdjsonIngressTest {
    static int checks;
    static final UUID REQUEST=UUID.fromString("12345678-1234-4321-8123-123456789abc");
    static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
    static String frame(int seq,String kind,String optional){
        return "{\"v\":1,\"request_id\":\""+REQUEST+"\",\"seq\":"+seq+",\"type\":\""+kind+"\""+optional+"}\n";
    }
    static byte[] b(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static String start(){return frame(0,"start","");}
    static String delta(int seq,String jsonLiteral){return frame(seq,"delta",",\"text\":\""+jsonLiteral+"\"");}
    static String done(int seq){return frame(seq,"done","");}
    static List<ConversationChunkQueue.Event> run(byte[] input){
        ConversationChunkQueue q=new ConversationChunkQueue();
        ConversationChunkQueue.Ticket ticket=q.begin(UUID.randomUUID(),REQUEST).ticket;
        GatewayNdjsonIngress.transfer(new ByteArrayInputStream(input),q,ticket,new GatewayNdjsonIngress.Capacity(),()->{});
        return q.drainFair(64,65536);
    }
    static void terminal(String input,ConversationChunkQueue.Failure reason,String label){terminal(b(input),reason,label);}
    static void terminal(byte[] input,ConversationChunkQueue.Failure reason,String label){
        List<ConversationChunkQueue.Event> events=run(input);
        check(!events.isEmpty(),label+": terminal");
        ConversationChunkQueue.Event last=events.get(events.size()-1);
        check(last.kind==ConversationChunkQueue.Kind.ERROR&&last.failure==reason,label+": fixed error, no success");
        check(events.stream().filter(e->e.terminal()).count()==1,label+": exactly one terminal");
    }
    static void strict(){
        List<ConversationChunkQueue.Event> all=run(b(start()+delta(1,"नमस्ते")+delta(2," \\ud83d\\ude00 \\n\u4e16\u754c")+done(3)));
        check(all.size()==3,"start suppressed; two deltas and terminal");
        check(all.get(0).ordinal==0&&all.get(0).text.equals("नमस्ते"),"first output ordinal and Hindi");
        check(all.get(1).ordinal==1&&all.get(1).text.equals(" 😀 \n世界"),"escaped pair and newline exact");
        check(all.get(2).ordinal==2&&all.get(2).kind==ConversationChunkQueue.Kind.COMPLETE,"explicit complete");
        terminal(delta(0,"bad")+done(1),ConversationChunkQueue.Failure.INVALID,"missing initial start");
        terminal(start()+delta(2,"bad")+done(3),ConversationChunkQueue.Failure.INVALID,"gap");
        terminal(start()+delta(1,"one")+delta(1,"duplicate")+done(2),ConversationChunkQueue.Failure.INVALID,"duplicate sequence");
        terminal(start().replace("\"v\":1","\"v\":1,\"v\":1"),ConversationChunkQueue.Failure.INVALID,"duplicate key");
        terminal(start().replace("\"v\":1","\"v\":\"1\""),ConversationChunkQueue.Failure.INVALID,"typed number");
        terminal(start().replace("\"seq\":0","\"seq\":00"),ConversationChunkQueue.Failure.INVALID,"canonical integer");
        terminal(start().replace("123456789abc","123456789ABC"),ConversationChunkQueue.Failure.INVALID,"request identity exact");
        terminal(start()+delta(1,"\\ud83d")+done(2),ConversationChunkQueue.Failure.INVALID,"unpaired surrogate");
        terminal(start()+delta(1,"\\q")+done(2),ConversationChunkQueue.Failure.INVALID,"invalid escape");
        terminal(start()+delta(1,"ok")+done(2)+done(3),ConversationChunkQueue.Failure.INVALID,"after-terminal data");
        terminal(start()+delta(1,"ok")+done(2)+" ",ConversationChunkQueue.Failure.INVALID,"after-terminal garbage");
        terminal(start()+delta(1,"ok")+done(2).stripTrailing(),ConversationChunkQueue.Failure.INCOMPLETE,"last record requires LF");
        terminal(start()+delta(1,"ok"),ConversationChunkQueue.Failure.INCOMPLETE,"EOF before terminal");
        terminal(start()+done(1),ConversationChunkQueue.Failure.INCOMPLETE,"no deliberate text");
        terminal(start()+delta(1," \\u00a0")+done(2),ConversationChunkQueue.Failure.INCOMPLETE,"whitespace only");
        terminal(start()+frame(1,"error",",\"code\":\"rate_limit\""),ConversationChunkQueue.Failure.RATE_LIMIT,"safe remote rate limit");
        terminal(start()+frame(1,"error",",\"code\":\"provider details\""),ConversationChunkQueue.Failure.INVALID,"unknown raw exception code");
        terminal(start()+delta(1,"x".repeat(1025)),ConversationChunkQueue.Failure.LIMIT,"delta byte bound");
        terminal(start()+"x".repeat(8192)+"\n",ConversationChunkQueue.Failure.LIMIT,"wire frame bound");
        terminal(start().replace("\n","\r\n"),ConversationChunkQueue.Failure.INVALID,"LF transport framing");
        byte[] bad=b(start()+delta(1,"unpaired-byte"));int target=start().length()+delta(1,"").indexOf("\"text\":\"")+8;
        bad[target]=(byte)0xC3;
        terminal(bad,ConversationChunkQueue.Failure.INVALID,"strict UTF8");
        List<ConversationChunkQueue.Event> cancelled=run(b(start()+delta(1,"unconfirmed")+frame(2,"error",",\"code\":\"cancelled\"")));
        check(cancelled.size()==1&&cancelled.get(0).kind==ConversationChunkQueue.Kind.CANCELLED,"remote cancellation removes pending text");
    }

    static class PipeSource extends ConversationReplyUiTest.Source {
        final GatewayNdjsonIngress.Capacity control=new GatewayNdjsonIngress.Capacity();
        final PipedInputStream input;
        final PipedOutputStream writer;
        final AtomicReference<Throwable> error=new AtomicReference<>();
        Thread worker;
        PipeSource()throws IOException{input=new PipedInputStream(128);writer=new PipedOutputStream(input);}
        @Override public void start(ConversationChunkQueue q,ConversationChunkQueue.Ticket t,Runnable ready){
            super.start(q,t,ready);
            worker=new Thread(()->{try{GatewayNdjsonIngress.transfer(input,q,t,control,ready);}catch(Throwable e){error.set(e);}});
            worker.start();
        }
        @Override public void capacityAvailable(){super.capacityAvailable();control.available();}
        @Override public void cancel(){
            super.cancel();control.cancel();
            // The synthetic test transport can close immediately; real HTTPS disconnects off-owner.
            try{input.close();}catch(IOException ignored){}
            worker.interrupt();
        }
        void send(String frame)throws IOException{writer.write(b(frame));writer.flush();}
        void finish()throws IOException{writer.close();}
        void await()throws InterruptedException{worker.join(2500);check(!worker.isAlive()&&error.get()==null,"transport worker exited");}
    }
    static void realIncrementalPipe()throws Exception{
        ConversationReplyUiTest.Owner owner=new ConversationReplyUiTest.Owner();
        ConversationReplyUi ui=new ConversationReplyUi(owner);
        ConversationReplyUiTest.FakeSink sink=new ConversationReplyUiTest.FakeSink();
        PipeSource source=new PipeSource();
        ui.begin(UUID.randomUUID(),REQUEST,source,sink);
        source.send(start()+delta(1,"independent A"));
        owner.until(()->sink.provisional.equals("independent A"));
        check(sink.commits==0,"UI A visible without any B or terminal bytes");
        source.send(delta(2," received B")+done(3));
        source.finish();
        owner.until(()->sink.commits==1);
        check(sink.finalText.equals("independent A received B"),"verified full pipe output");
        source.await();ui.close();

        ConversationReplyUi stopped=new ConversationReplyUi(owner);
        ConversationReplyUiTest.FakeSink old=new ConversationReplyUiTest.FakeSink();
        PipeSource pending=new PipeSource();
        UUID conversation=UUID.randomUUID();
        ConversationChunkQueue.Ticket ticket=stopped.begin(conversation,REQUEST,pending,old).ticket;
        pending.send(start()+delta(1,"provisional"));
        owner.until(()->old.provisional.equals("provisional"));
        check(stopped.cancel(ticket),"Stop cancels uncompleted wire read");
        pending.await();
        check(old.commits==0&&old.provisional.isEmpty(),"stopped partial never stored or spoken");
        PipeSource fresh=new PipeSource();ConversationReplyUiTest.FakeSink next=new ConversationReplyUiTest.FakeSink();
        check(stopped.begin(conversation,REQUEST,fresh,next).status==ConversationChunkQueue.AdmissionStatus.STARTED,"capacity immediately returned");
        fresh.send(start()+delta(1,"fresh")+done(2));fresh.finish();
        owner.until(()->next.commits==1);
        check(next.finalText.equals("fresh")&&old.commits==0,"stale cancellation isolated");
        fresh.await(); stopped.close();
    }
    public static void main(String[] ignored)throws Exception{
        strict();realIncrementalPipe();
        System.out.println("GatewayNdjsonIngress: "+checks+" checks passed");
    }
}
