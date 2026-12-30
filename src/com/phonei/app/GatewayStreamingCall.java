package com.phonei.app;

import java.io.IOException;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;

/** One-use HTTPS transport for a separately reviewed and enabled gateway stream. */
final class GatewayStreamingCall implements ConversationReplyUi.Source {
    static final String PATH="/v1/ai/respond/stream";
    private static final int MAX_REQUEST_BYTES=16384, MAX_BEARER_CHARS=2048;
    private static final ThreadPoolExecutor REQUESTS=executor("phonei-stream",new SynchronousQueue<>());
    private static final ThreadPoolExecutor DISCONNECTS=executor("phonei-stream-stop",new SynchronousQueue<>());
    private static final ScheduledThreadPoolExecutor DEADLINES=new ScheduledThreadPoolExecutor(1,threads("phonei-stream-deadline"));
    static {DEADLINES.setRemoveOnCancelPolicy(true);}

    interface Connector { HttpsURLConnection open(URL url)throws IOException; }
    private final String origin,language,prompt;
    private volatile String bearer;
    private volatile boolean authenticationRejected;
    boolean authenticationRejected(){return authenticationRejected;}
    private final Connector connector;
    private final GatewayNdjsonIngress.Capacity control=new GatewayNdjsonIngress.Capacity();
    private final AtomicReference<HttpsURLConnection> connection=new AtomicReference<>();
    private final AtomicBoolean used=new AtomicBoolean(),stopRequested=new AtomicBoolean();
    private volatile Future<?> job;
    private volatile ScheduledFuture<?> deadline;

    GatewayStreamingCall(String origin,String bearer,String prompt,String language){
        this(origin,bearer,prompt,language,url->(HttpsURLConnection)url.openConnection());
    }

    GatewayStreamingCall(String origin,String bearer,String prompt,String language,Connector connector){
        this.origin=GatewaySession.originOf(origin);
        if(this.origin==null||!validBearer(bearer)||prompt==null||prompt.trim().isEmpty()
                ||prompt.length()>MAX_REQUEST_BYTES||language==null||language.length()>64||language.isEmpty())
            throw new IllegalArgumentException("Invalid reviewed stream request");
        this.bearer=bearer;this.prompt=prompt;this.language=language;
        this.connector=Objects.requireNonNull(connector);
    }

    @Override public void start(ConversationChunkQueue q,ConversationChunkQueue.Ticket ticket,Runnable signal){
        if(!used.compareAndSet(false,true)||control.cancelled())throw new IllegalStateException("Stream is one-use");
        String token=bearer;bearer="";
        byte[] body=body(ticket,language,prompt);
        if(body.length>MAX_REQUEST_BYTES)throw new IllegalArgumentException("Reviewed stream request too large");
        deadline=DEADLINES.schedule(()->{
            if(!control.cancelled())fail(q,ticket,signal,ConversationChunkQueue.Failure.TIMEOUT);
            cancel();
        },60,TimeUnit.SECONDS);
        try {job=REQUESTS.submit(()->read(q,ticket,signal,token,body));}
        catch(RuntimeException rejected){deadline.cancel(false);throw rejected;}
    }

