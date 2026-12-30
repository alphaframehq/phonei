package com.phonei.app;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import javax.net.ssl.*;

public final class GatewayStreamingCallTest {
    static int checks;
    static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    static String frame(String id,int seq,String kind,String suffix){
        return "{\"v\":1,\"request_id\":\""+id+"\",\"seq\":"+seq+",\"type\":\""+kind+"\""+suffix+"}\n";
    }
    static void write(OutputStream out,String text)throws IOException{out.write(text.getBytes(StandardCharsets.UTF_8));out.flush();}

    static final class Fixture implements AutoCloseable{
        final ExecutorService service=Executors.newFixedThreadPool(2);
        final HttpsServer server;
        final SSLContext client;
        final AtomicInteger requests=new AtomicInteger(),redirects=new AtomicInteger();
        final AtomicReference<Throwable> error=new AtomicReference<>();
        final AtomicInteger phase=new AtomicInteger();
        final CountDownLatch allowB=new CountDownLatch(1),bSent=new CountDownLatch(1);
        final CountDownLatch cancelledRelease=new CountDownLatch(1);

        Fixture(String keyPath)throws Exception{
            KeyStore key=KeyStore.getInstance("PKCS12");
            char[] pass="fixture-ephemeral".toCharArray();
            try(InputStream f=new FileInputStream(keyPath)){key.load(f,pass);}
            KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(key,pass);
            TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(key);
            SSLContext serverContext=SSLContext.getInstance("TLS");
            serverContext.init(km.getKeyManagers(),null,null);
            client=SSLContext.getInstance("TLS");client.init(null,tm.getTrustManagers(),null);
            server=HttpsServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),4);
            server.setHttpsConfigurator(new HttpsConfigurator(serverContext));
            server.setExecutor(service);
            server.createContext(GatewayStreamingCall.PATH,this::handle);
            server.createContext("/never",exchange->{redirects.incrementAndGet();exchange.sendResponseHeaders(500,-1);exchange.close();});
            server.start();
        }
        HttpsURLConnection open(URL u)throws IOException{
            HttpsURLConnection c=(HttpsURLConnection)u.openConnection();
            // Trust only the one ephemeral test date/key; not installed globally.
            c.setSSLSocketFactory(client.getSocketFactory());return c;
        }
        String origin(){return "https://127.0.0.1:"+server.getAddress().getPort();}
        void handle(HttpExchange x){
            int mode=phase.get();
            try{
                requests.incrementAndGet();
                if(!"POST".equals(x.getRequestMethod())||!"Bearer fixture_only_123".equals(x.getRequestHeaders().getFirst("Authorization"))
                    ||!"application/x-ndjson".equals(x.getRequestHeaders().getFirst("Accept"))
                    ||!"identity".equals(x.getRequestHeaders().getFirst("Accept-Encoding")))
                    throw new AssertionError("request contract not reviewed");
                String raw=new String(x.getRequestBody().readNBytes(16385),StandardCharsets.UTF_8);
                Matcher m=Pattern.compile("\"request_id\":\"([0-9a-f-]{36})\"").matcher(raw);
                if(!m.find()||!raw.contains("\"language\":\"Hindi\"")||!raw.contains("synthetic \\\"quoted\\\""))throw new AssertionError("bad request envelope");
                String id=m.group(1);
                if(mode==1){x.getResponseHeaders().set("Location","/never");x.sendResponseHeaders(302,-1);return;}
                if(mode==2){x.sendResponseHeaders(429,-1);return;}
                if(mode==10){x.sendResponseHeaders(401,-1);return;}
                x.getResponseHeaders().set("Content-Type",mode==3?"application/json":"application/x-ndjson; charset=utf-8");
                x.getResponseHeaders().set("Cache-Control","no-store");
                if(mode==4)x.getResponseHeaders().set("Content-Encoding","gzip");
                if(mode==8)x.getResponseHeaders().add("Content-Type","text/plain");
                String strict=frame(id,0,"start","")+frame(id,1,"delta",",\"text\":\"first A\"")+frame(id,2,"done","");
                if(mode==7||mode==9){
                    x.sendResponseHeaders(200,strict.getBytes(StandardCharsets.UTF_8).length+(mode==7?10:0));
                    try(OutputStream out=x.getResponseBody()){write(out,strict);}
                    return;
                }
                x.sendResponseHeaders(200,0);
                try(OutputStream out=x.getResponseBody()){
                    write(out,frame(id,0,"start","")+frame(id,1,"delta",",\"text\":\"first A\""));
                    if(mode==0){
                        if(!allowB.await(4,TimeUnit.SECONDS))throw new AssertionError("caller never saw A before B");
                        bSent.countDown();write(out,frame(id,2,"delta",",\"text\":\" then B\"")+frame(id,3,"done",""));
                    }else if(mode==5){cancelledRelease.await(4,TimeUnit.SECONDS);}
                    else if(mode==6)write(out,frame(id,2,"done","")+frame(id,3,"done",""));
                }
            }catch(IOException possibleClosed){
                if(mode!=3&&mode!=4&&mode!=5&&mode!=6&&mode!=7&&mode!=8)error.compareAndSet(null,possibleClosed);
            }catch(Throwable t){error.compareAndSet(null,t);}
            finally{x.close();}
        }
        public void close(){
            allowB.countDown();cancelledRelease.countDown();server.stop(0);service.shutdownNow();
        }
    }

    static ConversationChunkQueue.Ticket begin(ConversationReplyUi replies,UUID conversation,Fixture fixture,ConversationReplyUiTest.FakeSink sink){
        ConversationChunkQueue.Admission r=replies.begin(conversation,UUID.randomUUID(),
            new GatewayStreamingCall(fixture.origin(),"fixture_only_123","synthetic \"quoted\"","Hindi",fixture::open),sink);
        check(r.status==ConversationChunkQueue.AdmissionStatus.STARTED,"new request admitted");
        return r.ticket;
    }
    /** Model an Android platform body opener that outlives an interrupt and
     * even an early disconnect. The actual stream transport must never write
     * the reviewed body after cancellation becomes known. */
    private static final class BlockedOutput extends HttpsURLConnection {
        final CountDownLatch entering=new CountDownLatch(1),openGate=new CountDownLatch(1),bodyClosed=new CountDownLatch(1),
            earlyDisconnected=new CountDownLatch(1),finalDisconnected=new CountDownLatch(1);
        final AtomicInteger writes=new AtomicInteger(),responseReads=new AtomicInteger(),disconnects=new AtomicInteger();
        BlockedOutput(URL url){super(url);}
        @Override public OutputStream getOutputStream(){
            entering.countDown();
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            for(;;)try{
                if(!openGate.await(Math.max(1,until-System.nanoTime()),TimeUnit.NANOSECONDS))throw new AssertionError("output gate timeout");
                break;
            }catch(InterruptedException ignored){/* platform connect can ignore Future cancellation */}
            return new OutputStream(){
                @Override public void write(int b){writes.incrementAndGet();}
                @Override public void write(byte[] b,int off,int n){writes.incrementAndGet();}
                @Override public void close(){bodyClosed.countDown();}
            };
        }
        @Override public int getResponseCode(){responseReads.incrementAndGet();return 500;}
        @Override public void disconnect(){if(disconnects.incrementAndGet()==1)earlyDisconnected.countDown();else finalDisconnected.countDown();}
        @Override public void connect(){}
        @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return "synthetic";}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
    }
    private static void cancelledWhileOpeningBody()throws Exception{
        ConversationReplyUiTest.Owner owner=new ConversationReplyUiTest.Owner();
        ConversationReplyUiTest.FakeSink sink=new ConversationReplyUiTest.FakeSink();
        AtomicReference<BlockedOutput> ref=new AtomicReference<>();
        CountDownLatch created=new CountDownLatch(1);
        GatewayStreamingCall call=new GatewayStreamingCall("https://example.test","fixture_only_123","synthetic \"quoted\"","Hindi",url->{
            BlockedOutput old=new BlockedOutput(url);ref.set(old);created.countDown();return old;
        });
        try(ConversationReplyUi replies=new ConversationReplyUi(owner)){
            ConversationChunkQueue.Admission r=replies.begin(UUID.randomUUID(),UUID.randomUUID(),call,sink);
            check(r.status==ConversationChunkQueue.AdmissionStatus.STARTED,"explicit reviewed request admitted");
            check(created.await(3,TimeUnit.SECONDS),"connection constructed");
            BlockedOutput blocked=ref.get();
            try{
                check(blocked.entering.await(3,TimeUnit.SECONDS),"platform body open in flight");
                check(replies.cancel(r.ticket),"owner cancels before first write");
                check(blocked.earlyDisconnected.await(3,TimeUnit.SECONDS),"early background disconnect completed");
                blocked.openGate.countDown();
                check(blocked.bodyClosed.await(3,TimeUnit.SECONDS),"late returned output closed");
                check(blocked.writes.get()==0&&blocked.responseReads.get()==0,"late body never sent or response queried");
                check(blocked.finalDisconnected.await(3,TimeUnit.SECONDS),"worker retains final disconnect after late connection");
                owner.flush();
                check(sink.commits==0&&sink.provisionalCalls==0&&sink.error==null,"old activity obtains no stale terminal");
            }finally{blocked.openGate.countDown();}
        }finally{BlockedOutput blocked=ref.get();if(blocked!=null)blocked.openGate.countDown();}
    }
    public static void main(String[] args)throws Exception{
        cancelledWhileOpeningBody();
        try(Fixture fixture=new Fixture(args[0])){
            ConversationReplyUiTest.Owner owner=new ConversationReplyUiTest.Owner();
            ConversationReplyUi replies=new ConversationReplyUi(owner);
            UUID conversation=UUID.randomUUID();
            ConversationReplyUiTest.FakeSink first=new ConversationReplyUiTest.FakeSink();
            begin(replies,conversation,fixture,first);
            // owner helper default two second poll may be tight on first provider/process startup.
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(7);
            while(!"first A".equals(first.provisional)){
                Runnable event=owner.jobs.poll(1,TimeUnit.SECONDS);if(event!=null)event.run();
                if(System.nanoTime()>until)throw new AssertionError("never saw TLS delta: "+fixture.error.get());
            }
            check(fixture.bSent.getCount()==1&&first.commits==0,"real HTTPS flush before B and before terminal");
            fixture.allowB.countDown();
            owner.until(()->first.commits==1);
            check("first A then B".equals(first.finalText),"actual TLS final");
            for(int mode=1;mode<=4;mode++){
                fixture.phase.set(mode);
                ConversationReplyUiTest.FakeSink failed=new ConversationReplyUiTest.FakeSink();
                begin(replies,conversation,fixture,failed);owner.until(()->failed.error!=null);
                check(failed.commits==0&&failed.provisionalCalls==0,"pre-stream HTTP rejection "+mode);
                check(failed.error==(mode==2?ConversationChunkQueue.Failure.RATE_LIMIT:
                      mode==1?ConversationChunkQueue.Failure.UNAVAILABLE:ConversationChunkQueue.Failure.INVALID),"safe fixed rejection "+mode);
            }
            check(fixture.redirects.get()==0,"no redirect ever followed");
            fixture.phase.set(5);
            ConversationReplyUiTest.FakeSink old=new ConversationReplyUiTest.FakeSink();
            ConversationChunkQueue.Ticket oldTicket=begin(replies,conversation,fixture,old);
            owner.until(()->"first A".equals(old.provisional));
            check(replies.cancel(oldTicket),"user Stop accepted while TLS read pending");
            fixture.cancelledRelease.countDown();
            fixture.phase.set(6);
            ConversationReplyUiTest.FakeSink later=new ConversationReplyUiTest.FakeSink();
            begin(replies,conversation,fixture,later);owner.until(()->later.error!=null);
            check(later.error==ConversationChunkQueue.Failure.INVALID&&later.commits==0,"trailing wire terminal rejected");
            check(old.commits==0&&old.provisional.isEmpty(),"cancelled request never commits and stale bytes not shown");
            fixture.phase.set(8);
            ConversationReplyUiTest.FakeSink duplicate=new ConversationReplyUiTest.FakeSink();
            begin(replies,conversation,fixture,duplicate);owner.until(()->duplicate.error!=null);
            check(duplicate.error==ConversationChunkQueue.Failure.INVALID&&duplicate.provisionalCalls==0,"duplicate media type rejected");
            fixture.phase.set(9);
            ConversationReplyUiTest.FakeSink fixed=new ConversationReplyUiTest.FakeSink();
            begin(replies,conversation,fixture,fixed);owner.until(()->fixed.commits!=0);
            check(fixed.finalText.equals("first A"),"complete fixed-length entity accepted");
            fixture.phase.set(10);
            GatewayStreamingCall unauthorized=new GatewayStreamingCall(fixture.origin(),"fixture_only_123","synthetic \"quoted\"","Hindi",fixture::open);
            ConversationReplyUiTest.FakeSink rejected=new ConversationReplyUiTest.FakeSink();
            check(replies.begin(conversation,UUID.randomUUID(),unauthorized,rejected).status==
                ConversationChunkQueue.AdmissionStatus.STARTED,"401 review admitted once");
            owner.until(()->rejected.error!=null);
            check(unauthorized.authenticationRejected()&&rejected.provisionalCalls==0&&rejected.commits==0,"401 typed rejection before text, no fallback");
            fixture.phase.set(7);
            ConversationReplyUiTest.FakeSink truncated=new ConversationReplyUiTest.FakeSink();
            begin(replies,conversation,fixture,truncated);owner.until(()->"first A".equals(truncated.provisional));
            fixture.server.stop(0); // Force the transport to close before the declared entity completes.
            owner.until(()->truncated.error!=null);
            check(truncated.error==ConversationChunkQueue.Failure.INCOMPLETE&&truncated.commits==0,"declared fixed entity truncation rejected");
            check(fixture.requests.get()==11,"one server request per user review, no replay");
            check(fixture.error.get()==null,"fixture finished without assertion/IO error");
            replies.close();
        }
        System.out.println("GatewayStreamingCall: "+checks+" checks passed via actual TLS loopback");
    }
}

