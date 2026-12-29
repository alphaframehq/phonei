package com.phonei.app;

import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

final class CloudClient implements AutoCloseable {
    interface Reply { void done(String text, boolean ok); }
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile HttpsURLConnection active;
    private volatile Future<?> job;
    private volatile int generation;

    static boolean validEndpoint(String base){
        try{
            URI u=new URI(base);
            return "https".equalsIgnoreCase(u.getScheme()) && u.getHost()!=null &&
                u.getUserInfo()==null && u.getFragment()==null && u.getQuery()==null &&
                (u.getPath().isEmpty()||u.getPath().equals("/"));
        }catch(Exception e){return false;}
    }
    void ask(String base,String token,String operation,String prompt,String language,Reply callback){
        cancel();
        final int id=++generation;
        job=worker.submit(()->{
            HttpsURLConnection connection=null;
            String result; boolean ok=false;
            try{
                if(!validEndpoint(base))throw new IOException("Invalid server");
                if(!operation.matches("route|analyze|respond|localize"))throw new IOException("Invalid operation");
                URL url=new URL(base.replaceFirst("/$","")+"/v1/ai/"+operation);
                connection=(HttpsURLConnection)url.openConnection();
                active=connection;
                if(id!=generation)throw new IOException("Cancelled");
                connection.setConnectTimeout(12000);
                connection.setReadTimeout(25000);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type","application/json");
                if(!token.isEmpty())connection.setRequestProperty("Authorization","Bearer "+token);
                String requestId=java.util.UUID.randomUUID().toString();
                JSONObject body=new JSONObject().put("text",prompt).put("language",language)
                    .put("request_id",requestId);
                byte[] payload=body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(payload.length);
                try(OutputStream out=connection.getOutputStream()){out.write(payload);}
                int status=connection.getResponseCode();
                if(status==200){
                    String response=readLimited(connection.getInputStream(),65536);
                    JSONObject object=new JSONObject(response);
                    if(!requestId.equals(object.optString("request_id")))throw new IOException("Mismatched response");
                    result=object.optString("text","");
                    if(result.trim().isEmpty())throw new IOException("Empty response");
                    ok=true;
                }else if(status==401) result="Server access was rejected. Check your development connection.";
                else if(status==429) result="AI usage limit reached. Try again later.";
                else result="Cloud AI unavailable (HTTP "+status+"). Local commands still work.";
            }catch(Exception e){result="Cloud AI unavailable. Check the connection or use a local command.";}
            finally{
                if(connection!=null)connection.disconnect();
                if(active==connection)active=null;
            }
            final String value=result; final boolean success=ok;
            main.post(()->{if(id==generation)callback.done(value,success);});
        });
    }
    private static String readLimited(InputStream in,int max)throws IOException{
        try(InputStream source=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096]; int n;
            while((n=source.read(buf))!=-1){if(out.size()+n>max)throw new IOException("Response too large");out.write(buf,0,n);}
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    void cancel(){
        generation++;
        HttpsURLConnection c=active;
        if(c!=null)c.disconnect();
        Future<?> f=job;
        if(f!=null)f.cancel(true);
    }
    public void close(){cancel();worker.shutdownNow();}
}
