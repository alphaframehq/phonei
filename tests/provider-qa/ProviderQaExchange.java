package com.phonei.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.*;
import okhttp3.Request;
import okio.Buffer;

/** ONLY for a disposable QA overlay APK; never part of production or normal dev builds. */
public final class ProviderQaExchange implements DevProviderClient.Exchange {
    private static volatile SSLSocketFactory trust;
    private static volatile int port;
    private static volatile String mode="normal";

    public static synchronized String configure(Context context,int localPort,String caPem)throws Exception {
        if(!"com.phonei.app.dev".equals(context.getPackageName())||
            (context.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0||
            localPort<1||localPort>65535||caPem.length()>65536)throw new IOException("Fixture requires development test APK");
        KeyStore store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null);
        store.setCertificateEntry("qa-fixture",CertificateFactory.getInstance("X.509").generateCertificate(
            new ByteArrayInputStream(caPem.getBytes(StandardCharsets.US_ASCII))));
        TrustManagerFactory manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(store);
        SSLContext tls=SSLContext.getInstance("TLS");tls.init(null,manager.getTrustManagers(),null);
        port=localPort;trust=tls.getSocketFactory();mode="normal";
        return "PHONEI_PROVIDER_QA_LOOPBACK_ONLY";
    }
    public static void selectMode(String next)throws IOException{
        if(trust==null||!Arrays.asList("normal","401","429","504","timeout","cancel").contains(next))throw new IOException("Invalid fixture mode");
        mode=next;
    }
    private static HttpsURLConnection local(String path)throws IOException{
        SSLSocketFactory factory=trust;
        if(factory==null||port==0||!path.startsWith("/")||path.startsWith("//"))throw new IOException("Fixture not configured");
        HttpsURLConnection c=(HttpsURLConnection)new URL("https://127.0.0.1:"+port+path).openConnection();
        c.setSSLSocketFactory(factory); // real TLS chain and IP SAN, no global trust override
        c.setConnectTimeout(1500);c.setReadTimeout(2000);c.setInstanceFollowRedirects(false);return c;
    }
    private static String read(InputStream in)throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] bytes=new byte[1024];int n;
        while((n=in.read(bytes))!=-1){if(out.size()+n>DevProviderClient.CATALOG_BYTES)throw new IOException("Fixture limit");out.write(bytes,0,n);}
        return out.toString("UTF-8");
    }
    public static void releaseCancelled()throws IOException {
        HttpsURLConnection c=local("/fixture/release");
        try{c.setRequestMethod("POST");c.setFixedLengthStreamingMode(0);c.setDoOutput(true);
            try(OutputStream out=c.getOutputStream()){}if(c.getResponseCode()!=200)throw new IOException("Fixture release failed");
        }finally{c.disconnect();}
    }
    public static String snapshot()throws IOException {
        HttpsURLConnection c=local("/fixture/status");
        try{if(c.getResponseCode()!=200)throw new IOException("Fixture status unavailable");
            try(InputStream in=c.getInputStream()){return read(in);}
        }finally{c.disconnect();}
    }
    @Override public DevProviderClient.Reply exchange(DevProviderClient.Spec spec,char[] key,AtomicBoolean stopped)throws IOException {
        Request request=DevProviderClient.prepare(spec,key);
        String host=request.url().host(),activeMode=mode;
        if(!Arrays.asList("openrouter.ai","generativelanguage.googleapis.com","api.example.net","api.openai.com").contains(host))throw new IOException("Unexpected fixture target");
        String path=request.url().encodedPath()+(request.url().encodedQuery()==null?"":"?"+request.url().encodedQuery());
        HttpsURLConnection c=local(path);
        try{
            c.setRequestMethod(request.method());c.setRequestProperty("X-QA-Provider-Origin",host);c.setRequestProperty("X-QA-Mode",activeMode);
            for(String name:request.headers().names())c.setRequestProperty(name,request.header(name));
            if("timeout".equals(activeMode))c.setReadTimeout(2000);
            if("cancel".equals(activeMode))c.setReadTimeout(12000);
            if(stopped.get())throw new IOException("Cancelled fixture");
            if(request.body()!=null){
                Buffer b=new Buffer();request.body().writeTo(b);byte[] bytes=b.readByteArray();
                c.setRequestProperty("Content-Type","application/json");c.setDoOutput(true);c.setFixedLengthStreamingMode(bytes.length);
                try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            }
            int code=c.getResponseCode();if(code!=200)return new DevProviderClient.Reply(code,"");
            try(InputStream in=c.getInputStream()){return new DevProviderClient.Reply(code,read(in));}
        }finally{c.disconnect();}
    }
}
