package com.phonei.app;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.net.ssl.HttpsURLConnection;

/** Synthetic HTTPS objects only. No DNS, provider, or gateway request. */
public class GatewayStatusClientTest {
    private static final String ORIGIN="https://gateway.example";
    private static final String TOKEN="ps1_ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopq";
    private static final String JSON="{\"status\":\"active\",\"expires_at\":\"2030-01-01T00:00:00Z\",\"remaining_calls\":7,\"quota_resets_at\":\"2029-12-31T00:00:00Z\"}";
    private static int checks;
    private static void check(boolean value,String label) {
        if(!value)throw new AssertionError(label);
        checks++;
    }
    private static GatewaySession session(String token) {
        GatewaySession s=new GatewaySession();s.set(ORIGIN,token);return s;
    }
    private static final class Fake extends HttpsURLConnection {
        final byte[] bytes;
        int code=200, reads=0;
        long declared=-1;
        String type="application/json; charset=utf-8", encoding;
        URL actual;
        volatile boolean disconnected;
        CountDownLatch waiting, release;
        Fake(byte[] bytes)throws Exception {super(new URL(ORIGIN+"/v1/session/status"));this.bytes=bytes;}
        @Override public void connect(){}
        @Override public void disconnect(){disconnected=true;if(release!=null)release.countDown();}
        @Override public boolean usingProxy(){return false;}
        @Override public String getCipherSuite(){return "mock";}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public int getResponseCode()throws IOException {
            if(waiting!=null){
                waiting.countDown();
                try { release.await(3,TimeUnit.SECONDS); }
                catch(InterruptedException e){throw new IOException("synthetic interrupted");}
            }
            return code;
        }
        @Override public URL getURL(){return actual==null?super.getURL():actual;}
        @Override public String getContentType(){return type;}
        @Override public String getContentEncoding(){return encoding;}
        @Override public long getHeaderFieldLong(String name,long fallback){return declared;}
        @Override public InputStream getInputStream(){reads++;return new ByteArrayInputStream(bytes);}
    }
    private static Fake ok()throws Exception{return new Fake(JSON.getBytes(StandardCharsets.UTF_8));}
    private static GatewayOnboarding.SessionStatus fetch(Fake f)throws Exception {
        try(GatewayStatusClient.HttpTransport t=new GatewayStatusClient.HttpTransport(url->f)){
            return GatewayOnboarding.fetchStatus(ORIGIN+":443/",session(TOKEN),t);
        }
    }
    private static void fails(Fake f,GatewayOnboarding.Code code)throws Exception {
        try {fetch(f);throw new AssertionError("expected rejection");}
        catch(GatewayOnboarding.Failure expected){check(expected.code==code,"safe failure "+code);}
        check(f.disconnected,"disconnect on failure");
    }
    private static void boundedTransport()throws Exception{
        Fake f=ok();
        check(fetch(f).remainingCalls==7,"status parsed");
        check(f.getRequestMethod().equals("GET"),"GET only");
        check(f.getRequestProperty("Authorization").equals("Bearer "+TOKEN),"same installation bearer");
        check(!f.getInstanceFollowRedirects(),"no redirects");
        check(!f.getUseCaches(),"no cached status");
        check(f.getRequestProperty("Cache-Control").equals("no-store"),"no-store");
        check(f.getRequestProperty("Accept-Encoding").equals("identity"),"no decompression");
        check(f.getConnectTimeout()>0&&f.getReadTimeout()>0,"finite socket timeouts");
        check(!f.getDoOutput(),"no request body");
        check(f.disconnected&&f.reads==1,"read once then disconnect");
        f=ok();f.code=401;fails(f,GatewayOnboarding.Code.REAUTHENTICATE);check(f.reads==0,"no error body");
        f=ok();f.code=429;fails(f,GatewayOnboarding.Code.UNAVAILABLE);check(f.reads==0,"no retry or error body");
        f=ok();f.code=302;fails(f,GatewayOnboarding.Code.INVALID_RESPONSE);check(f.reads==0,"redirect ignored");
        f=ok();f.actual=new URL("https://other.example/v1/session/status");fails(f,GatewayOnboarding.Code.INVALID_RESPONSE);check(f.reads==0,"other origin rejected");
        f=ok();f.actual=new URL(ORIGIN+"/elsewhere");fails(f,GatewayOnboarding.Code.INVALID_RESPONSE);
        f=ok();f.encoding="gzip";fails(f,GatewayOnboarding.Code.UNAVAILABLE);check(f.reads==0,"no compressed body");
        f=ok();f.type="text/html";fails(f,GatewayOnboarding.Code.UNAVAILABLE);check(f.reads==0,"JSON media type");
        f=ok();f.declared=4097;fails(f,GatewayOnboarding.Code.UNAVAILABLE);check(f.reads==0,"declared bounds");
        f=new Fake(new byte[4097]);fails(f,GatewayOnboarding.Code.UNAVAILABLE);check(f.reads==1,"stream bounds");
        f=ok();
        final Fake invalid=f;
        try(GatewayStatusClient.HttpTransport t=new GatewayStatusClient.HttpTransport(url->invalid)){
            try {GatewayOnboarding.fetchStatus(ORIGIN,session("shared-staging"),t);throw new AssertionError("invalid credential");}
            catch(GatewayOnboarding.Failure e){check(e.code==GatewayOnboarding.Code.INSTALLATION_REQUIRED,"shared token rejected locally");}
        }
        check(!f.disconnected&&f.reads==0,"no network for invalid credential");
    }
    private static Runnable await(BlockingQueue<Runnable> posted)throws Exception{
        Runnable task=posted.poll(3,TimeUnit.SECONDS);
        check(task!=null,"callback posted");return task;
    }
    private static void asynchronous()throws Exception{
        BlockingQueue<Runnable> posted=new LinkedBlockingQueue<>();
        AtomicInteger opened=new AtomicInteger(), replies=new AtomicInteger();
        AtomicReference<Fake> next=new AtomicReference<>(ok());
        AtomicReference<GatewayOnboarding.Code> error=new AtomicReference<>();
        GatewaySession live=session(TOKEN);
        try(GatewayStatusClient client=new GatewayStatusClient(posted::add,url->{opened.incrementAndGet();return next.get();},1200)){
            client.check(ORIGIN,live,(status,e)->{replies.incrementAndGet();error.set(e);check(status.remainingCalls==7,"status delivered on owner");});
            await(posted).run();check(opened.get()==1&&replies.get()==1,"one explicit exchange");
            next.set(ok());
            client.check(ORIGIN,live,(status,e)->replies.incrementAndGet());
            Runnable stale=await(posted);
            client.cancel();stale.run();check(replies.get()==1,"dismissed pending callback suppressed");
            next.set(ok());
            client.check(ORIGIN,live,(status,e)->replies.incrementAndGet());
            Runnable changed=await(posted);
            live.set(ORIGIN,"replacement");changed.run();check(replies.get()==1,"changed session suppressed");
            live.set(ORIGIN,TOKEN);
            Fake blocking=ok();blocking.waiting=new CountDownLatch(1);blocking.release=new CountDownLatch(1);next.set(blocking);
            client.check(ORIGIN,live,(status,e)->replies.incrementAndGet());
            check(blocking.waiting.await(2,TimeUnit.SECONDS),"mock connection started");
            client.cancel();check(blocking.release.await(2,TimeUnit.SECONDS)&&blocking.disconnected,"active connection cancelled");
            check(posted.poll(200,TimeUnit.MILLISECONDS)==null,"cancelled request never posts");
            Fake timeout=ok();timeout.waiting=new CountDownLatch(1);timeout.release=new CountDownLatch(1);next.set(timeout);
            client.check(ORIGIN,live,(status,e)->{replies.incrementAndGet();error.set(e);});
            await(posted).run();check(error.get()==GatewayOnboarding.Code.UNAVAILABLE,"total deadline generic");
            check(replies.get()==2,"single timeout callback");
            check(posted.poll(200,TimeUnit.MILLISECONDS)==null,"timeout never retries/posts twice");
            check(opened.get()==5,"only user-triggered exchanges");
            next.set(ok());live.set(ORIGIN,"shared");
            client.check(ORIGIN,live,(status,e)->error.set(e));
            await(posted).run();check(opened.get()==5&&error.get()==GatewayOnboarding.Code.INSTALLATION_REQUIRED,"shared credential local failure");
        }
    }
    public static void main(String[] args)throws Exception{
        boundedTransport();asynchronous();System.out.println("Gateway status client: "+checks+" checks passed");
    }
}
