package com.phonei.app;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.net.ssl.*;
import okhttp3.Request;
import okio.Buffer;

/** Production provider specs, parser and session runner over explicit synthetic TLS Exchange.
 * The production DNS/socket policy remains unmodified and is independently fail-closed.
 */
public final class DevProviderTlsFixtureTest {
    private static final char[] KEY="synthetic-provider-contract-key".toCharArray();
    private static int checks,port;
    private static SSLSocketFactory trust;
    private static void yes(boolean value){checks++;if(!value)throw new AssertionError("Fixture check "+checks);}
    private static final class Result {
        final CountDownLatch done=new CountDownLatch(1);
        volatile DevProviderClient.Page page;volatile String answer,error;
        void set(DevProviderClient.Page p,String a,String e){page=p;answer=a;error=e;done.countDown();}
        void await()throws Exception{yes(done.await(4,TimeUnit.SECONDS));}
    }
    private static String body(InputStream in)throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] bytes=new byte[1024];int n;
        while((n=in.read(bytes))!=-1){if(out.size()+n>DevProviderClient.CATALOG_BYTES)throw new IOException("Fixture limit");out.write(bytes,0,n);}
        return out.toString("UTF-8");
    }
    private static HttpsURLConnection connection(String path)throws IOException{
        HttpsURLConnection c=(HttpsURLConnection)new URL("https://127.0.0.1:"+port+path).openConnection();
        c.setSSLSocketFactory(trust); // Certificate + IP SAN still verified normally.
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(1500);c.setReadTimeout(2000);
        return c;
    }
    private static DevProviderClient.Exchange exchange(String mode){
        return (spec,key,stopped)->{
            // Exactly the production reviewed spec -> Request preparation. The only
            // rewrite is this explicit fixture transport, never the app Network path.
            Request request=DevProviderClient.prepare(spec,key);
            if(!Arrays.asList("openrouter.ai","generativelanguage.googleapis.com","api.example.net","api.openai.com").contains(request.url().host()))throw new IOException("Unexpected fixture origin");
            String path=request.url().encodedPath()+(request.url().encodedQuery()==null?"":"?"+request.url().encodedQuery());
            HttpsURLConnection c=connection(path);
            c.setRequestMethod(request.method());c.setRequestProperty("X-QA-Provider-Origin",request.url().host());c.setRequestProperty("X-QA-Mode",mode);
            for(String name:request.headers().names())c.setRequestProperty(name,request.header(name));
            if("timeout".equals(mode))c.setReadTimeout(2000);
            if("cancel".equals(mode))c.setReadTimeout(12000);
            try{
                if(stopped.get())throw new IOException("Cancelled fixture");
                if(request.body()!=null){
                    Buffer buffer=new Buffer();request.body().writeTo(buffer);byte[] bytes=buffer.readByteArray();
                    c.setRequestProperty("Content-Type","application/json");c.setDoOutput(true);c.setFixedLengthStreamingMode(bytes.length);
                    try(OutputStream out=c.getOutputStream()){out.write(bytes);}
                }
                int status=c.getResponseCode();
                if(status!=200)return new DevProviderClient.Reply(status,"");
                try(InputStream in=c.getInputStream()){return new DevProviderClient.Reply(status,body(in));}
            }finally{c.disconnect();}
        };
    }
    private static void releaseCancelled()throws Exception{
        HttpsURLConnection c=connection("/fixture/release");
        try{c.setRequestMethod("POST");c.setFixedLengthStreamingMode(0);c.setDoOutput(true);
            try(OutputStream out=c.getOutputStream()){}yes(c.getResponseCode()==200);
        }finally{c.disconnect();}
    }
    private static String status()throws Exception{
        HttpsURLConnection c=connection("/fixture/status");
        try(InputStream in=c.getInputStream()){return body(in);}finally{c.disconnect();}
    }
    private static int count(String key)throws Exception{
        String s=status();String mark="\""+key+"\": ";int i=s.indexOf(mark);
        if(i<0)throw new AssertionError("Missing fixture status");
        int start=i+mark.length(),end=start;while(end<s.length()&&Character.isDigit(s.charAt(end)))end++;
        return Integer.parseInt(s.substring(start,end));
    }
    private static DevProviderClient.Page fetch(DevProviderClient.Target t,String cursor)throws Exception{
        Result result=new Result();
        try(DevProviderSession.Runner runner=new DevProviderSession.Runner(Runnable::run,()->exchange("normal"))){
            runner.start(DevProviderClient.list(t,cursor),cursor,KEY,result::set);result.await();
            yes(result.error==null&&result.page!=null&&result.answer==null);return result.page;
        }
    }
    private static void reviewed(DevProviderClient.Target target,String selected)throws Exception{
        try(DevProviderSession s=new DevProviderSession(Runnable::run,()->exchange("normal"))){
            int start=count("calls");
            yes(s.enable(target,"old-model",KEY));
            DevProviderSession.Review old=s.review();yes(s.enable(target,selected,KEY));
            yes(!s.stillCurrent(old));yes(!s.send(old,"Explain clouds","respond",(p,a,e)->{}));
            yes(!s.send(null,"Explain clouds","respond",(p,a,e)->{}));
            yes(count("calls")==start); // configure/model choice alone never sends
            Result r=new Result();yes(s.send(s.review(),"Explain clouds","respond",r::set));r.await();
            yes("OK".equals(r.answer)&&r.error==null&&count("calls")==start+1);
        }
    }
    public static void main(String[] args)throws Exception{
        port=Integer.parseInt(args[0]);yes(port>0&&port<=65535);
        KeyStore ks=KeyStore.getInstance(KeyStore.getDefaultType());ks.load(null,null);
        try(InputStream ca=new FileInputStream(args[1])){ks.setCertificateEntry("fixture",CertificateFactory.getInstance("X.509").generateCertificate(ca));}
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(ks);
        SSLContext tls=SSLContext.getInstance("TLS");tls.init(null,tm.getTrustManagers(),null);trust=tls.getSocketFactory();
        DevProviderClient.Target router=DevProviderClient.Target.of(DevProviderClient.Provider.OPENROUTER,null),
            gemini=DevProviderClient.Target.of(DevProviderClient.Provider.GEMINI,null),
            custom=DevProviderClient.Target.of(DevProviderClient.Provider.COMPATIBLE,"https://api.example.net/openai/v1"),
            official=DevProviderClient.Target.of(DevProviderClient.Provider.COMPATIBLE,"https://api.openai.com/v1");
        DevProviderClient.Page page=fetch(router,null);
        yes(page.models.size()==98&&"100".equals(page.next)&&page.state==DevProviderClient.PageState.NEXT_AVAILABLE);
        page=fetch(router,page.next);yes(page.models.size()==1&&"vendor/second".equals(page.models.get(0).id)&&page.state==DevProviderClient.PageState.COMPLETE);reviewed(router,page.models.get(0).id);
        page=fetch(gemini,null);yes(page.models.size()==1&&"next-token".equals(page.next)&&"gemini-first".equals(page.models.get(0).id));
        page=fetch(gemini,page.next);yes("gemini-second".equals(page.models.get(0).id)&&page.state==DevProviderClient.PageState.COMPLETE);reviewed(gemini,page.models.get(0).id);
        page=fetch(custom,null);yes(page.models.size()==2&&page.state==DevProviderClient.PageState.UNKNOWN&&page.evidence==DevProviderClient.DiscoveryEvidence.CATALOG_ONLY);reviewed(custom,page.models.get(1).id);
        page=fetch(official,null);yes(page.models.size()==1&&page.evidence==DevProviderClient.DiscoveryEvidence.AUTHENTICATED_CATALOG);reviewed(official,page.models.get(0).id);
        for(String mode:new String[]{"401","429","504","timeout"}){
            int count=count("calls");Result r=new Result();
            try(DevProviderSession s=new DevProviderSession(Runnable::run,()->exchange(mode))){
                yes(s.enable(custom,"custom-second",KEY));yes(s.send(s.review(),"Explain clouds","respond",r::set));r.await();
                yes(r.answer==null&&r.error!=null&&!r.error.contains("synthetic-private-error")&&!r.error.contains(new String(KEY)));
                yes(r.error.contains("timeout".equals(mode)?"uncertain":mode)&&count("calls")==count+1);
            }
        }
        AtomicInteger callbacks=new AtomicInteger();int before=count("calls");
        AtomicReference<String> mode=new AtomicReference<>("cancel");
        try(DevProviderSession s=new DevProviderSession(Runnable::run,()->exchange(mode.get()))){
            yes(s.enable(custom,"custom-second",KEY));yes(s.send(s.review(),"Explain clouds","respond",(p,a,e)->callbacks.incrementAndGet()));
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(count("cancelMode")<1&&System.nanoTime()<until)Thread.sleep(20);
            yes(count("cancelMode")==1);
            s.cancel();releaseCancelled();
            long releasedUntil=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
            while(count("cancelReplyAttempted")<1&&System.nanoTime()<releasedUntil)Thread.sleep(20);
            yes(count("cancelReplyAttempted")==1&&callbacks.get()==0);mode.set("normal");
            Result fresh=new Result();yes(s.send(s.review(),"Explain rainbows","respond",fresh::set));fresh.await();
            yes(callbacks.get()==0&&"OK".equals(fresh.answer)&&count("calls")==before+2);
        }
        yes(count("rejected")==0&&count("lists")==6&&count("generations")==10);
        // The actual production DNS policy remains intact, never resolving the fixture.
        DevProviderClient.Network actual=new DevProviderClient.Network(name->Collections.singletonList(InetAddress.getByAddress(new byte[]{127,0,0,1})),null);
        int prior=count("calls");try{actual.exchange(DevProviderClient.list(custom,null),KEY,new AtomicBoolean());throw new AssertionError("Local target not blocked");}
        catch(IOException expected){yes(count("calls")==prior);}
        System.out.println("PHONEI_DEV_PROVIDER_TLS_FIXTURE "+checks+" checks PASS; real loopback TLS, explicit test Exchange; no commercial provider traffic.");
    }
}
