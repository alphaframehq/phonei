package com.phonei.app;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

/** One explicitly approved public HTTPS document, fetched from the phone.
 * No scripts, login, cookies, redirects, embedded resources, or device automation. */
final class PhoneReader implements AutoCloseable {
    interface Reply {void done(String text,boolean ok);}
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile HttpsURLConnection active;
    private volatile Future<?> job;
    private volatile int generation;
    void read(String address,Reply callback){
        cancel();final int id=++generation;
        job=worker.submit(()->{
            String result;boolean ok=false;
            HttpsURLConnection conn=null;
            try{
                if(!Command.safeWebUrl(address))throw new IOException();
                URL url=new URL(address);
                // Only normal publicly resolved hostnames; never send credentials or local-network requests.
                if(!url.getHost().contains(".")||url.getHost().matches("[0-9.]+"))throw new IOException();
                for(InetAddress ip:InetAddress.getAllByName(url.getHost())){
                    byte[] raw=ip.getAddress();int a=raw[0]&255,b=raw[1]&255;
                    if(ip.isAnyLocalAddress()||ip.isLoopbackAddress()||ip.isLinkLocalAddress()||ip.isSiteLocalAddress()||ip.isMulticastAddress()
                       ||raw.length==16&&(a&254)==252||raw.length==4&&(a==0||a==100&&(b&192)==64||a==169&&b==254||a>=224))throw new IOException();
                }
                conn=(HttpsURLConnection)url.openConnection(Proxy.NO_PROXY);active=conn;
                if(id!=generation)throw new IOException();
                conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(10000);conn.setReadTimeout(12000);
                conn.setUseCaches(false);conn.setRequestProperty("Accept","text/html,text/plain;q=0.9");conn.setRequestProperty("Accept-Encoding","identity");
                if(conn.getResponseCode()!=200)throw new IOException();
                String type=conn.getContentType();
                if(type==null||!(type.toLowerCase(java.util.Locale.ROOT).startsWith("text/html")||type.toLowerCase(java.util.Locale.ROOT).startsWith("text/plain")))throw new IOException();
                ByteArrayOutputStream buffer=new ByteArrayOutputStream();
                try(InputStream is=conn.getInputStream()){byte[] b=new byte[4096];int n;while((n=is.read(b))!=-1){
                    if(Thread.currentThread().isInterrupted()||id!=generation||buffer.size()+n>524288)throw new IOException();
                    buffer.write(b,0,n);
                }}
                java.nio.charset.Charset charset=StandardCharsets.UTF_8;
                java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?i)charset\\s*=\\s*[\"']?([a-z0-9_-]+)").matcher(type);
                if(m.find())charset=java.nio.charset.Charset.forName(m.group(1));
                String body=new String(buffer.toByteArray(),charset);
                if(type.toLowerCase(java.util.Locale.ROOT).startsWith("text/html")){
                    body=body.replaceAll("(?is)<(script|style|head|noscript|template)\\b[^>]*>.*?</\\1\\s*>"," ");
                    body=Html.fromHtml(body,Html.FROM_HTML_MODE_LEGACY).toString();
                }
                body=body.replaceAll("[\\t\\x0B\\f\\r ]+"," ").replaceAll("\\n{3,}","\\n\\n").trim();
                if(body.isEmpty())throw new IOException();
                result=body.substring(0,Math.min(12000,body.length()));ok=true;
            }catch(Exception e){result="";}finally{if(conn!=null)conn.disconnect();if(active==conn)active=null;}
            final String value=result;final boolean success=ok;main.post(()->{if(id==generation)callback.done(value,success);});
        });
    }
    void cancel(){generation++;if(active!=null)active.disconnect();if(job!=null)job.cancel(true);}
    public void close(){cancel();worker.shutdownNow();}
}
