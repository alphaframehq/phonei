package com.phonei.emulator;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.net.TrafficStats;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;

/** Synthetic installed dev-provider flow. Never fetch, test, or send to an external provider. */
public final class DevProviderSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev";
    private static final String BASE="https://api.example.net/v1"; // reserved example host, never contacted
    private static final String MODEL="synthetic-model";
    private static final String KEY="qa-synthetic-dev-key-12345";
    private static final String DRAFT="Explain why clouds form";
    private static final String BASE_FIELD="HTTPS API base (e.g. https://api.your-provider.com/v1)";
    private static final String KEY_FIELD="API key (session only)";
    private static final String MODEL_FIELD="Model ID (or choose from fetched list)";
    private static final long WAIT=18000;
    private UiAutomation ui;
    private String stage="startup";
    private long txStart,rxStart;
    private String composerOutcome="NOT_RUN";

    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}

    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            ui=getUiAutomation();
            AccessibilityServiceInfo info=ui.getServiceInfo();
            info.flags|=AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            ui.setServiceInfo(info);
            SmokeUiRoots.enableLegacyWindowLookup(ui);
            Context context=getTargetContext();
            if(!APP.equals(context.getPackageName())||!(("1".equals(shell("getprop ro.kernel.qemu").trim()))||
                "1".equals(shell("getprop ro.boot.qemu").trim())))
                throw new AssertionError("Isolated development emulator required");
            if((context.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0)
                throw new AssertionError("Installed development APK is not actually debuggable");
            SharedPreferences prefs=context.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
            if(!prefs.getAll().isEmpty())throw new AssertionError("Fresh emulator app data required");
            if(!prefs.edit().putString("language","English").putString("theme","System")
                .putString("mode","Cloud").putBoolean("historyEnabled",false).commit())
                throw new AssertionError("Synthetic fixture setup failed");
            stage="home";launch();await("Send ↑");
            SystemClock.sleep(400);
            txStart=traffic(true);rxStart=traffic(false);

            stage="developer settings";
            tap("Menu");await("Settings");tapReachable("Settings");await("AI & language");
            tapReachable("AI & offline");await("Local commands ready");
            // A nested Settings entry must return to Settings, unlike a direct Chat entry.
            stage="nested settings back";tap("Back");await("AI & language");
            tapReachable("AI & offline");await("Local commands ready");
            stage="developer settings gateway profile";
            // A valid origin without a temporary installation token is not a connection.
            tapReachable("Connect Phonei server");await("Development server");
            AccessibilityNodeInfo originField=firstField(root());
            if(!set(originField,"https://example.invalid"))throw new AssertionError("Could not enter synthetic gateway origin");
            tap("Save");await("AI token missing");
            tapReachable("Connection details");awaitContains("POST https://example.invalid/v1/ai/respond");
            awaitContains("Status check not run");
            tapReachable("Return to chat");await("Send ↑");setComposer("Explain rainbows");tap("Send ↑");
            awaitContains("AI needs a valid temporary token.");
            assertAbsent("Send to cloud AI?",350);assertAbsent("Send to development AI?",350);
            tap("Connect AI");await("AI & offline");tapReachable("Connect Phonei server");await("Development server");
            if(!set(firstField(root()),""))throw new AssertionError("Could not remove synthetic gateway origin");
            tap("Save");await("Local commands ready");
            tapReachable("Connection details");awaitContains("No AI endpoint configured");
            tapReachable("Choose AI provider");await("Development API tester");

            stage="provider selection";
            // Spinner exposes its visible selection or its accessibility description.
            if(find(root(),"Choose provider",false)!=null)tapReachable("Choose provider");
            else tapReachable("Provider");
            tap("OpenAI-compatible");
            setNamed(BASE_FIELD,BASE,false);
            awaitContains(BASE);

            stage="masked ephemeral key and manual model";
            setNamed(KEY_FIELD,KEY,true);
            AccessibilityNodeInfo masked=reachableField(KEY_FIELD);
            if(!masked.isPassword()||KEY.contentEquals(masked.getText()==null?"":masked.getText()))
                throw new AssertionError("Credential field is not masked");
            setNamed(MODEL_FIELD,MODEL,false);

            // Do NOT tap Fetch models, Fetch next page, Test selected model, or Send once.
            stage="foreground enable action";
            tapReachable("Enable reviewed AI chat for this session");
            stage="foreground enable review dialog";await("Enable this foreground AI session?");
            awaitContains(BASE+"/chat/completions");awaitContains(MODEL);
            stage="foreground enable approval";tap("Continue");
            await("AI & offline");await("Dev AI session configured");
            stage="foreground enabled detail";tapReachable("Connection details");awaitContains("OpenAI-compatible");
            awaitContains("Model: "+MODEL);awaitContains("POST "+BASE+"/chat/completions");
            awaitContains("Model discovery not recorded");awaitContains("Generation test not recorded");
            if(contains(root(),KEY))throw new AssertionError("Credential appeared in connection profile");
            // This session was opened from the Chat Connect AI action, not Settings.
            stage="direct AI entry back to chat";tap("Back");await("Send ↑");assertAbsent("AI & language",350);

            stage="local action stays local";
            setComposer("calculate 4+8");tap("Send ↑");awaitContains("4+8 = 12");assertAbsent("Send to development AI?",350);
            setComposer("Open calculator");tap("Send ↑");await("Allow once");
            assertAbsent("Send to development AI?",350);
            tap("Cancel");await("Send ↑");

            stage="actual reviewed prompt and cancel";
            setComposer(DRAFT);tap("Send ↑");
            await("Send to development AI?");
            awaitContains("OpenAI-compatible");awaitContains(BASE+"/chat/completions");
            awaitContains(MODEL);awaitContains(DRAFT);awaitContains("may incur charges");
            if(contains(root(),KEY))throw new AssertionError("Credential appeared in review");
            await("Send once"); // observe consent control; never activate it
            tap("Cancel");await("Send ↑");awaitContains("Not sent.");

            stage="pause clears dev session";
            if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                throw new AssertionError("Home action failed");
            awaitAway();SystemClock.sleep(450);
            launch();await("Send ↑");
            // A fresh unknown request without a configured gateway must not open
            // either a stale developer consent or an automatic provider fallback.
            setComposer("Explain rainbows");tap("Send ↑");
            awaitContains("AI is not connected yet");
            assertAbsent("Send to development AI?",550);
            assertAbsent("Send to cloud AI?",100);

            stage="private state and network";
            for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
                String value=String.valueOf(entry.getValue());
                if(value.contains(KEY)||value.contains(BASE)||value.contains(MODEL))
                    throw new AssertionError("Ephemeral development fixture persisted");
            }
            long txEnd=traffic(true),rxEnd=traffic(false);
            boolean counted=txStart>=0&&rxStart>=0&&txEnd>=0&&rxEnd>=0;
            if(counted&&(txStart!=txEnd||rxStart!=rxEnd))
                throw new AssertionError("App UID network counters changed during no-send test");
            result.putString("stream","PHONEI_DEV_PROVIDER_PASS installed_flag=true manual_model=true review_cancel=true pause_cleared=true uidTraffic="+(counted?"UNCHANGED":"UNAVAILABLE")+"\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            // No window dumps, screenshots, credential values, or stack messages.
            result.putString("stream","PHONEI_DEV_PROVIDER_FAIL stage="+stage+" type="+failure.getClass().getSimpleName()+" composer="+composerOutcome+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }

    private long traffic(boolean tx){
        int uid=getTargetContext().getApplicationInfo().uid;
        if(uid!=android.os.Process.myUid())return TrafficStats.UNSUPPORTED;
        try{return tx?TrafficStats.getUidTxBytes(uid):TrafficStats.getUidRxBytes(uid);}
        catch(RuntimeException ignored){return TrafficStats.UNSUPPORTED;}
    }
    private void launch(){
        getTargetContext().startActivity(new Intent(Intent.ACTION_MAIN)
            .setClassName(APP,"com.phonei.app.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP));
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){if(APP.equals(packageName()))return;SystemClock.sleep(120);}
        throw new AssertionError("Target app did not open");
    }
    private void awaitAway(){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            String current=packageName();
            if(!current.isEmpty()&&!APP.equals(current))return;
            SystemClock.sleep(120);
        }
        throw new AssertionError("App did not leave foreground");
    }
    private AccessibilityNodeInfo root(){return SmokeUiRoots.interactiveRoot(ui,APP);}
    private String packageName(){
        AccessibilityNodeInfo r=ui.getRootInActiveWindow();return r==null||r.getPackageName()==null?"":r.getPackageName().toString();
    }
    private static boolean label(CharSequence value,String expected){
        if(value==null)return false;
        String s=value.toString().toLowerCase(Locale.ROOT),e=expected.toLowerCase(Locale.ROOT);
        return s.equals(e)||s.startsWith(e+", ");
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node,String expected,boolean editable){
        if(node==null)return null;
        if(node.isVisibleToUser()&&(!editable||node.isEditable())&&
            (label(node.getText(),expected)||label(node.getContentDescription(),expected)||label(node.getHintText(),expected)))return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo found=find(node.getChild(i),expected,editable);if(found!=null)return found;
        }
        return null;
    }
    private static AccessibilityNodeInfo firstField(AccessibilityNodeInfo node){
        if(node==null)return null;
        if(node.isVisibleToUser()&&node.isEditable())return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo found=firstField(node.getChild(i));if(found!=null)return found;
        }
        return null;
    }
    private static boolean contains(AccessibilityNodeInfo node,String expected){
        if(node==null)return false;
        if(node.getText()!=null&&node.getText().toString().contains(expected))return true;
        if(node.getContentDescription()!=null&&node.getContentDescription().toString().contains(expected))return true;
        for(int i=0;i<node.getChildCount();i++)if(contains(node.getChild(i),expected))return true;
        return false;
    }
    private void await(String expected){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(find(root(),expected,false)!=null)return;SystemClock.sleep(130);
        }
        throw new AssertionError("Expected control missing");
    }
    private void awaitContains(String expected){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(contains(root(),expected))return;SystemClock.sleep(130);
        }
        throw new AssertionError("Expected review text missing");
    }
    private void assertAbsent(String expected,long duration){
        long until=SystemClock.uptimeMillis()+duration;
        while(SystemClock.uptimeMillis()<until){
            if(find(root(),expected,false)!=null)throw new AssertionError("Unexpected review");
            SystemClock.sleep(90);
        }
    }
    private static boolean click(AccessibilityNodeInfo node){
        for(AccessibilityNodeInfo n=node;n!=null;n=n.getParent())
            if(n.isEnabled()&&n.isClickable()&&n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true;
        return false;
    }
    private void tap(String expected){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(click(find(root(),expected,false)))return;SystemClock.sleep(130);
        }
        throw new AssertionError("Could not click expected control");
    }
    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo node){
        if(node==null)return null;
        if(node.isVisibleToUser()&&node.isScrollable())return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo sc=scrollable(node.getChild(i));if(sc!=null)return sc;
        }
        return null;
    }
    private AccessibilityNodeInfo reachable(String expected,boolean editable){
        // Re-query after each bounded accessibility scroll; never click coordinates
        // or guess at a clipped row in the secure credential dialog.
        for(int phase=0;phase<2;phase++)for(int i=0;i<14;i++){
            AccessibilityNodeInfo n=find(root(),expected,editable);
            if(n!=null)return n;
            AccessibilityNodeInfo sc=scrollable(root());
            if(sc==null||!sc.performAction(phase==0?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))break;
            SystemClock.sleep(220);
        }
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo n=find(root(),expected,editable);
            if(n!=null)return n;SystemClock.sleep(130);
        }
        throw new AssertionError("Expected accessible target not reachable");
    }
    private AccessibilityNodeInfo reachableField(String expected){return reachable(expected,true);}
    private void tapReachable(String expected){reachable(expected,false);tap(expected);}
    private static boolean set(AccessibilityNodeInfo target,String value){
        if(target==null)return false;
        Bundle b=new Bundle();b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,b);
    }
    private void setNamed(String expected,String value,boolean password){
        AccessibilityNodeInfo target=reachableField(expected);
        if(password&&!target.isPassword())throw new AssertionError("Password field not marked as password");
        if(!set(target,value))throw new AssertionError("Could not enter synthetic field");
        SystemClock.sleep(220);target=reachableField(expected);
        if(!password&&(target.getText()==null||!value.contentEquals(target.getText())))throw new AssertionError("Synthetic field changed");
    }
    private void setComposer(String value){
        long until=SystemClock.uptimeMillis()+WAIT;
        composerOutcome="APP_ROOT_UNAVAILABLE";
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo window=root();
            if(window!=null&&window.getPackageName()!=null&&APP.contentEquals(window.getPackageName())){
                AccessibilityNodeInfo target=firstField(window);
                if(target==null){
                    composerOutcome="EDITOR_UNAVAILABLE";
                }else if(!set(target,value)){
                    composerOutcome="ACTION_REJECTED";
                }else{
                    composerOutcome="VALUE_UNCONFIRMED";
                    SystemClock.sleep(180);
                    AccessibilityNodeInfo editor=firstField(root());
                    if(editor!=null&&editor.getText()!=null&&value.contentEquals(editor.getText())){
                        composerOutcome="VALUE_CONFIRMED";
                        return;
                    }
                }
            }
            SystemClock.sleep(120);
        }
        throw new AssertionError("Could not enter synthetic composer text");
    }
    private String shell(String command)throws Exception{
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command));
            ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] bytes=new byte[1024];int count;
            while((count=in.read(bytes))!=-1)out.write(bytes,0,count);
            return out.toString("UTF-8");
        }
    }
}
