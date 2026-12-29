package com.phonei.emulator;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.ParcelFileDescriptor;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

/** Opt-in, disposable emulator only. Seeds synthetic preference fixtures in a cleared dev
 * package and checks installed production methods/UI across host-driven force-stop boundaries.
 * Does not launch any device action, send, schedule a reminder, post or deliver a notification.
 */
public final class RoutineStorageSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev", PREFIX="com.phonei.app.";
    private static final String ALIAS="qa isolated routine", TARGET="Open settings; Open calculator";
    private static final UUID ROUTE=new UUID(6,1), RUN=new UUID(6,2), REMINDER=new UUID(6,3), GENERATION=new UUID(6,4);
    private static final String ROUTES="{\""+ALIAS+"\":\""+TARGET+"\"}";
    private static final String META="{\""+ALIAS+"\":{\"id\":\""+ROUTE+"\",\"revision\":1}}";
    private static final String MARKER="1|"+RUN+"|"+ROUTE+"|1|1|OUTCOME_UNKNOWN";
    private static final String CHECKPOINT="routineCheckpoint", LEDGER="routineReminderLedger", SENTINEL="qaRoutineStorageSentinel";
    private static final long DUE=1_700_000_000_000L; // Synthetic clock passed only to pure claim methods.
    private static final String ARMED="1|2|1\n1|"+REMINDER+"|"+ROUTE+"|"+GENERATION+"|1|"+DUE+"|ARMED";
    private Bundle arguments;
    private SharedPreferences prefs;
    private int checks;
    @Override public void onCreate(Bundle args){super.onCreate(args);arguments=args;start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            check(arguments!=null&&"yes".equals(arguments.getString("disposable")),"explicit disposable fixture argument");
            check(APP.equals(getTargetContext().getPackageName()),"dev target only");
            check((getTargetContext().getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)!=0,"debuggable package only");
            String hw=Build.HARDWARE.toLowerCase(Locale.ROOT);
            check((hw.contains("ranchu")||hw.contains("goldfish"))
                &&("1".equals(qemuProperty("ro.kernel.qemu"))||"1".equals(qemuProperty("ro.boot.qemu"))),"Android emulator only");
            prefs=getTargetContext().getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
            String profile=arguments.getString("profile",""),phase=arguments.getString("phase","");
            check(profile.matches("checkpoint-type|routes-type|routes-json|meta-type|meta-json|ledger-type|routine-restart|reminder-restart"),"known profile");
            if("seed".equals(phase))seed(profile);
            else{
                check(profile.equals(prefs.getString(SENTINEL,"")),"matching synthetic fixture and seed");
                if("verify".equals(phase))verify(profile);
                else if("claim".equals(phase)&&"reminder-restart".equals(profile))claim();
                else if("cancelled".equals(phase)&&("checkpoint-type".equals(profile)||"routine-restart".equals(profile)||"reminder-restart".equals(profile)))afterCancel(profile);
                else throw new AssertionError("Unknown or out-of-order phase");
            }
            result.putString("stream","\nPHONEI_ROUTINE_STORAGE_PASS profile="+profile+" phase="+phase+" checks="+checks+"\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable error){
            // Fixture is synthetic; report only fixed assertion or exception type, never prefs/UI dumps.
            String detail=error instanceof AssertionError?String.valueOf(error.getMessage()):error.getClass().getSimpleName();
            result.putString("stream","\nPHONEI_ROUTINE_STORAGE_FAIL "+detail+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
    private void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
    private String qemuProperty(String key)throws Exception{
        if(!"ro.kernel.qemu".equals(key)&&!"ro.boot.qemu".equals(key))throw new AssertionError("Invalid emulator property");
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation().executeShellCommand("getprop "+key));
            ByteArrayOutputStream output=new ByteArrayOutputStream()){
            byte[] chunk=new byte[16];int n;
            while((n=in.read(chunk))!=-1){
                if(output.size()+n>32)throw new AssertionError("Unexpected emulator property length");
                output.write(chunk,0,n);
            }
            return new String(output.toByteArray(),StandardCharsets.US_ASCII).trim();
        }
    }
    private void seed(String profile){
        check(prefs.getAll().isEmpty(),"requires freshly cleared test data");
        SharedPreferences.Editor edit=prefs.edit().putString(SENTINEL,profile).putString("language","English")
            .putString("routes",ROUTES).putString("routineMeta",META).putString(LEDGER,"1|1|0");
        if(!profile.equals("ledger-type")&&!profile.equals("reminder-restart"))edit.putString(CHECKPOINT,MARKER);
        switch(profile){
            case "checkpoint-type":edit.putInt(CHECKPOINT,17);break;
            case "routes-type":edit.putBoolean("routes",true);break;
            case "routes-json":edit.putString("routes","{");break;
            case "meta-type":edit.putInt("routineMeta",9);break;
            case "meta-json":edit.putString("routineMeta","{");break;
            case "ledger-type":edit.putBoolean(LEDGER,true);break;
            case "reminder-restart":edit.putString(LEDGER,ARMED);break;
            default:break;
        }
        check(edit.commit(),"synthetic SharedPreferences committed");
    }
    private Activity launch() {
        Intent launch=new Intent(Intent.ACTION_MAIN).setClassName(APP,PREFIX+"MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity activity=startActivitySync(launch);
        waitForIdleSync();
        waitLabel("Send ↑");
        return activity;
    }
    private void verify(String profile) throws Exception{
        // Snapshot three synthetic definitions before cold-launch, to catch unintended clearing/writes.
        Map<String,?> original=prefs.getAll();
        Activity activity=launch();
        Object workflow=onMain(()->field(activity,"workflow"));
        check(ROUTES.equals(prefs.getAll().get("routes"))||profile.startsWith("routes-"),"valid route preserved");
        check(META.equals(prefs.getAll().get("routineMeta"))||profile.startsWith("meta-"),"valid metadata preserved");
        if("checkpoint-type".equals(profile)){
            check(workflow==null&&!prefs.contains(CHECKPOINT),"invalid marker cleared without workflow");
            check("1|1|0".equals(prefs.getString(LEDGER,"")),"unrelated ledger preserved");
            check(onMain(()->call(store(),"recoverRoutine",new Class<?>[0]))==null,"invalid marker stays absent");
            return;
        }
        if(profile.startsWith("routes-")||profile.startsWith("meta-")){
            check(workflow==null&&MARKER.equals(prefs.getString(CHECKPOINT,"")),"unreadable definitions preserve valid marker without replay");
            onMain(()->{
                Object store=store();
                check(call(store,"recoverRoutine",new Class<?>[0])==null,"recovery disabled");
                check(call(store,"startRoutine",new Class<?>[]{String.class},ALIAS)==null,"cannot begin while storage unreadable");
                Object result=call(store,"saveRoute",new Class<?>[]{String.class,String.class,String.class},
                    "qa different routine",null,TARGET);
                check("STORAGE_ERROR".equals(String.valueOf(result)),"cannot overwrite unreadable route collection");
                check(Boolean.FALSE.equals(call(store,"removeRoute",new Class<?>[]{String.class},ALIAS)),"cannot delete on unreadable collection");
                check(Boolean.FALSE.equals(call(store,"resetInvalidReminderLedger",new Class<?>[0])),"cannot reset unrelated ledger on unreadable definitions");
                return null;
            });
            for(String key:new String[]{"routes","routineMeta",CHECKPOINT,LEDGER,SENTINEL})
                check(java.util.Objects.equals(original.get(key),prefs.getAll().get(key)),"synthetic definition unchanged: "+key);
            return;
        }
        if("ledger-type".equals(profile)){
            check(workflow==null,"invalid ledger did not start workflow");
            onMain(()->{
                Object store=store();
                check(call(store,"savedReminders",new Class<?>[0])==null,"wrong-type ledger rejected");
                check(Boolean.TRUE.equals(call(store,"resetInvalidReminderLedger",new Class<?>[0])),"explicit invalid-ledger reset succeeds");
                Object restored=call(store,"savedReminders",new Class<?>[0]);
                check(restored instanceof Map&&((Map<?,?>)restored).isEmpty(),"reset has no generations");
                return null;
            });
            check("1|1|0".equals(prefs.getString(LEDGER,"")),"durable empty ledger");
            return;
        }
        if("routine-restart".equals(profile)){
            check(workflow!=null&&MARKER.equals(prefs.getString(CHECKPOINT,"")),"cold restored marker");
            onMain(()->{
                check(Boolean.TRUE.equals(call(workflow,"awaiting",new Class<?>[0])),"uncertain step waits for result");
                check(call(workflow,"next",new Class<?>[0])==null,"no runnable next command");
                return null;
            });
            waitLabel("Step succeeded · continue");waitLabel("Step failed · stop");
            // Use only Cancel on the visible app card. Never click a review/allow/result-success action.
            tapLabel("Cancel routine");
            waitForIdleSync();
            check(onMain(()->field(activity,"workflow"))==null&&!prefs.contains(CHECKPOINT),"visible cancel durably removes marker");
            waitLabel("Send ↑");
            return;
        }
        check("reminder-restart".equals(profile)&&workflow==null,"reminder restart does not run routine");
        onMain(()->{
            Object store=store(),reminder=reminder(store);
            check("CLAIMED".equals(String.valueOf(field(reminder,"state"))),"claim survived real process stop");
            check(!canPost(reminder),"restored claim lost live permit");
            check(claim(reminder)==reminder,"duplicate callback yields unchanged restored record");
            check(call(reminder,"recordPost",new Class<?>[]{UUID.class,boolean.class},GENERATION,true)==reminder,"restored claim cannot fabricate post");
            check(Boolean.FALSE.equals(call(store,"replaceReminder",new Class<?>[]{type("RoutineReminder"),type("RoutineReminder")},reminder,reminder)),"duplicate change rejected");
            Object cancelled=call(reminder,"cancel",new Class<?>[0]);
            // Persist only the synthetic record's cancellation; do not invoke OS cancel/alarm APIs.
            check(Boolean.TRUE.equals(call(store,"replaceReminder",new Class<?>[]{type("RoutineReminder"),type("RoutineReminder")},reminder,cancelled)),"synthetic cancellation committed");
            return null;
        });
        check(prefs.getString(LEDGER,"").endsWith("|CANCELLED"),"cancelled generation persisted");
    }
    private void claim()throws Exception{
        // No Activity, AlarmManager, receiver, notification, or device action is invoked.
        check(ARMED.equals(prefs.getString(LEDGER,"")),"fixture starts with exact armed generation");
        onMain(()->{
            Object store=store(),before=reminder(store);
            check("ARMED".equals(String.valueOf(field(before,"state"))),"installed ledger state");
            Object after=claim(before);
            check(after!=before&&"CLAIMED".equals(String.valueOf(field(after,"state"))),"live synthetic claim");
            Class<?> r=type("RoutineReminder");
            check(Boolean.TRUE.equals(call(store,"replaceReminder",new Class<?>[]{r,r},before,after)),"single durable reservation");
            check(canPost(after),"only live in-memory claim has permit; no post called");
            check(Boolean.FALSE.equals(call(store,"replaceReminder",new Class<?>[]{r,r},before,after)),"same reservation cannot repeat");
            return null;
        });
        check(prefs.getString(LEDGER,"").endsWith("|CLAIMED"),"claim wire committed before process stop");
    }
    private void afterCancel(String profile)throws Exception{
        Activity activity=launch();
        check(onMain(()->field(activity,"workflow"))==null,"restart after cancel has no workflow");
        if("routine-restart".equals(profile)||"checkpoint-type".equals(profile)){
            check(!prefs.contains(CHECKPOINT),"cleared checkpoint remains absent");
        }else{
            onMain(()->{
                Object reminder=reminder(store());
                check("CANCELLED".equals(String.valueOf(field(reminder,"state"))),"cancelled ledger survives restart");
                check(claim(reminder)==reminder&&!canPost(reminder),"late duplicate cannot revive cancelled generation");
                return null;
            });
        }
    }
    private Object store()throws Exception{
        Constructor<?> c=type("LocalStore").getDeclaredConstructor(Context.class);c.setAccessible(true);
        return c.newInstance(getTargetContext());
    }
    private Object reminder(Object store)throws Exception{
        Object reminder=call(store,"findReminder",new Class<?>[]{UUID.class,UUID.class},REMINDER,GENERATION);
        check(reminder!=null,"synthetic reminder present");return reminder;
    }
    private Object claim(Object reminder)throws Exception{
        return call(reminder,"claim",new Class<?>[]{UUID.class,UUID.class,UUID.class,long.class,long.class,boolean.class},
            REMINDER,GENERATION,ROUTE,1L,DUE,true);
    }
    private boolean canPost(Object reminder)throws Exception{
        return Boolean.TRUE.equals(call(reminder,"canPost",new Class<?>[]{UUID.class,UUID.class,long.class,long.class,boolean.class},
            GENERATION,ROUTE,1L,DUE,true));
    }
    private Class<?> type(String name)throws Exception{
        return Class.forName(PREFIX+name,true,getTargetContext().getClassLoader());
    }
    private static Object call(Object target,String name,Class<?>[] params,Object... args)throws Exception{
        Method m=target.getClass().getDeclaredMethod(name,params);m.setAccessible(true);return m.invoke(target,args);
    }
    private static Object field(Object target,String name)throws Exception{
        Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
    }
    private <T> T onMain(Callable<T> action)throws Exception{
        final Object[] result=new Object[1];final Throwable[] error=new Throwable[1];
        runOnMainSync(()->{try{result[0]=action.call();}catch(Throwable failure){error[0]=failure;}});
        if(error[0] instanceof AssertionError)throw (AssertionError)error[0];
        if(error[0]!=null)throw new Exception(error[0]);
        @SuppressWarnings("unchecked") T value=(T)result[0];return value;
    }
    private static boolean matches(CharSequence label,String expected){return label!=null&&expected.contentEquals(label);}
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root,String label){
        if(root==null)return null;
        if(matches(root.getText(),label)||matches(root.getContentDescription(),label))return root;
        for(int i=0;i<root.getChildCount();i++){AccessibilityNodeInfo hit=find(root.getChild(i),label);if(hit!=null)return hit;}
        return null;
    }
    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo root){
        if(root==null)return null;if(root.isScrollable())return root;
        for(int i=0;i<root.getChildCount();i++){AccessibilityNodeInfo hit=scrollable(root.getChild(i));if(hit!=null)return hit;}
        return null;
    }
    private AccessibilityNodeInfo waitLabel(String label){
        UiAutomation ui=getUiAutomation();long until=SystemClock.uptimeMillis()+18000;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(root!=null&&root.getPackageName()!=null&&APP.contentEquals(root.getPackageName())){
                AccessibilityNodeInfo found=find(root,label);if(found!=null&&found.isVisibleToUser())return found;
                AccessibilityNodeInfo scroll=scrollable(root);
                if(scroll!=null)scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            }
            SystemClock.sleep(200);
        }
        throw new AssertionError("Expected visible Phonei label: "+label);
    }
    private void tapLabel(String label){
        AccessibilityNodeInfo node=waitLabel(label);
        for(AccessibilityNodeInfo candidate=node;candidate!=null;candidate=candidate.getParent()){
            if(candidate.isClickable()&&candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;
        }
        throw new AssertionError("Could not select synthetic routine cancel");
    }
}
