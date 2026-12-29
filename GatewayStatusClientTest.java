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
    private static final String INVITE="pi1_abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ";
    private static final String ACTIVATED="ps1_abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ";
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
        int code=200, reads=0, writes=0;
        final ByteArrayOutputStream sent=new ByteArrayOutputStream();
        long declared=-1;
        String type="application/json; charset=utf-8", encoding;
        URL actual;
        volatile boolean disconnected;
        CountDownLatch waiting, release;
        Fake(byte[] bytes)throws Exception {this(bytes,"/v1/session/status");}
        Fake(byte[] bytes,String path)throws Exception {super(new URL(ORIGIN+path));this.bytes=bytes;}
        int declaredRequestLength(){return fixedContentLength;}
        @Override public OutputStream getOutputStream(){writes++;return sent;}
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
    private static Fake activationOk()throws Exception{
        return new Fake(("{\"access_token\":\""+ACTIVATED+"\",\"expires_at\":\"2030-01-01T00:00:00Z\"}")
                        .getBytes(StandardCharsets.UTF_8),"/v1/session/activate");
    }
    private static GatewayOnboarding.ActivationAttempt invitation()throws Exception{
        return GatewayOnboarding.prepareActivation(ORIGIN,INVITE,true);
    }
    private static void activationFailure(Fake f,GatewayOnboarding.Code expected)throws Exception{
        AtomicInteger exchanges=new AtomicInteger();
        try(GatewayOnboarding.ActivationAttempt attempt=invitation();
            GatewayStatusClient.HttpTransport transport=new GatewayStatusClient.HttpTransport(url->{exchanges.incrementAndGet();return f;})){
            try {attempt.execute(ORIGIN,transport);throw new AssertionError("activation accepted");}
            catch(GatewayOnboarding.Failure e){check(e.code==expected,"activation error "+expected);}
            try {attempt.execute(ORIGIN,transport);throw new AssertionError("activation replay");}
            catch(GatewayOnboarding.Failure e){check(e.code==GatewayOnboarding.Code.ALREADY_USED,"failed attempt consumed");}
        }
        check(exchanges.get()==1&&f.disconnected,"exactly one connection on failure");
    }
    private static void activationTransport()throws Exception{
        Fake f=activationOk();
        try(GatewayOnboarding.ActivationAttempt attempt=invitation();
            GatewayStatusClient.HttpTransport transport=new GatewayStatusClient.HttpTransport(url->f);
            GatewayOnboarding.ActivationCredential credential=attempt.execute(ORIGIN+":443/",transport)){
            check(credential.takeFor(ORIGIN).equals(ACTIVATED),"fresh credential returned once");
            try {credential.takeFor(ORIGIN);throw new AssertionError("credential reused");}
            catch(GatewayOnboarding.Failure e){check(e.code==GatewayOnboarding.Code.ALREADY_USED,"credential one-use");}
        }
        check(f.getRequestMethod().equals("POST")&&f.getDoOutput(),"one POST");
        check(f.getRequestProperty("Authorization")==null,"no previous bearer");
        check(f.getRequestProperty("Content-Type").equals("application/json"),"exact JSON media type");
        check(f.sent.toString("UTF-8").equals("{\"invitation\":\""+INVITE+"\"}"),"only invitation sent");
        check(f.declaredRequestLength()==f.sent.size(),"fixed length streaming");
        check(!f.getInstanceFollowRedirects()&&!f.getUseCaches(),"no redirect or cache");
        check(f.writes==1&&f.reads==1&&f.disconnected,"one exchange/disconnect");
        Fake denied=activationOk();denied.code=401;activationFailure(denied,GatewayOnboarding.Code.ACTIVATION_DENIED);check(denied.reads==0,"denied response body ignored");
        Fake disabled=activationOk();disabled.code=404;activationFailure(disabled,GatewayOnboarding.Code.DISABLED);check(disabled.reads==0,"disabled body ignored");
        Fake limited=activationOk();limited.code=429;activationFailure(limited,GatewayOnboarding.Code.LIMIT_REACHED);
        Fake redirect=activationOk();redirect.code=307;activationFailure(redirect,GatewayOnboarding.Code.INVALID_RESPONSE);check(redirect.reads==0,"redirect not followed");
        Fake wrong=activationOk();wrong.actual=new URL("https://other.example/v1/session/activate");activationFailure(wrong,GatewayOnboarding.Code.INVALID_RESPONSE);
        Fake large=new Fake(new byte[4097],"/v1/session/activate");activationFailure(large,GatewayOnboarding.Code.ACTIVATION_UNCERTAIN);
        try {GatewayOnboarding.prepareActivation(ORIGIN,INVITE,false);throw new AssertionError("unreviewed invitation");}
        catch(GatewayOnboarding.Failure e){check(e.code==GatewayOnboarding.Code.REVIEW_REQUIRED,"review required locally");}
    }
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
    private static void activationAsync()throws Exception{
        BlockingQueue<Runnable> posted=new LinkedBlockingQueue<>();
        AtomicInteger opened=new AtomicInteger(), replies=new AtomicInteger();
        AtomicReference<Fake> next=new AtomicReference<>(activationOk());
        AtomicReference<GatewayOnboarding.Code> error=new AtomicReference<>();
        AtomicReference<GatewayOnboarding.ActivationCredential> returned=new AtomicReference<>();
        GatewaySession live=session(TOKEN);
        try(GatewayStatusClient client=new GatewayStatusClient(posted::add,url->{opened.incrementAndGet();return next.get();},1200)){
            client.activate(ORIGIN,live,invitation(),(credential,e)->{
                replies.incrementAndGet();returned.set(credential);
                try{
                    check(credential.takeFor(ORIGIN).equals(ACTIVATED),"fresh credential claim on owner");
                    check(live.tokenFor(ORIGIN).equals(TOKEN),"no automatic installation");
                }catch(GatewayOnboarding.Failure failure){throw new AssertionError(failure);}
            });
            await(posted).run();
            check(opened.get()==1&&replies.get()==1,"one explicit activation");
            try{returned.get().takeFor(ORIGIN);throw new AssertionError("credential retained");}
            catch(GatewayOnboarding.Failure e){check(e.code==GatewayOnboarding.Code.ALREADY_USED,"credential closed after callback");}
            next.set(activationOk());
            client.activate(ORIGIN,live,invitation(),(credential,e)->replies.incrementAndGet());
            Runnable stale=await(posted);
            client.cancel();stale.run();check(replies.get()==1,"dismissed activation callback suppressed");
            next.set(activationOk());
            client.activate(ORIGIN,live,invitation(),(credential,e)->replies.incrementAndGet());
            Runnable changed=await(posted);
            live.set(ORIGIN,"replacement");changed.run();check(replies.get()==1,"changed session activation ignored");
            check(live.tokenFor(ORIGIN).equals("replacement"),"previous token retained");
            live.set(ORIGIN,TOKEN);
            Fake blocking=activationOk();blocking.waiting=new CountDownLatch(1);blocking.release=new CountDownLatch(1);next.set(blocking);
            client.activate(ORIGIN,live,invitation(),(credential,e)->replies.incrementAndGet());
            check(blocking.waiting.await(2,TimeUnit.SECONDS),"activation sent once");
            client.cancel();check(blocking.release.await(2,TimeUnit.SECONDS)&&blocking.disconnected,"dismiss activation disconnects");
            check(posted.poll(200,TimeUnit.MILLISECONDS)==null,"cancelled activation emits no result");
            Fake timeout=activationOk();timeout.waiting=new CountDownLatch(1);timeout.release=new CountDownLatch(1);next.set(timeout);
            client.activate(ORIGIN,live,invitation(),(credential,e)->{replies.incrementAndGet();error.set(e);check(credential==null,"no uncertain token");});
            await(posted).run();check(error.get()==GatewayOnboarding.Code.ACTIVATION_UNCERTAIN,"timeout is uncertain");
            check(replies.get()==2,"single activation timeout callback");
            check(posted.poll(200,TimeUnit.MILLISECONDS)==null,"no activation retry");
            check(opened.get()==5,"only explicit activation exchanges");
            check(live.tokenFor(ORIGIN).equals(TOKEN),"uncertainty retains existing token");
        }
    }
    public static void main(String[] args)throws Exception{
        boundedTransport();asynchronous();activationTransport();activationAsync();
        System.out.println("Gateway status and activation client: "+checks+" checks passed");
    }
}
