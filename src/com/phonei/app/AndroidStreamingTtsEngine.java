package com.phonei.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.*;

/**
 * Actual Android TTS bridge. It chooses an already installed offline-declared
 * voice in the requested language only. No voice download, network fallback,
 * microphone/PCM callback, provider API, log or app UI dependency.
 */
final class AndroidStreamingTtsEngine implements StreamingTtsAdapter.Engine {
    private final Locale locale;
    private final StreamingTtsAdapter.Listener callbacks;
    private TextToSpeech tts;
    private boolean ready,closed,shutdownConfirmed;
    private String selectedVoiceName;
    private StreamingTtsAdapter.Diagnostic lastSpeakFailure=StreamingTtsAdapter.Diagnostic.SPEAK_REJECTED;
    private AndroidStreamingTtsEngine(Context context,Locale locale,StreamingTtsAdapter.Listener callbacks,Handler handler){
        this.locale=locale;this.callbacks=callbacks;
        // Even if a platform callback fires inline, process it after constructor assignment.
        tts=new TextToSpeech(context.getApplicationContext(),status->handler.post(()->initialize(status)));
    }
    /** Create on the Activity's serialized main owner; close on lifecycle dismissal. */
    static <G> StreamingTtsAdapter<G> create(Context context,StreamingTtsAdapter.StatusListener listener){
        Objects.requireNonNull(context);Objects.requireNonNull(listener);
        Context app=context.getApplicationContext();
        Handler handler=new Handler(Looper.getMainLooper());
        if(Looper.myLooper()!=handler.getLooper())throw new IllegalStateException("main speech owner required");
        StreamingTtsAdapter.Owner owner=new StreamingTtsAdapter.Owner(){
            public boolean isOwnerThread(){return Looper.myLooper()==handler.getLooper();}
            public long nowMs(){return SystemClock.elapsedRealtime();}
            public void post(Runnable action){handler.post(action);}
            public void postDelayed(Runnable action,long delay){handler.postDelayed(action,delay);}
            public void remove(Runnable action){handler.removeCallbacks(action);}
        };
        return new StreamingTtsAdapter<>(owner,(locale,callbacks)->new AndroidStreamingTtsEngine(app,locale,callbacks,handler),listener);
    }
    private void initialize(int status){
        if(closed||tts==null||ready)return;
        if(status!=TextToSpeech.SUCCESS){callbacks.initialized(StreamingTtsAdapter.Init.UNAVAILABLE);return;}
        try{
            int listenerStatus=tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){
                @Override public void onStart(String id){callbacks.started(id);}
                @Override public void onDone(String id){callbacks.done(id);}
                @Override public void onError(String id){callbacks.error(id);}
                @Override public void onError(String id,int errorCode){callbacks.error(id,callbackDiagnostic(errorCode));}
                @Override public void onStop(String id,boolean interrupted){callbacks.error(id,StreamingTtsAdapter.Diagnostic.CALLBACK_STOPPED);}
            });
            if(listenerStatus!=TextToSpeech.SUCCESS){callbacks.initialized(StreamingTtsAdapter.Init.UNAVAILABLE);return;}
            if(tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())!=TextToSpeech.SUCCESS){
                callbacks.initialized(StreamingTtsAdapter.Init.UNAVAILABLE);return;
            }
            Set<Voice> voices=tts.getVoices();
            if(voices!=null){
                List<Voice> candidates=new ArrayList<>();
                for(Voice voice:voices)if(eligible(voice,locale))candidates.add(voice);
                candidates.sort((a,b)->{
                    int compare=Integer.compare(score(b,locale),score(a,locale));
                    if(compare!=0)return compare;
                    compare=Integer.compare(a.getLatency(),b.getLatency());
                    if(compare!=0)return compare;
                    compare=Integer.compare(b.getQuality(),a.getQuality());
                    return compare!=0?compare:a.getName().compareTo(b.getName());
                });
                for(Voice voice:candidates){
                    if(tts.setVoice(voice)!=TextToSpeech.SUCCESS)continue;
                    Voice selected=tts.getVoice();
                    if(eligible(selected,locale)&&voice.getName().equals(selected.getName())){
                        selectedVoiceName=voice.getName();ready=true;callbacks.initialized(StreamingTtsAdapter.Init.READY);return;
                    }
                }
            }
            callbacks.initialized(StreamingTtsAdapter.Init.NO_OFFLINE_VOICE);
        }catch(RuntimeException unavailable){callbacks.initialized(StreamingTtsAdapter.Init.UNAVAILABLE);}
    }
    private static boolean eligible(Voice voice,Locale requested){
        if(voice==null||voice.getName()==null||voice.getName().isEmpty())return false;
        Set<String> features=voice.getFeatures();
        return OfflineTtsVoicePolicy.eligible(requested,voice.getLocale(),voice.isNetworkConnectionRequired(),
            features!=null&&!features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED));
    }
    private static int score(Voice voice,Locale requested){
        return OfflineTtsVoicePolicy.score(requested,voice.getLocale());
    }
    private static StreamingTtsAdapter.Diagnostic callbackDiagnostic(int code){
        switch(code){
            case TextToSpeech.ERROR:return StreamingTtsAdapter.Diagnostic.CALLBACK_GENERIC;
            case TextToSpeech.ERROR_SYNTHESIS:return StreamingTtsAdapter.Diagnostic.CALLBACK_SYNTHESIS;
            case TextToSpeech.ERROR_SERVICE:return StreamingTtsAdapter.Diagnostic.CALLBACK_SERVICE;
            case TextToSpeech.ERROR_OUTPUT:return StreamingTtsAdapter.Diagnostic.CALLBACK_OUTPUT;
            case TextToSpeech.ERROR_NETWORK:return StreamingTtsAdapter.Diagnostic.CALLBACK_NETWORK;
            case TextToSpeech.ERROR_NETWORK_TIMEOUT:return StreamingTtsAdapter.Diagnostic.CALLBACK_NETWORK_TIMEOUT;
            case TextToSpeech.ERROR_INVALID_REQUEST:return StreamingTtsAdapter.Diagnostic.CALLBACK_INVALID_REQUEST;
            case TextToSpeech.ERROR_NOT_INSTALLED_YET:return StreamingTtsAdapter.Diagnostic.CALLBACK_NOT_INSTALLED;
            default:return StreamingTtsAdapter.Diagnostic.CALLBACK_UNKNOWN;
        }
    }
    @Override public StreamingTtsAdapter.Diagnostic rejectedSpeak(){return lastSpeakFailure;}
    @Override public boolean speak(String utteranceId,String text){
        lastSpeakFailure=StreamingTtsAdapter.Diagnostic.SPEAK_NOT_READY;
        if(closed||!ready||tts==null||utteranceId==null||text==null)return false;
        // Recheck selected engine voice before every utterance; never permit a
        // network voice if the engine changed its configuration since init.
        Voice selected=tts.getVoice();
        lastSpeakFailure=StreamingTtsAdapter.Diagnostic.SPEAK_VOICE_CHANGED;
        if(!eligible(selected,locale)||!Objects.equals(selectedVoiceName,selected.getName()))return false;
        lastSpeakFailure=StreamingTtsAdapter.Diagnostic.SPEAK_LENGTH_LIMIT;
        if(text.length()>TextToSpeech.getMaxSpeechInputLength())return false;
        lastSpeakFailure=StreamingTtsAdapter.Diagnostic.SPEAK_REJECTED;
        // setVoice can enqueue asynchronous voice-load work in Android's synth
        // queue. Flushing here races that initialization. This owned adapter
        // admits exactly one utterance until its genuine completion; explicit
        // stop()/shutdown() remain the only cancellation boundary.
        return tts.speak(text,TextToSpeech.QUEUE_ADD,null,utteranceId)==TextToSpeech.SUCCESS;
    }
    @Override public boolean stop(){
        return !closed&&tts!=null&&tts.stop()==TextToSpeech.SUCCESS;
    }
    @Override public boolean shutdown(){
        if(closed)return shutdownConfirmed;
        closed=true;ready=false;selectedVoiceName=null;TextToSpeech old=tts;tts=null;
        try{if(old!=null)old.shutdown();shutdownConfirmed=true;}catch(RuntimeException failed){shutdownConfirmed=false;}
        return shutdownConfirmed;
    }
}
