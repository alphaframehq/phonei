package com.phonei.app;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.SpeechRecognizer;

/** Explicit capability inquiry only; never calls startListening or triggerModelDownload. */
final class SpeechCapabilityProbe {
    interface Reply{void done(OfflineSpeechCapabilities capabilities);}
    private final SpeechCapabilityQuery query=new SpeechCapabilityQuery();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;

    void start(Context context,Intent request,boolean localService,Reply reply){
        cancel();
        final long token=query.begin();
        final int api=Build.VERSION.SDK_INT;
        final OfflineSpeechCapabilities unknown=OfflineSpeechCapabilities.unknown(api,localService);
        if(!localService||api<33){finish(token,unknown,reply);return;}
        try{
            recognizer=SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            handler.postDelayed(()->finish(token,unknown,reply),10000);
            recognizer.checkRecognitionSupport(request,context.getMainExecutor(),new RecognitionSupportCallback(){
                @Override public void onSupportResult(RecognitionSupport support){
                    if(!query.current(token))return;
                    OfflineSpeechCapabilities result=unknown;
                    if(support!=null)try{
                        result=OfflineSpeechCapabilities.reported(api,localService,support.getInstalledOnDeviceLanguages(),
                            support.getPendingOnDeviceLanguages(),support.getSupportedOnDeviceLanguages(),support.getOnlineLanguages());
                    }catch(RuntimeException ignored){}
                    finish(token,result,reply);
                }
                @Override public void onError(int error){finish(token,unknown,reply);}
            });
        }catch(RuntimeException ignored){finish(token,unknown,reply);}
    }

    private void finish(long token,OfflineSpeechCapabilities capabilities,Reply reply){
        if(!query.complete(token))return;
        release();reply.done(capabilities);
    }
    void cancel(){query.cancel();release();}
    private void release(){
        handler.removeCallbacksAndMessages(null);
        SpeechRecognizer old=recognizer;recognizer=null;
        if(old!=null)try{old.destroy();}catch(RuntimeException ignored){}
    }
}
