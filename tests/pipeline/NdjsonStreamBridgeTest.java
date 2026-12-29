package com.phonei.app;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Synthetic exact gateway frames, including genuine fragmented piped stream input. No network. */
public final class NdjsonStreamBridgeTest {
    private static int checks;
    private static final UUID CONVERSATION=UUID.fromString("12345678-1234-4321-8123-123456789abc");
    private static final UUID REQUEST=UUID.fromString("2bc45678-1234-4321-8123-123456789abc");
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static String prefix(int seq,String type){return "{\"v\":1,\"request_id\":\""+REQUEST+"\",\"seq\":"+seq+",\"type\":\""+type+"\"";}
    private static String start(){return prefix(0,"start")+"}\n";}
    private static String delta(int seq,String text){return prefix(seq,"delta")+",\"text\":"+quote(text)+"}\n";}
    private static String done(int seq){return prefix(seq,"done")+"}\n";}
    private static String error(int seq,String code){return prefix(seq,"error")+",\"code\":"+quote(code)+"}\n";}
    private static String quote(String value){
        StringBuilder b=new StringBuilder("\"");for(int i=0;i<value.length();i++){
            char c=value.charAt(i);switch(c){case '"':b.append("\\\"");break;case '\\':b.append("\\\\");break;
                case '\n':b.append("\\n");break;case '\r':b.append("\\r");break;case '\t':b.append("\\t");break;
                default:if(c<32)b.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else b.append(c);}
        }return b.append('"').toString();
    }
    private static byte[] utf8(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static byte[] concat(byte[] a,byte[] b){byte[] all=Arrays.copyOf(a,a.length+b.length);System.arraycopy(b,0,all,a.length,b.length);return all;}
    private static String repeat(String value,int n){StringBuilder b=new StringBuilder();for(int i=0;i<n;i++)b.append(value);return b.toString();}
    private static String pad(String frame,int total){int bytes=utf8(frame).length;if(bytes>total)throw new AssertionError("fixture too large");return frame.substring(0,frame.length()-1)+repeat(" ",total-bytes)+"\n";}
    private static ConversationChunkQueue.Ticket ticket(ConversationChunkQueue queue){
        ConversationChunkQueue.Admission a=queue.begin(CONVERSATION,REQUEST);check(a.status==ConversationChunkQueue.AdmissionStatus.STARTED,"fixture admitted");return a.ticket;
    }
    private static final class Counting extends InputStream {
        final byte[] bytes;int at,reads,closes;boolean closed;
        Counting(String s){this(utf8(s));}Counting(byte[] bytes){this.bytes=bytes;}
        @Override public int read()throws IOException{if(closed)throw new IOException("synthetic closed");reads++;return at==bytes.length?-1:bytes[at++]&255;}
        @Override public void close(){closes++;closed=true;}
    }
    private static ConversationChunkQueue.Event terminal(ConversationChunkQueue q,ConversationChunkQueue.Ticket ticket,ConversationChunkQueue.Kind kind,ConversationChunkQueue.Failure failure){
        List<ConversationChunkQueue.Event> events=q.drainFair(128,64*1024);check(!events.isEmpty(),"expected event(s)");
        ConversationChunkQueue.Event end=events.get(events.size()-1);
        check(end.ticket==ticket&&end.kind==kind&&end.failure==failure&&end.text==null,"exact safe terminal");
        check(events.stream().filter(ConversationChunkQueue.Event::terminal).count()==1,"one terminal only");
        check(q.mayDeliver(end)&&q.acknowledgeTerminal(ticket,end.sequence)&&!q.current(ticket),"exact terminal retired");
        check(q.drainFair(128,64*1024).isEmpty(),"no replay after terminal");return end;
    }
    private static void pipedIncremental()throws Exception{
        ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=ticket(q);
        PipedInputStream input=new PipedInputStream(32);PipedOutputStream output=new PipedOutputStream(input);
        NdjsonStreamBridge bridge=new NdjsonStreamBridge(input,q,t);
        CountDownLatch allowFinish=new CountDownLatch(1);AtomicBoolean terminalWritten=new AtomicBoolean();AtomicReference<Throwable> writerError=new AtomicReference<>();
        Thread producer=new Thread(()->{
            try(PipedOutputStream pipe=output){
                // Every Unicode byte arrives independently. The producer cannot write the next
                // delta or terminal until the consumer observes the first genuine delta.
                for(byte b:utf8(start()+delta(1,"नमस्ते 🌍")))pipe.write(b&255);
                pipe.flush();if(!allowFinish.await(5,TimeUnit.SECONDS))throw new AssertionError("first delta not exposed");
                for(byte b:utf8(delta(2," café\n")+done(3)))pipe.write(b&255);
                pipe.flush();terminalWritten.set(true);
            }catch(Throwable e){writerError.set(e);}
        });producer.setDaemon(true);producer.start();
        try{
            check(bridge.pump()==NdjsonStreamBridge.Progress.START&&q.stats().pendingEvents==0,"protocol start consumed locally");
            check(bridge.pump()==NdjsonStreamBridge.Progress.DELTA,"first incremental piped delta accepted");
            List<ConversationChunkQueue.Event> first=q.drainFair(1,4096);
            check(first.size()==1&&first.get(0).ticket==t&&first.get(0).stream==ConversationChunkQueue.Stream.OUTPUT_TEXT
                &&first.get(0).ordinal==0&&first.get(0).text.equals("नमस्ते 🌍")&&q.mayDeliver(first.get(0)),"first text genuinely visible via queue before producer completion");
            check(!terminalWritten.get()&&producer.isAlive()&&bridge.state()==NdjsonStreamBridge.State.OPEN,"producer is blocked from finishing until first delta observed");
            allowFinish.countDown();
            check(bridge.pump()==NdjsonStreamBridge.Progress.DELTA,"second escaped newline delta accepted");
            check(bridge.pump()==NdjsonStreamBridge.Progress.TERMINAL&&bridge.state()==NdjsonStreamBridge.State.COMPLETE,"true done processed");
            List<ConversationChunkQueue.Event> rest=q.drainFair(5,4096);
            check(rest.size()==2&&rest.get(0).ordinal==1&&rest.get(0).text.equals(" café\n")&&rest.get(1).ordinal==2
                &&rest.get(1).kind==ConversationChunkQueue.Kind.COMPLETE,"exact seq minus one mapping through terminal");
            check(q.acknowledgeTerminal(t,rest.get(1).sequence)&&bridge.pump()==NdjsonStreamBridge.Progress.STOPPED,"no post-terminal read/delivery");
            producer.join(5000);check(!producer.isAlive()&&terminalWritten.get()&&writerError.get()==null,"fragmented producer actually finished after consumer release");
        }finally{allowFinish.countDown();bridge.close();q.close();producer.join(5000);}
    }
    private static void backpressure(){
        ConversationChunkQueue q=new ConversationChunkQueue(new ConversationChunkQueue.Limits(1,2,8,2,8,4,10,30));ConversationChunkQueue.Ticket t=ticket(q);
        String a=start(),b=delta(1,"one"),c=delta(2,"two"),end=done(3);Counting source=new Counting(a+b+c+end+"trailing bytes must not be read");
        NdjsonStreamBridge bridge=new NdjsonStreamBridge(source,q,t);
        check(bridge.pump()==NdjsonStreamBridge.Progress.START&&bridge.pump()==NdjsonStreamBridge.Progress.DELTA,"one data slot full");
        check(bridge.pump()==NdjsonStreamBridge.Progress.BACKPRESSURE,"one held delta only");
        int at=source.at,reads=source.reads;check(at==utf8(a+b+c).length&&q.stats().pendingEvents==1,"no byte beyond held frame LF");
        for(int i=0;i<10;i++)check(bridge.pump()==NdjsonStreamBridge.Progress.BACKPRESSURE&&source.at==at&&source.reads==reads,"repeated backpressure does not read further");
        ConversationChunkQueue.Event first=q.drainFair(1,8).get(0);check(first.ordinal==0&&first.text.equals("one"),"first accepted chunk ordered");
        check(bridge.pump()==NdjsonStreamBridge.Progress.DELTA&&source.at==at&&source.reads==reads,"explicit pump accepts held delta with no further read");
        check(bridge.pump()==NdjsonStreamBridge.Progress.TERMINAL&&source.at==utf8(a+b+c+end).length&&source.closes==1,"reserved terminal fits full queue and source closed before trailing data");
        List<ConversationChunkQueue.Event> events=q.drainFair(2,8);check(events.size()==2&&events.get(0).ordinal==1&&events.get(0).text.equals("two")&&events.get(1).kind==ConversationChunkQueue.Kind.COMPLETE,"held delta and terminal exactly once");
        check(q.acknowledgeTerminal(t,events.get(1).sequence),"terminal acknowledged");bridge.close();check(source.closes==1,"idempotent owned close");q.close();
    }
    private static void cancelAndStale(){
        ConversationChunkQueue q=new ConversationChunkQueue(new ConversationChunkQueue.Limits(1,2,8,2,8,4,10,30));ConversationChunkQueue.Ticket t=ticket(q);
        Counting source=new Counting(start()+delta(1,"one")+delta(2,"two")+delta(3,"x")+done(4));NdjsonStreamBridge b=new NdjsonStreamBridge(source,q,t);
        b.pump();b.pump();ConversationChunkQueue.Event dispatched=q.drainFair(1,8).get(0);b.pump();check(b.pump()==NdjsonStreamBridge.Progress.BACKPRESSURE,"fixture held frame before cancel");
        int at=source.at;check(b.cancel()&&b.state()==NdjsonStreamBridge.State.CANCELLED&&source.closed&&!q.mayDeliver(dispatched),"cancel closes and invalidates previously dispatched data");
        check(!b.cancel()&&b.pump()==NdjsonStreamBridge.Progress.STOPPED&&source.at==at&&source.closes==1&&q.stats().pendingEvents==1,"cancel drops backlog and held frame, no new read");
        terminal(q,t,ConversationChunkQueue.Kind.CANCELLED,null);q.close();
        ConversationChunkQueue other=new ConversationChunkQueue();ConversationChunkQueue.Ticket old=ticket(other);
        Counting stale=new Counting(start()+delta(1,"old")+done(2));NdjsonStreamBridge pending=new NdjsonStreamBridge(stale,other,old);
        check(other.abandon(old),"old request invalidated");ConversationChunkQueue.Ticket replacement=other.begin(CONVERSATION,UUID.fromString("3bc45678-1234-4321-8123-123456789abc")).ticket;
        check(pending.pump()==NdjsonStreamBridge.Progress.STOPPED&&pending.state()==NdjsonStreamBridge.State.STALE&&stale.reads==0&&stale.closed,"stale ticket reads no bytes");
        check(other.current(replacement)&&other.stats().pendingEvents==0,"stale bridge cannot affect replacement request");other.close();pending.close();
    }
    private static final class Blocking extends InputStream {
        final CountDownLatch entered=new CountDownLatch(1),closed=new CountDownLatch(1);int closes;
        @Override public int read()throws IOException{
            entered.countDown();try{if(!closed.await(5,TimeUnit.SECONDS))throw new InterruptedIOException("synthetic timeout");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("synthetic interrupt");}throw new IOException("synthetic cancellation");
        }
        @Override public void close(){closes++;closed.countDown();}
    }
    private static void cancelBlocked()throws Exception{
        ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=ticket(q);Blocking source=new Blocking();NdjsonStreamBridge bridge=new NdjsonStreamBridge(source,q,t);
        AtomicReference<NdjsonStreamBridge.Progress> result=new AtomicReference<>();Thread reader=new Thread(()->result.set(bridge.pump()));reader.setDaemon(true);reader.start();
        check(source.entered.await(3,TimeUnit.SECONDS),"reader genuinely blocked in source");
        check(bridge.pump()==NdjsonStreamBridge.Progress.BUSY,"second concurrent pump rejected");
        check(bridge.cancel(),"cancel doesn't wait for blocked read");reader.join(3000);
        check(!reader.isAlive()&&result.get()==NdjsonStreamBridge.Progress.STOPPED&&source.closes==1,"owned close unblocks transport; no false failure terminal");
        terminal(q,t,ConversationChunkQueue.Kind.CANCELLED,null);q.close();bridge.close();
    }
    private static void expectFault(byte[] bytes,ConversationChunkQueue.Failure failure){
        ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=ticket(q);Counting src=new Counting(bytes);NdjsonStreamBridge b=new NdjsonStreamBridge(src,q,t);
        int steps=0;
        while(b.state()==NdjsonStreamBridge.State.OPEN&&steps++<NdjsonStreamBridge.MAX_FRAMES+2){b.pump();if(b.state()==NdjsonStreamBridge.State.OPEN)q.drainFair(128,64*1024);}
        check(b.state()==NdjsonStreamBridge.State.ERROR&&b.failure()==failure&&src.closed&&src.closes==1,"strict bounded stream fault and owned close: "+failure);
        check(b.pump()==NdjsonStreamBridge.Progress.STOPPED,"failed bridge cannot restart");terminal(q,t,ConversationChunkQueue.Kind.ERROR,failure);q.close();
    }
    private static void expectFault(String s,ConversationChunkQueue.Failure failure){expectFault(utf8(s),failure);}
    private static void malformed(){
        ConversationChunkQueue.Failure invalid=ConversationChunkQueue.Failure.INVALID,incomplete=ConversationChunkQueue.Failure.INCOMPLETE,limit=ConversationChunkQueue.Failure.LIMIT;
        for(String bad:Arrays.asList("\ufeff"+start(),start().replace("\n","\r\n"),delta(0,"x"),start().replace("\"v\":1","\"v\":2"),
                start().replace("\"v\":1","\"v\":1.0"),start().replace("\"v\":1","\"v\":true"),start().replace("\"v\":1","\"v\":01"),
                start().replace("\"seq\":0","\"seq\":-0"),start().replace("\"seq\":0","\"seq\":0e0"),start().replace(REQUEST.toString(),REQUEST.toString().toUpperCase(Locale.ROOT)),
                start().replace(REQUEST.toString(),CONVERSATION.toString()),start().replace("\"v\":1","\"v\":1,\"v\":1"),
                start().replace("\"type\":\"start\"","\"type\":\"start\",\"extra\":\"x\""),start().replace("\"type\":\"start\"","\"type\":{}"),
                start()+start(),start()+delta(2,"gap"),start()+delta(1,""),start()+prefix(1,"delta")+",\"text\":null}\n",
                start()+prefix(1,"delta")+",\"text\":\"\\uD800\"}\n",start()+prefix(1,"delta")+",\"text\":\"\\uDC00\"}\n",
                start()+prefix(1,"delta")+",\"text\":\"a\u0001b\"}\n",start()+prefix(1,"delta")+",\"text\":\"\\q\"}\n",
                start()+delta(1,"x")+prefix(2,"unknown")+"}\n",start()+error(1,"unknown"),start()+prefix(1,"error")+",\"code\":\"refusal\",\"raw\":\"synthetic\"}\n",
                start()+delta(1,"x")+prefix(2,"done")+",\"text\":\"extra\"}\n",start()+delta(1,"x")+delta(1,"dup")))expectFault(bad,invalid);
        expectFault(concat(utf8(start()+prefix(1,"delta")+",\"text\":\""),concat(new byte[]{(byte)0xc0,(byte)0xaf},utf8("\"}\n"))),invalid);
        expectFault(concat(utf8(start()+prefix(1,"delta")+",\"text\":\""),concat(new byte[]{(byte)0xed,(byte)0xa0,(byte)0x80},utf8("\"}\n"))),invalid);
        for(String bad:Arrays.asList("",start().substring(0,start().length()-1),start(),start()+delta(1,"partial"),start()+done(1),start()+delta(1," \t\u0085\u00a0")+done(2),start()+delta(1,"x")+done(2).substring(0,done(2).length()-1)))expectFault(bad,incomplete);
        expectFault(start()+delta(1,repeat("a",1025)),limit);expectFault(start()+delta(1,repeat("🙂",257)),limit);
        expectFault(pad(start(),8193),limit);
        StringBuilder huge=new StringBuilder(start());for(int i=1;i<=12;i++)huge.append(delta(i,repeat("x",1024)));expectFault(huge.toString(),limit);
        StringBuilder frames=new StringBuilder(start());for(int i=1;i<=1023;i++)frames.append(delta(i,"x"));expectFault(frames.toString(),limit);
        StringBuilder wire=new StringBuilder(pad(start(),8192));for(int i=1;i<=32;i++)wire.append(pad(delta(i,"x"),8192));expectFault(wire.toString(),limit);
    }
    private static void limitsAndErrors(){
        Map<String,ConversationChunkQueue.Failure> codes=new LinkedHashMap<>();codes.put("timeout",ConversationChunkQueue.Failure.TIMEOUT);codes.put("incomplete",ConversationChunkQueue.Failure.INCOMPLETE);codes.put("refusal",ConversationChunkQueue.Failure.REFUSAL);codes.put("invalid",ConversationChunkQueue.Failure.INVALID);codes.put("unavailable",ConversationChunkQueue.Failure.UNAVAILABLE);codes.put("rate_limit",ConversationChunkQueue.Failure.RATE_LIMIT);codes.put("limit",ConversationChunkQueue.Failure.LIMIT);
        for(Map.Entry<String,ConversationChunkQueue.Failure> entry:codes.entrySet()){
            ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=ticket(q);Counting src=new Counting(start()+error(1,entry.getKey())+"not read");NdjsonStreamBridge b=new NdjsonStreamBridge(src,q,t);
            check(b.pump()==NdjsonStreamBridge.Progress.START&&b.pump()==NdjsonStreamBridge.Progress.TERMINAL&&b.state()==NdjsonStreamBridge.State.ERROR&&b.failure()==entry.getValue(),"valid safe sourced error: "+entry.getKey());
            check(src.at==utf8(start()+error(1,entry.getKey())).length&&src.closed,"error terminal ends source");
            ConversationChunkQueue.Event e=terminal(q,t,ConversationChunkQueue.Kind.ERROR,entry.getValue());check(e.ordinal==0&&e.stream==ConversationChunkQueue.Stream.OUTPUT_TEXT,"sourced error ordinal");q.close();
        }
        ConversationChunkQueue cancelQueue=new ConversationChunkQueue();ConversationChunkQueue.Ticket cancelTicket=ticket(cancelQueue);Counting cancelled=new Counting(start()+delta(1,"pre")+error(2,"cancelled"));NdjsonStreamBridge cancelBridge=new NdjsonStreamBridge(cancelled,cancelQueue,cancelTicket);
        cancelBridge.pump();cancelBridge.pump();check(cancelBridge.pump()==NdjsonStreamBridge.Progress.TERMINAL&&cancelBridge.state()==NdjsonStreamBridge.State.CANCELLED&&cancelQueue.stats().pendingEvents==1,"gateway cancellation discards accepted backlog");
        ConversationChunkQueue.Event event=terminal(cancelQueue,cancelTicket,ConversationChunkQueue.Kind.CANCELLED,null);check(event.ordinal==1,"sourced cancel ordinal");cancelQueue.close();
        // Accept exact text-codepoint and byte maxima, using real astral scalars (not UTF-16 units).
        StringBuilder text=new StringBuilder(pad(start(),8192));int seq=1;for(int i=0;i<46;i++)text.append(delta(seq++,repeat("🙂",256)));text.append(delta(seq++,repeat("🙂",224)));text.append(done(seq));
        ConversationChunkQueue q=new ConversationChunkQueue();ConversationChunkQueue.Ticket t=ticket(q);Counting src=new Counting(text.toString());NdjsonStreamBridge b=new NdjsonStreamBridge(src,q,t);int chars=0,bytes=0;
        while(b.state()==NdjsonStreamBridge.State.OPEN){b.pump();if(b.state()==NdjsonStreamBridge.State.OPEN)for(ConversationChunkQueue.Event e:q.drainFair(128,64*1024)){chars+=e.text.codePointCount(0,e.text.length());bytes+=e.utf8Bytes;}}
        check(b.state()==NdjsonStreamBridge.State.COMPLETE&&chars==12000&&bytes==48000,"exact max scalar and UTF8 text accepted");terminal(q,t,ConversationChunkQueue.Kind.COMPLETE,null);q.close();
        StringBuilder frameMax=new StringBuilder(start());for(int i=1;i<=1022;i++)frameMax.append(delta(i,"x"));frameMax.append(done(1023));
        ConversationChunkQueue fq=new ConversationChunkQueue();ConversationChunkQueue.Ticket ft=ticket(fq);NdjsonStreamBridge fb=new NdjsonStreamBridge(new Counting(frameMax.toString()),fq,ft);int chunks=0;
        while(fb.state()==NdjsonStreamBridge.State.OPEN){fb.pump();if(fb.state()==NdjsonStreamBridge.State.OPEN)chunks+=fq.drainFair(128,64*1024).size();}
        check(fb.state()==NdjsonStreamBridge.State.COMPLETE&&chunks==1022,"exact 1024 frames incl start and done accepted");terminal(fq,ft,ConversationChunkQueue.Kind.COMPLETE,null);fq.close();
        ConversationChunkQueue tight=new ConversationChunkQueue(new ConversationChunkQueue.Limits(1,2,4,2,4,2,3,8));ConversationChunkQueue.Ticket tt=ticket(tight);NdjsonStreamBridge tb=new NdjsonStreamBridge(new Counting(start()+delta(1,"abc")+done(2)),tight,tt);tb.pump();check(tb.pump()==NdjsonStreamBridge.Progress.TERMINAL&&tb.failure()==ConversationChunkQueue.Failure.LIMIT,"queue limit terminates safely without retry");terminal(tight,tt,ConversationChunkQueue.Kind.ERROR,ConversationChunkQueue.Failure.LIMIT);tight.close();
        for(boolean timeout:new boolean[]{true,false}){
            ConversationChunkQueue fault=new ConversationChunkQueue();ConversationChunkQueue.Ticket ticket=ticket(fault);
            InputStream input=new InputStream(){public int read()throws IOException{if(timeout)throw new InterruptedIOException("synthetic sensitive-like internal error");throw new IOException("synthetic sensitive-like internal error");}};
            NdjsonStreamBridge failed=new NdjsonStreamBridge(input,fault,ticket);ConversationChunkQueue.Failure expected=timeout?ConversationChunkQueue.Failure.TIMEOUT:ConversationChunkQueue.Failure.UNAVAILABLE;
            check(failed.pump()==NdjsonStreamBridge.Progress.TERMINAL&&failed.failure()==expected,"transport errors mapped without raw exception details");terminal(fault,ticket,ConversationChunkQueue.Kind.ERROR,expected);fault.close();
        }
    }
    public static void main(String[] args)throws Exception{
        pipedIncremental();backpressure();cancelAndStale();cancelBlocked();malformed();limitsAndErrors();
        System.out.println(checks+" strict incremental NDJSON, queue backpressure, terminal and generation checks passed (synthetic streams only)");
    }
}
