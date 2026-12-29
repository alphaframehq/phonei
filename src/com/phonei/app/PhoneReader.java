package com.phonei.app;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import java.io.*;
import java.util.concurrent.*;
import okhttp3.Call;
import okhttp3.Response;
import okhttp3.ResponseBody;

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
    private volatile Call active;
    private volatile Future<?> job;
    private volatile int generation;
    void read(String address,Reply callback){
        cancel();final int id=++generation;
        job=worker.submit(()->{
            ResearchPage result = null;
            Failure failure = null;
            Call call=null;
            try{
                call = ResearchTransport.newCall(address);
                active = call;
                if(id!=generation){call.cancel();throw new IOException();}
                try (Response http = call.execute()) {
                    int status = http.code();
                    if (status >= 300 && status < 400) throw new ReadFailure(Failure.REDIRECT);
                    if (status != 200) throw new IOException();
                    ResearchResponse response = ResearchResponse.inspect(http.headers().toMultimap());
                    ResponseBody payload = http.body();
                    if (payload == null) throw new IOException();
                    if (payload.contentLength() > MAX_BYTES) throw new ReadFailure(Failure.TOO_LARGE);
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    try (InputStream stream = payload.byteStream()) {
                        byte[] bytes = new byte[4096];
                        int count;
                        while ((count = stream.read(bytes)) != -1) {
                            if (Thread.currentThread().isInterrupted() || id != generation) throw new IOException();
                            if (buffer.size() + count > MAX_BYTES) throw new ReadFailure(Failure.TOO_LARGE);
                            buffer.write(bytes, 0, count);
                        }
                    }
                    String body = response.decode(buffer.toByteArray());
                    String title = "";
                    if (response.mediaType.equals("text/html")) {
                        body=ResearchPage.staticMarkup(body,true);
                        java.util.regex.Matcher titleMatch = TITLE.matcher(body);
                        if (titleMatch.find()) title = Html.fromHtml(titleMatch.group(1), Html.FROM_HTML_MODE_LEGACY).toString();
                        body=ResearchPage.staticMarkup(body,false);
                        body=Html.fromHtml(body,Html.FROM_HTML_MODE_LEGACY).toString();
                    }
                    body=body.replaceAll("[\\t\\x0B\\f\\r ]+"," ").replaceAll("\\n{3,}","\\n\\n").trim();
                    if(body.isEmpty())throw new IOException();
                    result = new ResearchPage(address, title, body);
                }
            } catch (ResearchResponse.UnsupportedFormat e) {
                failure = Failure.UNSUPPORTED_TYPE;
            } catch (ReadFailure e) {
                failure = e.reason;
            } catch (Exception e) {
                failure = Failure.UNAVAILABLE;
            } finally {
                if (active == call) active = null;
            }
            ResearchPage returned = result;
            Failure reason = failure;
            main.post(()->{if(id==generation)callback.done(returned,reason);});
        });
    }
    void cancel(){generation++;Call running=active;if(running!=null)running.cancel();Future<?> pending=job;if(pending!=null)pending.cancel(true);}
    public void close(){cancel();worker.shutdownNow();}
}
