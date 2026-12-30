package com.phonei.emulator;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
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

/** Real local HTTPS gateway UI QA on an isolated development emulator. No external service. */
public final class PhoneiStreamSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev";
    private static final String FIXTURE="/data/local/tmp/phonei-stream-qa/";
    private static final String A="नमस्ते", FULL="नमस्ते दुनिया";
    private UiAutomation ui;
    private String stage="startup",origin,control,key,token;
    private SharedPreferences prefs;
    private static final long WAIT=16000;

    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        SSLSocketFactory previous=null;
        try{
            ui=getUiAutomation();
            Context c=getTargetContext();
            if(!APP.equals(c.getPackageName())||(c.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0||
                !("1".equals(shell("getprop ro.kernel.qemu").trim())||"1".equals(shell("getprop ro.boot.qemu").trim())))
                throw new AssertionError("Isolated developer emulator required");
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
                .putBoolean("historyEnabled",true).putBoolean("tts",false).commit())throw new AssertionError("Fixture setup failed");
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
            stage="review not sent";review("Explain rainbows");tap("Cancel");await("Send ↑");
            expectState(0,false,false,false);
            stage="actual first prefix before release";int assistantBefore=fullCount();
            review("Explain clouds");tap("Send once");await("Stop");await(A);
            JSONObject stalled=control("GET","/status");
            if(stalled.getInt("calls")!=1||stalled.getInt("activeLeases")!=1||stalled.getBoolean("completed")||stalled.getBoolean("released"))
                throw new AssertionError("Prefix not before provider terminal");
            if(fullCount()!=assistantBefore||historyHas(A))throw new AssertionError("Preview persisted");
            control("POST","/release");await("Send ↑");await(FULL);waitIdle(1,true,false);
            if(fullCount()!=assistantBefore+1)throw new AssertionError("Final not committed exactly once");
            stage="Stop and fresh stream";control("POST","/prepare-stall");
            review("Explain snow");tap("Send once");await("Stop");await(A);
            if(control("GET","/status").getInt("calls")!=2||historyHas(A))
                throw new AssertionError("Stalled cancellation fixture invalid");
            tap("Stop");await("Send ↑");waitIdle(2,false,true);
            if(find(root(),A,false)!=null||fullCount()!=assistantBefore+1||historyHas(A))
                throw new AssertionError("Cancelled fragment survived");
            control("POST","/prepare-normal");
            review("Explain wind");tap("Send once");await("Send ↑");waitIdle(3,true,false);
            if(fullCount()!=assistantBefore+2||historyHas(A))throw new AssertionError("Fresh stream failed exact commit");
            // Observe real lifecycle cancellation on the existing synthetic TLS endpoint.
            // No timing-only substitute: the provider holds an open lease and withholds its terminal.
            stage="Home drops real pending stream";
            String launcher=launcher();String pid=shell("pidof "+APP).trim();
            if(!pid.matches("[0-9]+"))throw new AssertionError("Expected one installed process");
            control("POST","/prepare-stall");
            review("Explain fog");tap("Send once");await("Stop");await(A);
            JSONObject pending=control("GET","/status");
            if(pending.getInt("calls")!=4||pending.getInt("activeLeases")!=1||
                pending.getBoolean("completed")||pending.getBoolean("released")||historyHas(A))
                throw new AssertionError("No real pending prefix before Home");
            shell("input keyevent KEYCODE_HOME");
            waitPackage(launcher);waitIdle(4,false,true);
            launch();await("Send ↑");
            if(!pid.equals(shell("pidof "+APP).trim())||find(root(),"Stop",false)!=null||
                find(root(),A,false)!=null||fullCount()!=assistantBefore+2||historyHas(A))
                throw new AssertionError("Lifecycle cancellation left old work visible or persisted");
            // Resumption must not reopen the stream or create any new upstream call.
            expectState(4,false,true,false);
            // Synthetic token and separate operator key must not enter preference values.
            for(Object v:prefs.getAll().values())if(String.valueOf(v).contains(token)||String.valueOf(v).contains(key))
                throw new AssertionError("Unexpected fixture credential persistence");
            result.putString("stream","PHONEI_STREAM_UI_PASS realTls=true prefixBeforeRelease=true cancelledUpstream=true exactFinalCommit=true freshRequest=true homeCancelled=true calls=4 tts=NOT_TESTED\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            // Do not print any dialog, prompt, certificate secret, or token.
            result.putString("stream","PHONEI_STREAM_UI_FAIL stage="+stage+" type="+failure.getClass().getSimpleName()+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }finally{if(previous!=null)HttpsURLConnection.setDefaultSSLSocketFactory(previous);}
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
        String response=shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n "+APP+"/com.phonei.app.MainActivity");
        if(!response.contains("Status: ok"))throw new AssertionError("App launch not confirmed");
    }
    private String launcher()throws Exception{
        String result=shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME");
        String resolved="";
        for(String line:result.split("\n")){
            String component=line.trim();
            if(component.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))resolved=component.substring(0,component.indexOf('/'));
        }
        if(resolved.isEmpty()||APP.equals(resolved)||"android".equals(resolved))throw new AssertionError("No launcher");
        return resolved;
    }
    private void waitPackage(String pkg){
        long end=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<end){
            AccessibilityNodeInfo n=ui.getRootInActiveWindow();
            if(n!=null&&pkg.equals(String.valueOf(n.getPackageName())))return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Expected active package");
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
