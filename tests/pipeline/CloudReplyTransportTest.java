package com.phonei.app;

import java.io.*;
import java.net.URL;
import java.net.InetSocketAddress;
import java.security.KeyStore;
import com.sun.net.httpserver.*;
import javax.net.ssl.*;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;

/** Deterministic, platform-free transport lifecycle checks. Only fake synthetic endpoints. */
public final class CloudReplyTransportTest {
    private static final String BASE="https://example.test";
    private static final long WAIT=4;
    private static int checks;
    private static void check(boolean good,String name){if(!good)throw new AssertionError(name);checks++;}
    private static void await(CountDownLatch latch)throws Exception{check(latch.await(WAIT,TimeUnit.SECONDS),"barrier reached");}
    private static void hold(CountDownLatch latch){
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(WAIT);
        for(;;)try{
            if(!latch.await(Math.max(1,end-System.nanoTime()),TimeUnit.NANOSECONDS))throw new AssertionError("barrier timeout");
            return;
        }catch(InterruptedException ignored){/* Model platform I/O that does not respect Future interruption. */}
    }
    private static final class Conn extends HttpsURLConnection {
        final CountDownLatch opened=new CountDownLatch(1),configured=new CountDownLatch(1),disconnected=new CountDownLatch(1);
        final CountDownLatch gateConfigure,gateOpen,gateDisconnect;
        final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        final AtomicInteger writes=new AtomicInteger(),outputs=new AtomicInteger(),disconnects=new AtomicInteger();
        Conn(URL url,CountDownLatch gateConfigure,CountDownLatch gateOpen,CountDownLatch gateDisconnect){
            super(url);this.gateConfigure=gateConfigure;this.gateOpen=gateOpen;this.gateDisconnect=gateDisconnect;
        }
        @Override public void setFixedLengthStreamingMode(int length){
            super.setFixedLengthStreamingMode(length);configured.countDown();if(gateConfigure!=null)hold(gateConfigure);
        }
        @Override public OutputStream getOutputStream(){
            outputs.incrementAndGet();opened.countDown();if(gateOpen!=null)hold(gateOpen);
            return new OutputStream(){
                @Override public void write(int b){writes.incrementAndGet();bytes.write(b);}
                @Override public void write(byte[] b,int off,int n){writes.incrementAndGet();bytes.write(b,off,n);}
            };
        }
        @Override public int getResponseCode(){return 200;}
        @Override public InputStream getInputStream()throws IOException{
            Map<String,Object> payload=DevProviderJson.object(DevProviderJson.parse(new String(bytes.toByteArray(),StandardCharsets.UTF_8)));
            if(!"Hello".equals(payload.get("text"))||!"en".equals(payload.get("language"))||payload.size()!=3)
                throw new IOException("wrong reviewed body");
            String answer="{\"request_id\":"+DevProviderJson.quote((String)payload.get("request_id"))+",\"text\":\"fresh\"}";
            return new ByteArrayInputStream(answer.getBytes(StandardCharsets.UTF_8));
        }
        @Override public void disconnect(){disconnects.incrementAndGet();disconnected.countDown();if(gateDisconnect!=null)hold(gateDisconnect);}
        @Override public void connect(){} @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return "synthetic";}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
    }
    private static void send(CloudReplyTransport transport,CloudReplyTransport.Reply callback){
        transport.ask(BASE,"synthetic-token","respond","Hello","en",callback);
    }
    private static Runnable posted(BlockingQueue<Runnable> owner)throws Exception{
        Runnable callback=owner.poll(WAIT,TimeUnit.SECONDS);
        check(callback!=null,"result posted");return callback;
    }
    private static void cancelledBeforeConnectReturns()throws Exception{
        BlockingQueue<Runnable> queue=new LinkedBlockingQueue<>();
        CountDownLatch inFactory=new CountDownLatch(1),factoryGate=new CountDownLatch(1);
        Conn first=new Conn(new URL(BASE+"/v1/ai/respond"),null,null,null);
        try(CloudReplyTransport t=new CloudReplyTransport(queue::add,url->{inFactory.countDown();hold(factoryGate);return first;})){
            send(t,(a,b,c)->{throw new AssertionError("cancelled callback");});
            await(inFactory);t.cancel();factoryGate.countDown();await(first.disconnected);
            check(first.outputs.get()==0&&first.writes.get()==0,"late connector never opens body");
            check(queue.isEmpty(),"cancelled connector has no owner callback");
        }finally{factoryGate.countDown();}
    }
    private static void cancelledWhilePreparingOrOpening(boolean insideOutput)throws Exception{
        BlockingQueue<Runnable> queue=new LinkedBlockingQueue<>();
        CountDownLatch gate=new CountDownLatch(1),stopGate=new CountDownLatch(1),returned=new CountDownLatch(1);
        Conn old=new Conn(new URL(BASE+"/v1/ai/respond"),insideOutput?null:gate,insideOutput?gate:null,stopGate);
        Conn fresh=new Conn(new URL(BASE+"/v1/ai/respond"),null,null,null);
        AtomicInteger opens=new AtomicInteger(),delivered=new AtomicInteger();
        try(CloudReplyTransport t=new CloudReplyTransport(queue::add,url->opens.getAndIncrement()==0?old:fresh)){
            send(t,(a,b,c)->{throw new AssertionError("cancelled reply");});
            await(insideOutput?old.opened:old.configured);
            Thread ui=new Thread(()->{t.cancel();returned.countDown();});
            ui.start();await(old.disconnected);
            check(returned.await(1,TimeUnit.SECONDS),"cancel returns while platform disconnect remains blocked");
            gate.countDown();stopGate.countDown();ui.join();
            // Same serialized owner's replacement is admitted only explicitly.
            // Await its terminal on the same worker, proving old I/O and cleanup settled.
            send(t,(a,b,c)->{if(!b)throw new AssertionError("fresh failure");delivered.incrementAndGet();});
            posted(queue).run();
            check(delivered.get()==1&&fresh.writes.get()==1,"replacement after old worker has exited");
            check(old.disconnects.get()>=1,"old connection teardown observed");
            check(opens.get()==2,"no implicit retry");
            check(old.writes.get()==0,"cancelled before write emits no body");
            check(old.outputs.get()==(insideOutput?1:0),"pre-open cancel does not acquire body");
            check(queue.isEmpty(),"old owner has no callback");
        }finally{gate.countDown();stopGate.countDown();}
    }
    private static void oldTerminalAndFreshOwner()throws Exception{
        BlockingQueue<Runnable> owner=new LinkedBlockingQueue<>();
        AtomicInteger callbacks=new AtomicInteger();
        Conn old=new Conn(new URL(BASE+"/v1/ai/respond"),null,null,null);
        Conn reused=new Conn(new URL(BASE+"/v1/ai/respond"),null,null,null);
        Conn newOwner=new Conn(new URL(BASE+"/v1/ai/respond"),null,null,null);
        AtomicInteger open=new AtomicInteger();
        try(CloudReplyTransport t=new CloudReplyTransport(owner::add,url->open.getAndIncrement()==0?old:reused);
            CloudReplyTransport fresh=new CloudReplyTransport(owner::add,url->newOwner)){
            send(t,(a,b,c)->{throw new AssertionError("old terminal after cancel");});
            Runnable queuedOld=posted(owner);
            check(old.writes.get()==1&&old.getInstanceFollowRedirects()==false&&"POST".equals(old.getRequestMethod()),"one reviewed fixed HTTPS POST");
            t.cancel();
            send(t,(a,b,c)->{throw new AssertionError("old terminal after close");});
            Runnable queuedReused=posted(owner);
            queuedOld.run();t.close();
            send(t,(a,b,c)->{throw new AssertionError("retired owner cannot send");});
            queuedReused.run();
            send(fresh,(a,b,c)->{if(!b||c!=200||!"fresh".equals(a))throw new AssertionError("valid fresh terminal");callbacks.incrementAndGet();});
            Runnable finalReply=posted(owner);finalReply.run();finalReply.run();
            check(callbacks.get()==1,"only fresh terminal delivered once");
            check(open.get()==2&&newOwner.writes.get()==1&&owner.isEmpty(),"no automatic replay");
        }
    }
    private static void boundedReplacementBurst()throws Exception{
        BlockingQueue<Runnable> owner=new LinkedBlockingQueue<>();
        CountDownLatch firstEntered=new CountDownLatch(1),release=new CountDownLatch(1);
        AtomicInteger opens=new AtomicInteger(),delivered=new AtomicInteger();
        Conn first=new Conn(new URL(BASE+"/v1/ai/respond"),null,null,null);
        Conn last=new Conn(new URL(BASE+"/v1/ai/respond"),null,null,null);
        try(CloudReplyTransport t=new CloudReplyTransport(owner::add,url->{
            if(opens.getAndIncrement()!=0)return last;
            firstEntered.countDown();hold(release);return first;
        })){
            send(t,(a,b,c)->{throw new AssertionError("retired request");});await(firstEntered);
            for(int i=0;i<100;i++)send(t,(a,b,c)->{throw new AssertionError("replaced request");});
            send(t,(a,b,c)->{if(!b)throw new AssertionError("last failed");delivered.incrementAndGet();});
            release.countDown();posted(owner).run();
            check(opens.get()==2&&first.writes.get()==0&&last.writes.get()==1&&delivered.get()==1,"bounded queue keeps only the latest explicit request");
        }finally{release.countDown();}
    }
    private static final class TlsFixture implements AutoCloseable{
        final HttpsServer server;final SSLContext client;
        final ExecutorService threads=Executors.newFixedThreadPool(2);
        final AtomicInteger requests=new AtomicInteger(),redirects=new AtomicInteger(),mode=new AtomicInteger();
        final AtomicReference<Throwable> error=new AtomicReference<>();
        final CountDownLatch stallArrived=new CountDownLatch(1),stallRelease=new CountDownLatch(1);
        TlsFixture(String keyPath)throws Exception{
            KeyStore key=KeyStore.getInstance("PKCS12");char[] pass="fixture-ephemeral".toCharArray();
            try(InputStream in=new FileInputStream(keyPath)){key.load(in,pass);}
            KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(key,pass);
            TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(key);
            SSLContext sc=SSLContext.getInstance("TLS");sc.init(km.getKeyManagers(),null,null);
            client=SSLContext.getInstance("TLS");client.init(null,tm.getTrustManagers(),null);
            server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),4);server.setHttpsConfigurator(new HttpsConfigurator(sc));
            server.setExecutor(threads);server.createContext("/v1/ai/respond",this::handle);
            server.createContext("/never",x->{redirects.incrementAndGet();x.sendResponseHeaders(500,-1);x.close();});server.start();
        }
        HttpsURLConnection open(URL u)throws IOException{
            HttpsURLConnection c=(HttpsURLConnection)u.openConnection();c.setSSLSocketFactory(client.getSocketFactory());return c;
        }
        String origin(){return "https://127.0.0.1:"+server.getAddress().getPort();}
        void handle(HttpExchange x){
            int phase=mode.get();requests.incrementAndGet();
            try{
                if(!"POST".equals(x.getRequestMethod())||!"Bearer synthetic-token".equals(x.getRequestHeaders().getFirst("Authorization"))
                    ||x.getRequestHeaders().getFirst("Content-Length")==null)throw new AssertionError("reviewed TLS request mismatch");
                Map<String,Object> body=DevProviderJson.object(DevProviderJson.parse(new String(x.getRequestBody().readNBytes(16385),StandardCharsets.UTF_8)));
                if(!"हिंदी \"quote\" 😀".equals(body.get("text"))||!"Hindi".equals(body.get("language"))||body.size()!=3)
                    throw new AssertionError("exact multilingual request mismatch");
                if(phase==1){x.getResponseHeaders().set("Location","/never");x.sendResponseHeaders(302,-1);return;}
                if(phase==2){x.sendResponseHeaders(401,-1);return;}
                if(phase==3){x.sendResponseHeaders(429,-1);return;}
                if(phase==5){stallArrived.countDown();stallRelease.await(WAIT,TimeUnit.SECONDS);}
                String id=phase==4?"wrong-id":DevProviderJson.str(body.get("request_id"));
                String response="{\"request_id\":"+DevProviderJson.quote(id)+",\"text\":\"सही जवाब 😀\"}";
                byte[] payload=response.getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(200,payload.length);
                try(OutputStream out=x.getResponseBody()){out.write(payload);}
            }catch(IOException close){if(phase!=5)error.compareAndSet(null,close);}
            catch(Throwable failure){error.compareAndSet(null,failure);}
            finally{x.close();}
        }
        public void close(){stallRelease.countDown();server.stop(0);threads.shutdownNow();}
    }
    private static void tls(String keyPath)throws Exception{
        BlockingQueue<Runnable> owner=new LinkedBlockingQueue<>();
        try(TlsFixture f=new TlsFixture(keyPath);CloudReplyTransport t=new CloudReplyTransport(owner::add,f::open);
            CloudReplyTransport recreated=new CloudReplyTransport(owner::add,f::open)){
            int[] codes={200,302,401,429,200};
            for(int i=0;i<codes.length;i++){
                f.mode.set(i);final int expected=codes[i];final boolean success=i==0;
                AtomicInteger delivered=new AtomicInteger();
                t.ask(f.origin(),"synthetic-token","respond","हिंदी \"quote\" 😀","Hindi",(a,b,c)->{
                    if(c!=expected||b!=success||(success&&!"सही जवाब 😀".equals(a)))throw new AssertionError("wrong TLS result");
                    delivered.incrementAndGet();
                });posted(owner).run();
                check(delivered.get()==1,"one TLS reply");
            }
            check(f.requests.get()==5&&f.redirects.get()==0&&f.error.get()==null,"no redirect, retry or request-body mutation");
            f.mode.set(5);
            t.ask(f.origin(),"synthetic-token","respond","हिंदी \"quote\" 😀","Hindi",(a,b,c)->{throw new AssertionError("retired TLS owner");});
            await(f.stallArrived);t.close();f.mode.set(0);f.stallRelease.countDown();
            AtomicInteger fresh=new AtomicInteger();
            recreated.ask(f.origin(),"synthetic-token","respond","हिंदी \"quote\" 😀","Hindi",(a,b,c)->{
                if(!b||c!=200||!"सही जवाब 😀".equals(a))throw new AssertionError("fresh TLS result");fresh.incrementAndGet();
            });
            posted(owner).run();
            check(fresh.get()==1&&f.requests.get()==7&&f.redirects.get()==0&&f.error.get()==null,"cancelled already-sent TLS attempt not replayed; fresh owner works");
            check(owner.isEmpty(),"no stale terminal queued");
        }
    }
    public static void main(String[] args)throws Exception{
        cancelledBeforeConnectReturns();cancelledWhilePreparingOrOpening(false);cancelledWhilePreparingOrOpening(true);oldTerminalAndFreshOwner();boundedReplacementBurst();if(args.length>0)tls(args[0]);
        System.out.println("CloudReplyTransport lifecycle: "+checks+" checks passed (synthetic platform I/O and optional pinned localhost TLS)");
    }
}
