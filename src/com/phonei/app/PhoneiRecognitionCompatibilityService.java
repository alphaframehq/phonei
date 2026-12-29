package com.phonei.app;

import android.content.Intent;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.os.RemoteException;

/** Disabled, nonexported legacy metadata component. Not a speech provider.
 * API31+ ignores recognitionService in voice-interaction metadata, older OSes never enable VIS.
 */
public final class PhoneiRecognitionCompatibilityService extends RecognitionService {
    @Override protected void onStartListening(Intent intent,Callback callback){
        try{callback.error(SpeechRecognizer.ERROR_CLIENT);}catch(RemoteException ignored){}
    }
    @Override protected void onStopListening(Callback callback){
        try{callback.error(SpeechRecognizer.ERROR_CLIENT);}catch(RemoteException ignored){}
    }
    @Override protected void onCancel(Callback callback){}
}