    private void read(ConversationChunkQueue q,ConversationChunkQueue.Ticket ticket,Runnable signal,
                      String token,byte[] body){
        try {
            if(control.cancelled()||!q.current(ticket))return;
            HttpsURLConnection c=connector.open(new URL(origin+PATH));
            connection.set(c);
            if(control.cancelled()||!q.current(ticket))return;
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(12000);
            c.setReadTimeout(28000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            c.setRequestProperty("Accept","application/x-ndjson");
            c.setRequestProperty("Accept-Encoding","identity");
            c.setRequestProperty("Cache-Control","no-store");
            c.setRequestProperty("Connection","close");
            c.setRequestProperty("Authorization","Bearer "+token);
            c.setFixedLengthStreamingMode(body.length);
            if(control.cancelled()||!q.current(ticket))return;
            try(OutputStream out=c.getOutputStream()){
                // Opening the platform stream may block and outlive Stop or
                // Activity teardown. Recheck before the first body write.
                if(control.cancelled()||!q.current(ticket))return;
                out.write(body);
            }
            if(control.cancelled()||!q.current(ticket))return;
            int status=c.getResponseCode();
            if(status!=200){
                authenticationRejected=status==401;
                fail(q,ticket,signal,status==429?ConversationChunkQueue.Failure.RATE_LIMIT:ConversationChunkQueue.Failure.UNAVAILABLE);
                return;
            }
            final int declared;
            try{declared=validateResponse(c);}
            catch(InvalidHeaders invalid){fail(q,ticket,signal,ConversationChunkQueue.Failure.INVALID);return;}
            if(control.cancelled()||!q.current(ticket))return;
            InputStream entity=c.getInputStream();
            GatewayNdjsonIngress.transfer(declared<0?entity:new LengthChecked(entity,declared),q,ticket,control,signal);
        }catch(SocketTimeoutException timeout){
            if(!control.cancelled())fail(q,ticket,signal,ConversationChunkQueue.Failure.TIMEOUT);
        }catch(IOException|RuntimeException bad){
            if(!control.cancelled())fail(q,ticket,signal,ConversationChunkQueue.Failure.UNAVAILABLE);
        }finally{
            ScheduledFuture<?> time=deadline;
            if(time!=null)time.cancel(false);
            HttpsURLConnection old=connection.getAndSet(null);
            if(old!=null)disconnect(old);
        }
    }


    private static final class InvalidHeaders extends Exception {}
    private static int validateResponse(HttpsURLConnection c)throws InvalidHeaders{
        String type=oneHeader(c,"Content-Type");
        String encoding=oneHeader(c,"Content-Encoding");
        String cache=oneHeader(c,"Cache-Control");
        String length=oneHeader(c,"Content-Length");
        String transfer=oneHeader(c,"Transfer-Encoding");
        if(type==null||cache==null||type.length()>128||cache.length()>256
            ||(encoding!=null&&!"identity".equalsIgnoreCase(encoding.trim()))
            ||(transfer!=null&&(!"chunked".equalsIgnoreCase(transfer.trim())||length!=null)))throw new InvalidHeaders();
        String[] pieces=type.toLowerCase(Locale.ROOT).split(";",-1);
        if(pieces.length!=2||!pieces[0].trim().equals("application/x-ndjson")
            ||!pieces[1].trim().matches("charset\\s*=\\s*(utf-8|\"utf-8\")"))throw new InvalidHeaders();
        boolean noStore=false;
        for(String directive:cache.split(","))noStore|="no-store".equalsIgnoreCase(directive.trim());
        if(!noStore)throw new InvalidHeaders();
        if(length==null)return -1;
        if(!length.matches("[1-9][0-9]{0,5}"))throw new InvalidHeaders();
        int declared=Integer.parseInt(length);
        if(declared>NdjsonStreamBridge.MAX_WIRE_BYTES)throw new InvalidHeaders();
        return declared;
    }
    private static String oneHeader(HttpsURLConnection c,String name)throws InvalidHeaders{
        String seen=null;
        for(Map.Entry<String,List<String>> entry:c.getHeaderFields().entrySet()){
            if(entry.getKey()==null||!entry.getKey().equalsIgnoreCase(name))continue;
            List<String> values=entry.getValue();
            if(seen!=null||values==null||values.size()!=1||values.get(0)==null||values.get(0).isEmpty())
                throw new InvalidHeaders();
            seen=values.get(0);
        }
        return seen;
    }
    /** Some HTTP stacks expose a short fixed-length entity as EOF instead of
     * throwing. That must not certify a previously parsed done frame. */
    private static final class LengthChecked extends FilterInputStream {
        private int left;
        LengthChecked(InputStream in,int declared){super(in);left=declared;}
        @Override public int read()throws IOException{
            int b=in.read();count(b<0?b:1);return b;
        }
        @Override public int read(byte[] b,int offset,int count)throws IOException{
            int got=in.read(b,offset,count);count(got);return got;
        }
        private void count(int got)throws IOException{
            if(got<0){if(left!=0)throw new IOException("Truncated response entity");}
            else if(got>left)throw new IOException("Invalid response entity length");
            else left-=got;
        }
    }
    private static void fail(ConversationChunkQueue queue,ConversationChunkQueue.Ticket ticket,Runnable signal,
                             ConversationChunkQueue.Failure reason){
        if(queue.fail(ticket,reason)==ConversationChunkQueue.Result.ACCEPTED)signal.run();
    }
    @Override public void capacityAvailable(){control.available();}
    @Override public void cancel(){
        if(!stopRequested.compareAndSet(false,true))return;
        bearer="";
        control.cancel();
        ScheduledFuture<?> alarm=deadline;
        if(alarm!=null)alarm.cancel(false);
        Future<?> running=job;
        if(running!=null)running.cancel(true);
        HttpsURLConnection old=connection.get();
        if(old!=null){
            // Keep the worker's final cleanup reference. An early
            // disconnect can run before a blocked platform connect completes.
            try{DISCONNECTS.execute(()->{if(connection.get()==old)disconnect(old);});}
            catch(RejectedExecutionException busy){/* Network worker retains the cleanup fallback. */}
        }
    }

    private static void disconnect(HttpsURLConnection c){
        try{c.disconnect();}catch(RuntimeException ignored){/* No external error details. */}
    }
    private static boolean validBearer(String token){
        if(token==null||token.isEmpty()||token.length()>MAX_BEARER_CHARS)return false;
        // Visible ASCII without field separators or any whitespace/control byte.
        return token.matches("[A-Za-z0-9._~+/=-]+");
    }
    private static byte[] body(ConversationChunkQueue.Ticket t,String language,String prompt){
        return ("{\"text\":"+jsonText(prompt)+",\"language\":"+jsonText(language)+",\"request_id\":\""+t.requestId+"\"}")
            .getBytes(StandardCharsets.UTF_8);
    }
    private static String jsonText(String text){
        StringBuilder out=new StringBuilder(text.length()+2).append('"');
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(Character.isHighSurrogate(c)){
                if(i+1==text.length()||!Character.isLowSurrogate(text.charAt(i+1)))
                    throw new IllegalArgumentException("Malformed reviewed text");
                out.append(c).append(text.charAt(++i));continue;
            }
            if(Character.isLowSurrogate(c))throw new IllegalArgumentException("Malformed reviewed text");
            switch(c){
                case '"':out.append("\\\"");break;
                case '\\':out.append("\\\\");break;
                default:if(c<0x20){
                    out.append("\\u00");
                    out.append(Character.forDigit((c>>4)&15,16)).append(Character.forDigit(c&15,16));
                }else out.append(c);
            }
        }
        return out.append('"').toString();
    }
    private static ThreadPoolExecutor executor(String name,BlockingQueue<Runnable> pending){
        return new ThreadPoolExecutor(0,4,20,TimeUnit.SECONDS,pending,threads(name));
    }
    private static ThreadFactory threads(String name){
        return task->{Thread t=new Thread(task,name);t.setDaemon(true);return t;};
    }
}
