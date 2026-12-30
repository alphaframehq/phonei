package com.phonei.app;

import android.os.Handler;
import android.os.Looper;

/** Activity-owned complete-reply adapter; all I/O and cancellation live in the
 * pure lifecycle-aware transport, while results enter the serialized UI owner. */
final class CloudClient implements AutoCloseable {
    interface Reply { void done(String text,boolean ok,int httpStatus); }
    private final Handler main=new Handler(Looper.getMainLooper());
    private final CloudReplyTransport transport=new CloudReplyTransport(run->main.post(run));
    static boolean validEndpoint(String base){return GatewaySession.originOf(base)!=null;}
    void ask(String base,String token,String operation,String prompt,String language,Reply callback){
        transport.ask(base,token,operation,prompt,language,callback::done);
    }
    void cancel(){transport.cancel();}
    @Override public void close(){transport.close();}
}
