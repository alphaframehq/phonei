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
    enum Failure { UNAVAILABLE, REDIRECT, UNSUPPORTED_TYPE, TOO_LARGE }
    interface Reply {void done(ResearchPage page, Failure failure);}
    private static final int MAX_BYTES = 524288;
    private static final java.util.regex.Pattern TITLE = java.util.regex.Pattern.compile(
        "(?is)<title\\b[^>]{0,300}>([^<]{0,1000})</title\\s*>");
    private static final class ReadFailure extends IOException {
        private static final long serialVersionUID = 1L;
        final Failure reason;
        ReadFailure(Failure reason){this.reason=reason;}
    }
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile HttpsURLConnection active;
    private volatile Future<?> job;
    private volatile int generation;
    void read(String address,Reply callback){
        cancel();final int id=++generation;
        job=worker.submit(()->{
            ResearchPage result = null;
            Failure failure = null;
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
                int status = conn.getResponseCode();
                if (status >= 300 && status < 400) throw new ReadFailure(Failure.REDIRECT);
                if (status != 200) throw new IOException();
                String type = conn.getContentType();
                String media = ResearchPage.mediaType(type);
                if (!media.equals("text/html") && !media.equals("text/plain"))
                    throw new ReadFailure(Failure.UNSUPPORTED_TYPE);
                if (conn.getContentLengthLong() > MAX_BYTES) throw new ReadFailure(Failure.TOO_LARGE);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                try (InputStream stream = conn.getInputStream()) {
                    byte[] bytes = new byte[4096];
                    int count;
                    while ((count = stream.read(bytes)) != -1) {
                        if (Thread.currentThread().isInterrupted() || id != generation) throw new IOException();
                        if (buffer.size() + count > MAX_BYTES) throw new ReadFailure(Failure.TOO_LARGE);
                        buffer.write(bytes, 0, count);
                    }
                }
                java.nio.charset.Charset charset=StandardCharsets.UTF_8;
                java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?i)charset\\s*=\\s*[\"']?([a-z0-9_-]+)").matcher(type);
                if(m.find())charset=java.nio.charset.Charset.forName(m.group(1));
                String body=new String(buffer.toByteArray(),charset);
                String title = "";
                if (media.equals("text/html")) {
                    java.util.regex.Matcher titleMatch = TITLE.matcher(body);
                    if (titleMatch.find()) title = Html.fromHtml(titleMatch.group(1), Html.FROM_HTML_MODE_LEGACY).toString();
                    body=body.replaceAll("(?is)<(script|style|head|noscript|template)\\b[^>]*>.*?</\\1\\s*>"," ");
                    body=Html.fromHtml(body,Html.FROM_HTML_MODE_LEGACY).toString();
                }
                body=body.replaceAll("[\\t\\x0B\\f\\r ]+"," ").replaceAll("\\n{3,}","\\n\\n").trim();
                if(body.isEmpty())throw new IOException();
                result = new ResearchPage(address, title, body);
            } catch (ReadFailure e) {
                failure = e.reason;
            } catch (Exception e) {
                failure = Failure.UNAVAILABLE;
            } finally {
                if (conn != null) conn.disconnect();
                if (active == conn) active = null;
            }
            ResearchPage returned = result;
            Failure reason = failure;
            main.post(()->{if(id==generation)callback.done(returned,reason);});
        });
    }
    void cancel(){generation++;if(active!=null)active.disconnect();if(job!=null)job.cancel(true);}
    public void close(){cancel();worker.shutdownNow();}
}
