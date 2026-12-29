package com.phonei.app;
import com.sun.net.httpserver.*;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.security.KeyStore;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.nio.charset.StandardCharsets;

/** Private localhost HTTPS capabilities fixture only; no real gateway credentials or AI calls. */
public final class GatewayCapabilityFetchTest {
    static int count;
    static void check(boolean ok,String label){count++;if(!ok)throw new AssertionError(label);}
    static final String TOKEN="ps1_"+"S".repeat(43);
    static final String OTHER="ps1_"+"F".repeat(43);
    static final class Result{
        final GatewayCapabilities value;final GatewayOnboarding.Code failure;
        Result(GatewayCapabilities value,GatewayOnboarding.Code failure){this.value=value;this.failure=failure;}
    }
    static final class Fixture implements AutoCloseable{
        final HttpsServer server;final SSLContext client;
        final ExecutorService service=Executors.newFixedThreadPool(2);
        final AtomicInteger calls=new AtomicInteger(),redirects=new AtomicInteger(),mode=new AtomicInteger();
        final AtomicReference<Throwable> serverError=new AtomicReference<>();
        final CountDownLatch stallArrived=new CountDownLatch(1),stallRelease=new CountDownLatch(1);
        Fixture(String keyPath)throws Exception{
            KeyStore keys=KeyStore.getInstance("PKCS12");
            char[] pass="fixture-ephemeral".toCharArray();
            try(InputStream in=new FileInputStream(keyPath)){keys.load(in,pass);}
            KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,pass);
            TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(keys);
            SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,null);
            client=SSLContext.getInstance("TLS");client.init(null,tm.getTrustManagers(),null);
            server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),4);
            server.setHttpsConfigurator(new HttpsConfigurator(ctx));server.setExecutor(service);
            server.createContext("/v1/capabilities",this::handle);
            server.createContext("/never",x->{redirects.incrementAndGet();x.sendResponseHeaders(500,-1);x.close();});
            server.start();
        }
        String origin(){return "https://127.0.0.1:"+server.getAddress().getPort();}
        HttpsURLConnection open(URL url)throws IOException{
            HttpsURLConnection c=(HttpsURLConnection)url.openConnection();
            c.setSSLSocketFactory(client.getSocketFactory());return c;
        }
        void handle(HttpExchange x){
            int phase=mode.get();
            try{
                calls.incrementAndGet();
                if(!"GET".equals(x.getRequestMethod())||!("Bearer "+TOKEN).equals(x.getRequestHeaders().getFirst("Authorization"))
                    ||x.getRequestURI().getQuery()!=null||x.getRequestBody().read()!=-1)throw new AssertionError("unexpected request method/auth/body");
                if(phase==1){x.sendResponseHeaders(401,-1);return;}
                if(phase==2){x.sendResponseHeaders(404,-1);return;}
                if(phase==3){x.sendResponseHeaders(503,-1);return;}
                if(phase==4){x.getResponseHeaders().set("Location","/never");x.sendResponseHeaders(302,-1);return;}
                if(phase==8){
                    stallArrived.countDown();stallRelease.await(5,TimeUnit.SECONDS);
                }
                x.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
                if(phase!=6)x.getResponseHeaders().set("Cache-Control","no-store");
                if(phase==7)x.getResponseHeaders().add("Content-Type","text/plain");
                String body=phase==5?"malformed":GatewayCapabilitiesTest.data("configured","[\"analysis\",\"fast\",\"main\"]");
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(200,bytes.length);
                try(OutputStream out=x.getResponseBody()){out.write(bytes);}
            }catch(IOException close){if(phase!=8)serverError.compareAndSet(null,close);}
            catch(Throwable problem){serverError.compareAndSet(null,problem);}
            finally{x.close();}
        }
        public void close(){stallRelease.countDown();server.stop(0);service.shutdownNow();}
    }
    static Result waitResult(BlockingQueue<Runnable> owner,BlockingQueue<Result> results)throws Exception{
        Runnable callback=owner.poll(8,TimeUnit.SECONDS);if(callback==null)throw new AssertionError("No result callback");
        callback.run();
        Result r=results.poll(1,TimeUnit.SECONDS);if(r==null)throw new AssertionError("No owner result");return r;
    }
    public static void main(String[] args)throws Exception{
        try(Fixture f=new Fixture(args[0])){
            BlockingQueue<Runnable> owner=new ArrayBlockingQueue<>(16);
            BlockingQueue<Result> results=new ArrayBlockingQueue<>(16);
            GatewaySession session=new GatewaySession();session.set(f.origin(),TOKEN);
            try(GatewayStatusClient c=new GatewayStatusClient(owner::add,f::open,7000)){
                GatewayStatusClient.CapabilitiesReply reply=(value,error)->results.add(new Result(value,error));
                c.checkCapabilities(f.origin(),session,reply);Result ok=waitResult(owner,results);
                check(ok.value!=null&&ok.value.streaming==GatewayCapabilities.Streaming.CONFIGURED&&ok.failure==null,"actual authenticated GET");
                GatewayOnboarding.Code[] errors={GatewayOnboarding.Code.REAUTHENTICATE,GatewayOnboarding.Code.UNAVAILABLE,
                    GatewayOnboarding.Code.UNAVAILABLE,GatewayOnboarding.Code.INVALID_RESPONSE,GatewayOnboarding.Code.INVALID_RESPONSE,
                    GatewayOnboarding.Code.UNAVAILABLE,GatewayOnboarding.Code.UNAVAILABLE};
                for(int phase=1;phase<=7;phase++){
                    f.mode.set(phase);c.checkCapabilities(f.origin(),session,reply);Result r=waitResult(owner,results);
                    check(r.value==null&&r.failure==errors[phase-1],"safe failure phase "+phase);
                }
                check(f.redirects.get()==0,"no redirected request");
                session.set(f.origin(),"shared-token-fixture");
                int before=f.calls.get();
                c.checkCapabilities(f.origin(),session,reply);Result shared=waitResult(owner,results);
                check(shared.value==null&&shared.failure==GatewayOnboarding.Code.INSTALLATION_REQUIRED&&f.calls.get()==before,"non-installation token not transmitted");
                session.set(f.origin(),TOKEN);f.mode.set(8);c.checkCapabilities(f.origin(),session,reply);
                check(f.stallArrived.await(3,TimeUnit.SECONDS),"active request waiting on test server");
                session.set(f.origin(),OTHER);f.stallRelease.countDown();
                Runnable queued=owner.poll(8,TimeUnit.SECONDS);
                if(queued==null)throw new AssertionError("stale completion barrier missing");
                queued.run();check(results.isEmpty(),"stale bearer rotation suppresses result");
                check(f.calls.get()==9,"one GET each admitted explicit check, no retries");
                check(f.serverError.get()==null,"fixture server completed");
            }
        }
        System.out.println("GatewayCapabilityFetch: "+count+" checks passed through actual localhost TLS");
    }
}
