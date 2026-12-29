package com.phonei.app;

import android.app.KeyguardManager;
import android.content.*;
import android.os.*;
import android.service.voice.*;
import android.speech.SpeechRecognizer;
import java.lang.ref.WeakReference;

/** System-selected public voice interactor. No capture or work is done in this service. */
public final class PhoneiVoiceService extends VoiceInteractionService {
    static final String OPT_IN="wakeSessionOptIn";
    static final AssistantSessionGate GATE=new AssistantSessionGate();
    private static PhoneiVoiceService ready;
    private static WeakReference<MainActivity> activity=new WeakReference<>(null);

    static void attachActivity(MainActivity owner){activity=new WeakReference<>(owner);}
    static boolean activityMicBusy(){
        MainActivity owner=activity.get();
        return owner!=null&&(owner.speech!=null||owner.speechSession.handoffPending()
            ||owner.capturingWake||owner.personalWake.busy()||owner.assistantOutputBlocked());
    }
    static boolean selected(Context context){
        if(Build.VERSION.SDK_INT<31)return false;
        try{return VoiceInteractionService.isActiveService(context,new ComponentName(context,PhoneiVoiceService.class));}
        catch(RuntimeException unsupported){return false;}
    }
    static boolean unlocked(Context context){
        KeyguardManager km=context.getSystemService(KeyguardManager.class);
        PowerManager power=context.getSystemService(PowerManager.class);
        return km!=null&&power!=null&&power.isInteractive()&&!km.isDeviceLocked()&&!km.isKeyguardLocked();
    }
    static boolean localSpeech(Context context){
        if(Build.VERSION.SDK_INT<31)return false;
        try{return SpeechRecognizer.isOnDeviceRecognitionAvailable(context);}
        catch(RuntimeException unavailable){return false;}
    }
    static boolean optedIn(Context context){return new LocalStore(context).bool(OPT_IN,false);}
    static boolean canOfferWake(Context context){
        return ready!=null&&AssistantSessionGate.permitted(selected(context),optedIn(context),unlocked(context),
            BackgroundWakeService.micAllowed(context),localSpeech(context));
    }
    /** Main-thread only, after the FGS has released its AudioRecord/ownership. */
    static boolean offerWake(Context context){
        PhoneiVoiceService service=ready;
        if(service==null||BackgroundWakeService.active()||activityMicBusy()||!canOfferWake(context))return false;
        String token=GATE.offerWake(SystemClock.elapsedRealtime());
        Bundle args=new Bundle();args.putString(AssistantSessionGate.WAKE_KEY,token);
        try{service.showSession(args,0);return true;}
        catch(RuntimeException unavailable){GATE.clearWake();return false;}
    }
    static void cancelPendingWake(){GATE.clearWake();PhoneiVoiceSession.stopWakeCapture();}
    @Override public void onReady(){
        super.onReady();
        // Explicitly reject prior-app context and screenshots; never request SHOW_WITH_* flags.
        try{setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST|VoiceInteractionSession.SHOW_WITH_SCREENSHOT);ready=this;}
        catch(RuntimeException unavailable){ready=null;}
    }
    @Override public void onShutdown(){
        if(ready==this)ready=null;
        GATE.clearWake();GATE.clearDraft();PhoneiVoiceSession.stopAnyCapture();
        super.onShutdown();
    }
    @Override public void onShowSessionFailed(Bundle args){GATE.clearWake();}
}
