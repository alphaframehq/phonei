package com.phonei.emulator;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import org.json.JSONArray;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Installed native view and recognizer-callback presentation fixture.
 * Uses synthetic text injected into the same private presentation methods that
 * actual Android callbacks call. No production test hook and no assertion of
 * microphone accuracy or real utterance recognition. */
public final class PhoneiLiveVoiceSmoke extends Instrumentation {
    private int checks;
    private static final class CapabilityBlocked extends Exception {}
    private static final class TestEnvironmentBlocked extends Exception {}
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();Activity activity=null;
        try{
            String pkg=getTargetContext().getPackageName();
            if(!(pkg.equals("com.phonei.app.dev")||pkg.equals("com.phonei.app.direct.dev"))
                ||(getTargetContext().getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0)
                throw new AssertionError("Voice fixture requires exact development package identity");
            if(Build.VERSION.SDK_INT<31)throw new CapabilityBlocked();
            if(!isEmulatorFixture())throw new TestEnvironmentBlocked();
            try(InputStream output=new ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation()
                    .executeShellCommand("pm grant "+pkg+" "+Manifest.permission.RECORD_AUDIO))){
                byte[] buffer=new byte[1024];while(output.read(buffer)!=-1){}
            }
            if(getTargetContext().checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                throw new CapabilityBlocked();
            Intent open=new Intent(Intent.ACTION_MAIN).setClassName(pkg,"com.phonei.app.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity=startActivitySync(open);waitForIdleSync();
            final Activity actual=activity;
            runUi(()->test(actual));
            result.putString("stream","\nPHONEI_LIVE_VOICE_UI_PASS checks="+checks
                +" synthetic_callbacks=true acoustic_accuracy_verified=false\n");
            finish(Activity.RESULT_OK,result);
        }catch(TestEnvironmentBlocked physical){
            result.putString("stream","\nPHONEI_LIVE_VOICE_UI_BLOCKED requires_disposable_emulator\n");
            finish(Activity.RESULT_CANCELED,result);
        }catch(CapabilityBlocked missing){
            result.putString("stream","\nPHONEI_LIVE_VOICE_UI_BLOCKED on_device_recognition_or_mic_permission_unavailable\n");
            finish(Activity.RESULT_CANCELED,result);
        }catch(Throwable failure){
            result.putString("stream","\nPHONEI_LIVE_VOICE_UI_FAIL "+failure.getClass().getSimpleName()+"\n");
            android.util.Log.e("PhoneiLiveVoiceSmoke","Native voice fixture failed",failure);
            finish(Activity.RESULT_CANCELED,result);
        }
    }
    private boolean isEmulatorFixture()throws Exception{
        return "1".equals(readFlag("ro.kernel.qemu"))||"1".equals(readFlag("ro.boot.qemu"));
    }
    private String readFlag(String name)throws Exception{
        if(!name.equals("ro.kernel.qemu")&&!name.equals("ro.boot.qemu"))
            throw new AssertionError("unexpected fixture property");
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation()
                .executeShellCommand("getprop "+name))){
            byte[] value=new byte[32];int used=0;
            while(used<value.length){int n=in.read(value,used,value.length-used);if(n<0)break;if(n==0)throw new TestEnvironmentBlocked();used+=n;}
            if(used==value.length)return "";
            return new String(value,0,used,java.nio.charset.StandardCharsets.US_ASCII).trim();
        }
    }
    interface UiAction{void run()throws Exception;}
    private void runUi(UiAction action)throws Exception{
        AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(()->{try{action.run();}catch(Throwable failure){error.set(failure);}});
        Throwable problem=error.get();
        if(problem instanceof Error)throw (Error)problem;
        if(problem instanceof Exception)throw (Exception)problem;
        if(problem!=null)throw new RuntimeException(problem);
    }
    private Object field(Object receiver,String name)throws Exception{
        Field f=receiver.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(receiver);
    }
    private void callback(Activity a,String name,long id,String synthetic)throws Exception{
        Method m=a.getClass().getDeclaredMethod(name,long.class,String.class);m.setAccessible(true);m.invoke(a,id,synthetic);
    }
    private long currentGeneration(Activity a)throws Exception{
        return ((Number)field(field(a,"speechSession"),"generation")).longValue();
    }
    private void check(boolean condition,String title){if(!condition)throw new AssertionError(title);checks++;}
    private void test(Activity a)throws Exception{
        if(!SpeechRecognizer.isOnDeviceRecognitionAvailable(a))throw new CapabilityBlocked();
        TextView preview=(TextView)field(a,"voicePreview");
        EditText input=(EditText)field(a,"input");
        View mic=(View)field(a,"mic"),stop=(View)field(a,"voiceStop");
        if(mic==null||stop==null||preview==null||input==null)throw new AssertionError("native voice controls missing");
        final int history=((JSONArray)field(a,"messages")).length();
        input.setText("typed");
        check(mic.performClick(),"tap actual Speak control");
        // The real Android on-device SpeechRecognizer must be created by the app.
        if(field(a,"speech")==null)throw new CapabilityBlocked();
        check(stop.getVisibility()==View.VISIBLE,"native Stop listening visible");
        long first=currentGeneration(a);
        callback(a,"presentSpeechPartial",first,"first");
        check(preview.getVisibility()==View.VISIBLE&&"first".contentEquals(preview.getText()),"first live partial visible");
        callback(a,"presentSpeechPartial",first,"first revision");
        check("first revision".contentEquals(preview.getText()),"revised partial replaces, no duplicate");
        check("typed".contentEquals(input.getText()),"partial does not replace typed draft");
        check(((JSONArray)field(a,"messages")).length()==history,"partial does not create history");
        callback(a,"acceptSpeechDraftFinal",first,"final phrase");
        check("typed final phrase".contentEquals(input.getText()),"final enters editable draft once");
        check(preview.getVisibility()==View.GONE&&stop.getVisibility()!=View.VISIBLE,"final closes live capture");
        check(((JSONArray)field(a,"messages")).length()==history,"final never auto-sends");
        callback(a,"acceptSpeechDraftFinal",first,"duplicated stale");
        check("typed final phrase".contentEquals(input.getText()),"duplicate final ignored");

        check(mic.performClick(),"tap Speak again");
        if(field(a,"speech")==null)throw new CapabilityBlocked();
        long second=currentGeneration(a);
        check(second>first,"fresh recognizer generation");
        callback(a,"presentSpeechPartial",first,"old generation");
        check(preview.getVisibility()==View.GONE,"stale partial ignored on fresh capture");
        callback(a,"presentSpeechPartial",second,"cancelled partial");
        check(preview.getVisibility()==View.VISIBLE,"new partial visible");
        check(stop.performClick(),"tap real Stop listening control");
        check(preview.getVisibility()==View.GONE,"Stop clears provisional caption");
        callback(a,"acceptSpeechDraftFinal",second,"late final");
        check("typed final phrase".contentEquals(input.getText()),"Stop prevents late final mutation");
        check(((JSONArray)field(a,"messages")).length()==history,"Stop never commits chat history");
    }
}

