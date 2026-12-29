package com.phonei.emulator;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.graphics.Rect;
import android.widget.TextView;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real Android streaming TTS callback/caption QA. No PCM recording, external API, or acoustic claim. */
public final class PhoneiStreamTtsSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev";
    private static final String FIXTURE="/data/local/tmp/phonei-stream-qa/";
    private static final String A="This is a synthetic local sentence for playback verification. Next",
        FULL=A+" sentence completes the synthetic response.";
    private UiAutomation ui;
    private String stage="startup",origin,control,key,token;
    private enum Check {
        NONE, STOP_CONTROL, ENGINE_START, PREFIX_CAPTION, UPSTREAM_HELD, PROVISIONAL_HISTORY,
        RELEASE, FINAL_CAPTION, UPSTREAM_IDLE, ENGINE_DONE, FINAL_HISTORY, STOP_ACTION, ENGINE_STOP
    }
    private Check check=Check.NONE;
    private SharedPreferences prefs;
    private volatile Activity active;
    private Application app;
    private Application.ActivityLifecycleCallbacks lifecycle;
    private static final long WAIT=16000;

    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        SSLSocketFactory previous=null;
        int resultCode=Activity.RESULT_CANCELED;
        try{
            ui=getUiAutomation();
            Context c=getTargetContext();
            if(!APP.equals(c.getPackageName())||(c.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0||
                !("1".equals(shell("getprop ro.kernel.qemu").trim())||"1".equals(shell("getprop ro.boot.qemu").trim())))
                throw new AssertionError("Isolated developer emulator required");
            app=(Application)c.getApplicationContext();
            lifecycle=new Application.ActivityLifecycleCallbacks(){
                public void onActivityCreated(Activity a,Bundle b){}
                public void onActivityStarted(Activity a){}
                public void onActivityResumed(Activity a){if("com.phonei.app.MainActivity".equals(a.getClass().getName()))active=a;}
                public void onActivityPaused(Activity a){}
                public void onActivityStopped(Activity a){}
                public void onActivitySaveInstanceState(Activity a,Bundle b){}
                public void onActivityDestroyed(Activity a){if(active==a)active=null;}
            };
            runOnMainSync(()->app.registerActivityLifecycleCallbacks(lifecycle));
            prefs=c.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
            if(!prefs.getAll().isEmpty())throw new AssertionError("Fresh emulator app data required");
            JSONObject cfg=new JSONObject(shell("cat "+FIXTURE+"fixture.json"));
            int gw=cfg.getInt("gatewayPort"),ctl=cfg.getInt("controlPort");
            if(gw<1||gw>65535||ctl<1||ctl>65535||gw==ctl)throw new AssertionError("Fixture ports invalid");
            origin="https://127.0.0.1:"+gw;control="https://127.0.0.1:"+ctl;
            token=cfg.getString("fixtureToken");key=cfg.getString("operatorControlKey");
            if(!token.matches("[A-Za-z0-9_.~-]{16,512}")||!key.matches("[A-Za-z0-9_.~-]{16,512}"))
                throw new AssertionError("Synthetic token invalid");
            previous=HttpsURLConnection.getDefaultSSLSocketFactory();
            // Process-local test trust, only the isolated generated CA. Never change
            // hostname verification; never add an app or device trust override.
            KeyStore ks=KeyStore.getInstance(KeyStore.getDefaultType());ks.load(null,null);
            ks.setCertificateEntry("synthetic",CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(shell("cat "+FIXTURE+"ca.pem").getBytes(StandardCharsets.US_ASCII))));
            TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(ks);
            SSLContext tls=SSLContext.getInstance("TLS");tls.init(null,tm.getTrustManagers(),null);
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            AccessibilityServiceInfo info=ui.getServiceInfo();info.flags|=AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;ui.setServiceInfo(info);
            if(!prefs.edit().putString("language","English").putString("theme","System").putString("mode","Cloud")
                .putBoolean("historyEnabled",true).putBoolean("tts",true).putString("replyLanguage","English").commit())throw new AssertionError("Fixture setup failed");
            stage="fixture ready";expectState(0,false,false,false);
            stage="gateway launcher";launch();await("Send ↑");
            stage="gateway open AI";tap("Connect AI");await("AI & offline");
            stage="gateway open credentials";tapReachable("Connect Phonei server");await("Development server");
            stage="gateway enter endpoint";set(awaitField("https://ai.example.com"),origin);
            // Read back only the synthetic public loopback origin; never read
            // the password value. Exact accepted Save below proves the token.
            long endpointDeadline=SystemClock.uptimeMillis()+2500;
            boolean endpointExact=false;
            while(SystemClock.uptimeMillis()<endpointDeadline){
                AccessibilityNodeInfo f=editor(root());
                if(f!=null&&!f.isPassword()&&f.getText()!=null&&origin.contentEquals(f.getText())){endpointExact=true;break;}
                SystemClock.sleep(100);
            }
            if(!endpointExact)throw new AssertionError("Synthetic endpoint edit not retained");
            stage="gateway enter token";AccessibilityNodeInfo password=awaitField("Development access token");
            if(!password.isPassword())throw new AssertionError("Gateway token field is not masked");
            set(password,token);
            stage="gateway save credential";tap("Save");await("AI session configured");
            if(find(root(),"Development server",false)!=null)throw new AssertionError("Credential modal did not close");
            stage="gateway enable live toggle";tapReachable("Test live gateway replies");
            long toggleDeadline=SystemClock.uptimeMillis()+2500;boolean checked=false;
            while(SystemClock.uptimeMillis()<toggleDeadline){
                AccessibilityNodeInfo toggle=find(root(),"Test live gateway replies",false);
                if(toggle!=null&&toggle.isCheckable()&&toggle.isChecked()){checked=true;break;}
                SystemClock.sleep(100);
            }
            if(!checked)throw new AssertionError("Real stream toggle not enabled");
            stage="gateway return chat";tapReachable("Return to chat");await("Send ↑");
            // Configure and native toggle cannot issue AI requests.
            expectState(0,false,false,false);
            stage="TTS review not sent";review("Explain rainbows");tap("Cancel");await("Send ↑");
            expectState(0,false,false,false);
            stage="TTS start before terminal";int assistantBefore=fullCount();
            review("Explain clouds");tap("Send once");
            check=Check.STOP_CONTROL;await("Stop");
            check=Check.ENGINE_START;Snapshot first=awaitStarted(0);
            check=Check.PREFIX_CAPTION;awaitVisiblePrefix();
            check=Check.UPSTREAM_HELD;JSONObject stalled=control("GET","/status");
            if(stalled.getInt("calls")!=1||stalled.getInt("activeLeases")!=1||stalled.getBoolean("completed")||stalled.getBoolean("released"))
                throw new AssertionError("Actual speech start was not before provider terminal");
            check=Check.PROVISIONAL_HISTORY;
            if(fullCount()!=assistantBefore||historyHas(A))throw new AssertionError("Partial caption persisted");
            stage="TTS complete input and done callbacks";check=Check.RELEASE;control("POST","/release");
            check=Check.FINAL_CAPTION;await("Send ↑");await(FULL);
            check=Check.UPSTREAM_IDLE;waitIdle(1,true,false);
            check=Check.ENGINE_DONE;waitComplete(first.generation);
            check=Check.FINAL_HISTORY;
            if(fullCount()!=assistantBefore+1)throw new AssertionError("Final caption not committed exactly once");

            stage="TTS actual Stop while speaking";check=Check.NONE;control("POST","/prepare-stall");
            review("Explain snow");tap("Send once");
            check=Check.STOP_CONTROL;await("Stop");
            check=Check.ENGINE_START;Snapshot second=awaitStarted(first.generation);
            check=Check.PREFIX_CAPTION;awaitVisiblePrefix();
            check=Check.UPSTREAM_HELD;
            if(control("GET","/status").getInt("calls")!=2||historyHas(A))throw new AssertionError("Stop fixture invalid");
            check=Check.STOP_ACTION;tap("Stop");await("Send ↑");
            check=Check.UPSTREAM_IDLE;waitIdle(2,false,true);
            check=Check.ENGINE_STOP;waitStopped(second.generation);
            if(find(root(),A,false)!=null||fullCount()!=assistantBefore+1||historyHas(A))throw new AssertionError("Cancelled caption survived");
            // A late platform callback cannot repopulate the stopped queue or
            // caption; no claim that a late callback arrived if none observed.
            long quietUntil=SystemClock.uptimeMillis()+700;
            while(SystemClock.uptimeMillis()<quietUntil){
                Snapshot quiet=snapshot();
                if(!quiet.stopped(second.generation)||find(root(),A,false)!=null)throw new AssertionError("Stopped generation changed");
                SystemClock.sleep(50);
            }

            stage="TTS fresh generation";check=Check.NONE;control("POST","/prepare-normal");
            review("Explain wind");tap("Send once");
            check=Check.ENGINE_START;Snapshot third=awaitStarted(second.generation);
            check=Check.FINAL_CAPTION;await("Send ↑");await(FULL);
            check=Check.UPSTREAM_IDLE;waitIdle(3,true,false);
            check=Check.ENGINE_DONE;waitComplete(third.generation);
            check=Check.FINAL_HISTORY;
            if(fullCount()!=assistantBefore+2||historyHas(A))throw new AssertionError("Fresh generation caption failed");
            // Synthetic token and separate operator key must not enter preference values.
            for(Object v:prefs.getAll().values())if(String.valueOf(v).contains(token)||String.valueOf(v).contains(key))
                throw new AssertionError("Unexpected fixture credential persistence");
            result.putString("stream","PHONEI_STREAM_TTS_PASS realTls=true actualEngine=true offlineVoice=true startBeforeTerminal=true doneCallbacks=true stopAcknowledged=true noStaleState=true freshGeneration=true captionExact=true calls=3 acousticOutput=NOT_MEASURED\n");
            resultCode=Activity.RESULT_OK;
        }catch(CapabilityBlocked unavailable){
            result.putString("stream","PHONEI_STREAM_TTS_BLOCKED reason="+unavailable.reason+"\n");
        }catch(Throwable failure){
            result.putString("stream","PHONEI_STREAM_TTS_FAIL stage="+stage+" type="+failure.getClass().getSimpleName()+" check="+check+"\n");
        }finally{
            if(previous!=null)HttpsURLConnection.setDefaultSSLSocketFactory(previous);
            if(app!=null&&lifecycle!=null)runOnMainSync(()->app.unregisterActivityLifecycleCallbacks(lifecycle));
        }
        finish(resultCode,result);
    }

    private static final class CapabilityBlocked extends Exception{
        final String reason;CapabilityBlocked(String reason){this.reason=reason;}
    }
    private static final class Snapshot{
        String status="ABSENT";
        long generation=-1,started=-1;
        int outstanding;
        boolean inFlight,pendingStop,enginePresent,offlineVoice,captionExact;
        boolean speaking(){return "SPEAKING".equals(status)&&started>=0&&inFlight&&outstanding>0;}
        boolean stopped(long expected){
            return generation==expected&&"STOPPED".equals(status)&&outstanding==0&&!inFlight&&!pendingStop&&!enginePresent&&started<0;
        }
    }
    private static Object value(Object o,String name)throws Exception{
        Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);
    }
    private static Object call(Object o,String name)throws Exception{
        Method m=o.getClass().getDeclaredMethod(name);m.setAccessible(true);return m.invoke(o);
    }
    private Snapshot snapshot()throws Exception{return snapshot(false,false);}

    private Snapshot snapshot(boolean verifyStartedVoice,boolean verifyCaption)throws Exception {
        AtomicReference<Snapshot> result=new AtomicReference<>();
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{
            try{
                Snapshot out=new Snapshot();Activity activity=active;
                if(activity==null){result.set(out);return;}
                // Read-only observability of the real app adapter on its owner
                // thread. Never replace engine, listener, callback, voice, or playback.
                Object adapter=value(activity,"streamTts");
                if(adapter==null){result.set(out);return;}
                out.status=String.valueOf(call(adapter,"status"));
                Object player=value(adapter,"player");
                out.generation=((Number)value(player,"lastGeneration")).longValue();
                out.started=((Number)value(player,"startedAt")).longValue();
                out.outstanding=((Number)call(player,"outstandingCount")).intValue();
                out.inFlight=value(player,"inFlight")!=null;out.pendingStop=call(player,"pendingStop")!=null;
                Object engine=value(adapter,"engine");
                if(engine!=null&&"com.phonei.app.AndroidStreamingTtsEngine".equals(engine.getClass().getName())){
                    Object actual=value(engine,"tts");
                    out.enginePresent=actual instanceof TextToSpeech;
                    // Query the platform voice only after the real start callback.
                    if(verifyStartedVoice&&out.enginePresent&&out.speaking()){
                        Voice voice=((TextToSpeech)actual).getVoice();
                        out.offlineVoice=voice!=null&&!voice.isNetworkConnectionRequired()
                            &&"en".equals(voice.getLocale().getLanguage())&&voice.getFeatures()!=null
                            &&!voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
                    }
                }
                Object body=verifyCaption?value(activity,"streamBody"):null;
                if(body instanceof TextView){
                    TextView caption=(TextView)body;
                    Rect bounds=new Rect();
                    out.captionExact=A.contentEquals(caption.getText())&&caption.isShown()
                        &&caption.getGlobalVisibleRect(bounds)&&!bounds.isEmpty();
                }
                result.set(out);
            }catch(Throwable e){failure.set(e);}
        });
        if(failure.get()!=null)throw new AssertionError("Actual TTS observation failed",failure.get());
        return result.get();
    }
    private Snapshot awaitStarted(long after)throws Exception{
        long until=SystemClock.uptimeMillis()+8500;
        while(SystemClock.uptimeMillis()<until){
            Snapshot s=snapshot(true,false);
            if("NO_OFFLINE_VOICE".equals(s.status))throw new CapabilityBlocked("NO_OFFLINE_VOICE");
            if("INIT_FAILED".equals(s.status))throw new CapabilityBlocked("ENGINE_INIT_UNAVAILABLE");
            if(s.generation>after&&s.speaking()&&s.enginePresent&&s.offlineVoice){
                // Player.startedAt changes only from the accepted real engine onStart callback.
                return s;
            }
            if("ENGINE_ERROR".equals(s.status)||"INIT_TIMEOUT".equals(s.status)||"START_TIMEOUT".equals(s.status))
                throw new AssertionError("Actual TTS failed before callback");
            SystemClock.sleep(60);
        }
        throw new AssertionError("Actual offline TTS onStart not observed");
    }
    private void awaitVisiblePrefix()throws Exception{
        // A rendered caption and an Android onStart callback can settle on
        // different frames. Verify the exact visible text while the fixture
        // is still holding the terminal response.
        long until=SystemClock.uptimeMillis()+2500;
        while(SystemClock.uptimeMillis()<until){
            if(snapshot(false,true).captionExact)return;
            SystemClock.sleep(60);
        }
        throw new AssertionError("Exact provisional caption was not visible");
    }
    private void waitComplete(long expected)throws Exception{
        long until=SystemClock.uptimeMillis()+20000;
        while(SystemClock.uptimeMillis()<until){
            Snapshot s=snapshot();
            if(s.generation==expected&&"COMPLETE".equals(s.status)&&s.outstanding==0&&!s.inFlight&&!s.pendingStop&&!s.enginePresent)return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Actual TTS done and queue settlement not observed");
    }
    private void waitStopped(long expected)throws Exception{
        long until=SystemClock.uptimeMillis()+6000;
        while(SystemClock.uptimeMillis()<until){
            if(snapshot().stopped(expected))return;
            SystemClock.sleep(80);
        }
        throw new AssertionError("Actual TTS stop acknowledgment not observed");
    }
    private void review(String prompt)throws Exception{
        AccessibilityNodeInfo editor=editor(root());
        if(editor==null)throw new AssertionError("Composer missing");
        set(editor,prompt);tap("Send ↑");await("Send to cloud AI?");
        if(!contains(root(),origin+"/v1/ai/respond/stream")||!contains(root(),prompt))
            throw new AssertionError("Exact stream review missing");
        await("Send once");
    }
    private void expectState(int calls,boolean completed,boolean closed,boolean released)throws Exception{
        JSONObject s=control("GET","/status");
        if(s.getInt("calls")!=calls||s.getInt("activeLeases")!=0||s.getBoolean("completed")!=completed||
            s.getBoolean("closed")!=closed||s.getBoolean("released")!=released)throw new AssertionError("Unexpected fixture state");
    }
    private void waitIdle(int calls,boolean completed,boolean closed)throws Exception{
        long until=SystemClock.uptimeMillis()+5000;
        while(SystemClock.uptimeMillis()<until){
            JSONObject s=control("GET","/status");
            if(s.getInt("calls")==calls&&s.getInt("activeLeases")==0&&s.getBoolean("completed")==completed&&s.getBoolean("closed")==closed)return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Fixture did not settle");
    }
    private JSONObject control(String method,String path)throws Exception{
        if(!path.matches("/(status|release|prepare-stall|prepare-normal)"))throw new AssertionError("Bad test route");
        HttpsURLConnection c=(HttpsURLConnection)new URL(control+path).openConnection();
        try{
            c.setConnectTimeout(1000);c.setReadTimeout(1500);c.setInstanceFollowRedirects(false);c.setRequestMethod(method);
            c.setRequestProperty("Authorization","Bearer "+key);
            if("POST".equals(method)){c.setDoOutput(true);c.setFixedLengthStreamingMode(0);c.getOutputStream().close();}
            if(c.getResponseCode()!=200)throw new AssertionError("Fixture control failed");
            try(InputStream in=c.getInputStream()){return new JSONObject(read(in));}
        }finally{c.disconnect();}
    }
    private boolean historyHas(String expected)throws Exception{
        JSONArray rows=new JSONArray(prefs.getString("currentChat","[]"));
        for(int i=0;i<rows.length();i++){JSONObject row=rows.getJSONObject(i);
            if("assistant".equals(row.optString("role"))&&expected.equals(row.optString("text")))return true;}
        return false;
    }
    private int fullCount()throws Exception{
        int n=0;JSONArray rows=new JSONArray(prefs.getString("currentChat","[]"));
        for(int i=0;i<rows.length();i++){JSONObject row=rows.getJSONObject(i);
            if("assistant".equals(row.optString("role"))&&FULL.equals(row.optString("text")))n++;}
        return n;
    }
    private void launch()throws Exception{
        String response=shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "+APP+"/com.phonei.app.MainActivity");
        if(!response.contains("Status: ok"))throw new AssertionError("App launch not confirmed");
    }
    private static String read(InputStream in)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[1024];int n;
        while((n=in.read(b))!=-1){if(out.size()+n>65536)throw new AssertionError("Unexpected fixture output");out.write(b,0,n);}
        return out.toString("UTF-8");
    }
    private String shell(String command)throws Exception{
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))){return read(in);}
    }
    private AccessibilityNodeInfo root(){
        AccessibilityNodeInfo n=ui.getRootInActiveWindow();
        return n!=null&&APP.equals(String.valueOf(n.getPackageName()))?n:null;
    }
    private static boolean matches(CharSequence value,String label){return value!=null&&value.toString().equalsIgnoreCase(label);}
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo n,String label,boolean edit){
        if(n==null)return null;
        if(n.isVisibleToUser()&&(!edit||n.isEditable())&&(matches(n.getText(),label)||matches(n.getHintText(),label)||matches(n.getContentDescription(),label)))return n;
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo found=find(n.getChild(i),label,edit);if(found!=null)return found;}return null;
    }
    private static AccessibilityNodeInfo editor(AccessibilityNodeInfo n){
        if(n==null)return null;if(n.isEditable()&&n.isVisibleToUser())return n;
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo found=editor(n.getChild(i));if(found!=null)return found;}return null;
    }
    private static boolean contains(AccessibilityNodeInfo n,String text){
        if(n==null)return false;if(n.getText()!=null&&n.getText().toString().contains(text))return true;
        for(int i=0;i<n.getChildCount();i++)if(contains(n.getChild(i),text))return true;return false;
    }
    private AccessibilityNodeInfo await(String label){return await(label,false);}
    private AccessibilityNodeInfo awaitField(String label){return await(label,true);}
    private AccessibilityNodeInfo await(String label,boolean edit){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){AccessibilityNodeInfo n=find(root(),label,edit);if(n!=null)return n;SystemClock.sleep(80);}
        throw new AssertionError("Actual expected control missing");
    }
    private static void set(AccessibilityNodeInfo n,String value){
        Bundle b=new Bundle();b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
        if(!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,b))throw new AssertionError("Native edit failed");
    }
    private void tap(String label){
        // Re-query a real native target until ACTION_CLICK is accepted; never
        // repeat once accepted or use coordinates guessed from an old window.
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo n=find(root(),label,false);
            for(;n!=null;n=n.getParent())if(n.isVisibleToUser()&&n.isEnabled()&&n.isClickable()&&n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Actual native click failed");
    }
    private static AccessibilityNodeInfo scroll(AccessibilityNodeInfo n){
        if(n==null)return null;if(n.isVisibleToUser()&&n.isScrollable())return n;
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo s=scroll(n.getChild(i));if(s!=null)return s;}return null;
    }
    private void tapReachable(String label){
        for(int phase=0;phase<2;phase++)for(int i=0;i<12;i++){
            if(find(root(),label,false)!=null){tap(label);return;}
            AccessibilityNodeInfo n=scroll(root());
            if(n==null||!n.performAction(phase==0?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))break;
            SystemClock.sleep(150);
        }
        tap(label);
    }
}
