package com.phonei.app;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

/** One reviewed, non-streaming gateway attempt per owner. Cancel invalidates
 * that exact attempt synchronously; socket teardown never waits on the UI. */
final class CloudReplyTransport implements AutoCloseable {
    interface Reply { void done(String text,boolean ok,int httpStatus); }
    interface Connector { HttpsURLConnection open(URL url)throws IOException; }
    private static final String UNAVAILABLE="Cloud AI unavailable. Check the connection or use a local command.";
    private static ThreadFactory daemon(String name){return task->{Thread t=new Thread(task,name);t.setDaemon(true);return t;};}
    // At most four concurrent blocking platform disconnects across old owners.
    // If all are busy the I/O worker owns fallback teardown on its finite timeout.
    private static final ThreadPoolExecutor DISCONNECTS=new ThreadPoolExecutor(0,4,20,TimeUnit.SECONDS,
        new SynchronousQueue<>(),daemon("phonei-cloud-stop"));
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),daemon("phonei-cloud-reply"));
    private final Consumer<Runnable> poster;
    private final Connector connector;
    private Attempt pending;
    private boolean closed;

    CloudReplyTransport(Consumer<Runnable> poster){
        this(poster,url->(HttpsURLConnection)url.openConnection());
    }
    CloudReplyTransport(Consumer<Runnable> poster,Connector connector){
        this.poster=java.util.Objects.requireNonNull(poster);this.connector=java.util.Objects.requireNonNull(connector);
    }
    synchronized void ask(String base,String token,String operation,String prompt,String language,Reply callback){
        cancel();
        if(closed)return;
        Attempt next=new Attempt();
        pending=next;
        next.job=worker.submit(()->run(next,base,token,operation,prompt,language,callback));
    }
    private void run(Attempt attempt,String base,String token,String operation,String prompt,String language,Reply callback){
        String answer=UNAVAILABLE;boolean ok=false;int status=-1;
        try{
            attempt.check();
            String origin=GatewaySession.originOf(base);
            if(origin==null||!operation.matches("route|analyze|respond|localize"))throw new IOException("Invalid server");
            HttpsURLConnection c=connector.open(new URL(origin+"/v1/ai/"+operation));
            attempt.connection.set(c);
            attempt.check();
            c.setConnectTimeout(12000);
            c.setReadTimeout(25000);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json");
            if(!token.isEmpty())c.setRequestProperty("Authorization","Bearer "+token);
            String requestId=UUID.randomUUID().toString();
            byte[] payload=("{\"text\":"+DevProviderJson.quote(prompt)+",\"language\":"+DevProviderJson.quote(language)
                +",\"request_id\":"+DevProviderJson.quote(requestId)+"}").getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(payload.length);
            // Cancellation before opening the request body must not admit a send.
            // Opening an output stream may itself block; recheck before writing.
            // Once write starts, remote execution may be uncertain; never retry.
            attempt.check();
            try(OutputStream out=c.getOutputStream()){
                attempt.check();
                out.write(payload);
            }
            attempt.check();
            status=c.getResponseCode();
            attempt.check();
            if(status==200){
                String response=readLimited(c.getInputStream(),65536,attempt);
                Map<String,Object> parsed=DevProviderJson.object(DevProviderJson.parse(response));
                if(!requestId.equals(DevProviderJson.str(parsed.get("request_id"))))throw new IOException("Mismatched response");
                String value=DevProviderJson.str(parsed.get("text"));
                if(value.trim().isEmpty())throw new IOException("Empty response");
                answer=value;ok=true;
            }else if(status==401)answer="Installation token rejected. Check AI settings.";
            else if(status==429)answer="AI usage limit reached. Try again later.";
            else answer="Cloud AI unavailable (HTTP "+status+"). Local commands still work.";
        }catch(Exception failure){answer=UNAVAILABLE;ok=false;}
        finally{attempt.release();}
        final String value=answer;final boolean success=ok;final int code=status;
        if(!attempt.stopped.get())poster.accept(()->{
            // This callback must execute on the same serialized owner as
            // ask/cancel/close. A retired Activity has no valid pending attempt.
            synchronized(this){
                if(closed||pending!=attempt||attempt.stopped.get())return;
                pending=null;
            }
            callback.done(value,success,code);
        });
    }
    private static String readLimited(InputStream in,int max,Attempt attempt)throws IOException{
        try(InputStream source=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096];int n;
            while((n=source.read(buf))!=-1){
                attempt.check();
                if(n==0||n>max-out.size())throw new IOException("Invalid response length");
                out.write(buf,0,n);
            }
            attempt.check();
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    synchronized void cancel(){
        Attempt old=pending;pending=null;if(old==null)return;
        old.stopped.set(true);
        Future<?> job=old.job;
        if(job!=null){job.cancel(true);if(job instanceof Runnable)worker.remove((Runnable)job);}
        HttpsURLConnection c=old.connection.get();
        if(c!=null)try{
            DISCONNECTS.execute(()->{
                // A cancellation during platform connect must not transfer
                // final cleanup away from the worker: this early abort
                // may run before the platform actually opens its socket.
                if(old.connection.get()==c)disconnect(c);
            });
        }catch(RejectedExecutionException busy){/* I/O worker retains fallback cleanup. */}
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;cancel();worker.shutdownNow();
    }
    private static void disconnect(HttpsURLConnection c){
        try{c.disconnect();}catch(RuntimeException ignored){}
    }
    private static final class Attempt {
        final AtomicBoolean stopped=new AtomicBoolean();
        final AtomicReference<HttpsURLConnection> connection=new AtomicReference<>();
        Future<?> job;
        void check()throws IOException{if(stopped.get())throw new IOException("Cancelled");}
        void release(){HttpsURLConnection c=connection.getAndSet(null);if(c!=null)disconnect(c);}
    }
}
