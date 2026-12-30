package com.phonei.emulator;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.WeakHashMap;

/** Actual native controls and Activity lifecycle; only on a freshly prepared QEMU development app. */
public final class PhoneiCoreLifecycleSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev", MAIN="com.phonei.app.MainActivity";
    private static final String PRIVATE_RESULT="7+11 = 18", SAVED_RESULT="9+13 = 22";
    private static final String DRAFT="Lifecycle draft 🙂 keep";
    private static final int ANCHOR=2, FOCUS=8;
    private static final long WAIT=16000;
    private Bundle args;
    private UiAutomation ui;
    private String stage="guards";
    private final StringBuilder backgroundTrace=new StringBuilder();

    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);args=arguments;start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        Application app=null;
        Probe probe=new Probe();
        boolean rotate=false,pass=false;
        String phase=args==null?"":args.getString("phase","");
        try{
            ui=getUiAutomation();
            Context target=getTargetContext();
            if(args==null||!"yes".equals(args.getString("disposable"))||
                !("foreground".equals(phase)||"cold".equals(phase))||
                !APP.equals(target.getPackageName())||
                (target.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0||
                !("1".equals(shell("getprop ro.kernel.qemu").trim())||
                  "1".equals(shell("getprop ro.boot.qemu").trim())))throw new AssertionError();
            app=(Application)target.getApplicationContext();
            app.registerActivityLifecycleCallbacks(probe);
            SharedPreferences prefs=target.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
            if("foreground".equals(phase)){
                stage="seed";
                if(!prefs.getAll().isEmpty()||!prefs.edit().putString("language","English")
                    .putString("mode","Offline").putBoolean("tts",false).commit())throw new AssertionError();
                rotate=true;
                if(!ui.setRotation(UiAutomation.ROTATION_FREEZE_0))throw new AssertionError();
                verifyForeground(probe,prefs);
            }else verifyCold(probe,prefs);
            pass=true;
        }catch(Throwable failure){
            result.putString("stream","PHONEI_CORE_LIFECYCLE_FAIL stage="+stage+
                " type="+failure.getClass().getSimpleName()+"\n");
        }finally{
            if(app!=null)app.unregisterActivityLifecycleCallbacks(probe);
            if(rotate&&!ui.setRotation(UiAutomation.ROTATION_UNFREEZE)){
                pass=false;result.putString("stream","PHONEI_CORE_LIFECYCLE_FAIL stage=cleanup type=AssertionError\n");
            }
        }
        if(pass)result.putString("stream","PHONEI_CORE_LIFECYCLE_PASS phase="+phase+
            " pid="+android.os.Process.myPid()+"\n");
        if(backgroundTrace.length()>0)result.putString("stream",result.getString("stream","")+backgroundTrace);
        finish(pass?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
    }

    private void verifyForeground(Probe probe,SharedPreferences prefs)throws Exception{
        stage="cold-launch";
        launch();await("Menu");await("Send ↑");
        waitFor(()->probe.created==1&&probe.resumed&&probe.orientation==Configuration.ORIENTATION_PORTRAIT);
        assertNoReplay();
        send("calculate 7+11");reveal(PRIVATE_RESULT);
        if(prefs.contains("currentChat")||prefs.contains("history"))throw new AssertionError();

        stage="rotate-draft";
        setEditor(DRAFT,true);
        rotate(probe,UiAutomation.ROTATION_FREEZE_90,Configuration.ORIENTATION_LANDSCAPE);
        requireEditor(DRAFT,true);
        reveal(PRIVATE_RESULT);
        if(prefs.contains("currentChat")||prefs.contains("history"))throw new AssertionError();

        // Keep the landscape interop gate and independently exercise a
        // portrait Home round trip with a settled orientation.
        verifyBackground(probe,prefs,"landscape",Configuration.ORIENTATION_LANDSCAPE);
        stage="rotate-draft-return-portrait";
        rotate(probe,UiAutomation.ROTATION_FREEZE_0,Configuration.ORIENTATION_PORTRAIT);
        requireEditor(DRAFT,false);reveal(PRIVATE_RESULT);
        verifyBackground(probe,prefs,"portrait",Configuration.ORIENTATION_PORTRAIT);

        stage="nav-open-settings";
        click("Menu");click("Settings");awaitHeading("Settings");
        stage="nav-open-memory";
        click("Memory & learning");awaitHeading("Memory & learning");historySwitch(false);
        stage="nav-rotate-memory";
        rotate(probe,UiAutomation.ROTATION_FREEZE_90,Configuration.ORIENTATION_LANDSCAPE);
        awaitHeading("Memory & learning");historySwitch(false);
        stage="nav-enable-history";
        click("Keep chat history on this device");
        waitFor(()->prefs.getBoolean("historyEnabled",false));
        historySwitch(true);
        if(prefs.getString("currentChat","").contains("7+11"))throw new AssertionError();
        stage="nav-back-to-settings";
        click("Back");awaitHeading("Settings");
        stage="nav-back-to-chat";
        click("Back");await("Menu");await("Send ↑");
        requireEditor(DRAFT,false);reveal(PRIVATE_RESULT);
        stage="nav-rotate-chat-after-consent";
        rotate(probe,UiAutomation.ROTATION_FREEZE_0,Configuration.ORIENTATION_PORTRAIT);
        requireEditor(DRAFT,false);reveal(PRIVATE_RESULT);

        stage="post-consent";
        send("calculate 9+13");reveal(SAVED_RESULT);
        waitFor(()->prefs.getString("currentChat","").contains(SAVED_RESULT));
        assertPersistedBoundary(prefs);

        stage="rotate-pending-review";
        send("Open settings");await("Open system settings");await("Allow once");
        // Never approve. Rotation must dismiss the review rather than replay it.
        rotate(probe,UiAutomation.ROTATION_FREEZE_90,Configuration.ORIENTATION_LANDSCAPE);
        await("Send ↑");assertNoReplay();reveal(SAVED_RESULT);assertPersistedBoundary(prefs);
    }

    private void verifyBackground(Probe probe,SharedPreferences prefs,String profile,int orientation)throws Exception{
        String base="background-"+profile;
        stage=base+"-ready";
        waitFor(()->probe.resumed&&probe.orientation==orientation&&APP.equals(activePackage()));
        String pid=shell("pidof "+APP).trim();
        if(!Integer.toString(android.os.Process.myPid()).equals(pid))throw new AssertionError();
        int stops=probe.stopped,created=probe.created,destroyed=probe.destroyed;
        int cfg=probe.configDestroyed,geometry=probe.geometryDestroyed,saved=probe.savedCreates;
        int ordinary=probe.ordinaryStops,ordinaryPause=probe.ordinaryPauses,drops=probe.severedConfig;
        int task=probe.taskId,taskChanges=probe.taskChanges;
        String launcher=launcher();
        stage=base+"-home";
        if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))throw new AssertionError();
        stage=base+"-launcher";
        waitFor(()->launcher.equals(activePackage()));
        Rect launcherBounds=new Rect();
        AccessibilityNodeInfo launcherRoot=ui.getRootInActiveWindow();
        if(launcherRoot!=null&&launcher.equals(String.valueOf(launcherRoot.getPackageName())))
            launcherRoot.getBoundsInScreen(launcherBounds);
        boolean launcherPortrait=launcherBounds.width()>0&&launcherBounds.height()>launcherBounds.width();
        stage=base+"-stopped";
        waitFor(()->!probe.resumed&&probe.stopped>stops);
        stage=base+"-reopen";
        launch();waitFor(()->probe.resumed);
        stage=base+"-draft";
        await("Menu");await("Send ↑");requireEditor(DRAFT,false);
        // The visible native editor and main-thread barrier let the relaunch
        // callbacks settle; this is not a second launch or a retry.
        runOnMainSync(()->{});
        stage=base+"-same-process";
        boolean samePid=pid.equals(shell("pidof "+APP).trim());
        int births=probe.created-created,deaths=probe.destroyed-destroyed,config=probe.configDestroyed-cfg;
        int geometryChanges=probe.geometryDestroyed-geometry,bundles=probe.savedCreates-saved;
        int ordinaryStops=probe.ordinaryStops-ordinary,ordinaryPauses=probe.ordinaryPauses-ordinaryPause;
        int privateDrops=probe.severedConfig-drops;
        boolean sameTask=task==probe.taskId&&taskChanges==probe.taskChanges;
        backgroundTrace.append("PHONEI_CORE_LIFECYCLE_BACKGROUND profile=").append(profile)
            .append(" births=").append(births).append(" deaths=").append(deaths)
            .append(" config=").append(config).append(" geometry=").append(geometryChanges)
            .append(" saved=").append(bundles).append(" ordinaryStops=").append(ordinaryStops)
            .append(" ordinaryPauses=").append(ordinaryPauses).append(" privateDrops=").append(privateDrops)
            .append(" launcherPortrait=").append(launcherPortrait).append(" samePid=").append(samePid)
            .append(" sameTask=").append(sameTask).append('\n');
        if(!samePid||!sameTask)throw new AssertionError();
        stage=base+"-configuration-classification";
        boolean recreated=births!=0||deaths!=0;
        if(recreated){
            // Only observed framework geometry/configuration replacement is legal here.
            // The portrait scenario remains strict same-instance. Never accept an
            // ordinary destroy, a new task, a process restart or a cold creation.
            if(!"landscape".equals(profile)||births<=0||births!=deaths||
                config!=deaths||bundles!=births||!(geometryChanges>0||launcherPortrait)||
                privateDrops<0||privateDrops>config||
                (privateDrops>0&&ordinaryStops==0&&ordinaryPauses==0))throw new AssertionError();
        }else if(config!=0||bundles!=0||privateDrops!=0)throw new AssertionError();
        stage=base+"-orientation";
        if(probe.orientation!=orientation)throw new AssertionError();
        stage=base+"-privacy";
        if(!recreated||privateDrops==0)reveal(PRIVATE_RESULT);
        else{
            // An ordinary background boundary burned foreground-only transfer.
            // Empty welcome proves no display rows, including offscreen old chat.
            reveal("Hey, how can I help?");awaitHeading("Hey, how can I help?");
            reveal("Control my phone");
            if(find(root(),"Actions")!=null||find(root(),PRIVATE_RESULT)!=null)throw new AssertionError();
        }
        stage=base+"-quiet";
        assertNoReplay();
        if(prefs.contains("currentChat")||prefs.contains("history"))throw new AssertionError();
        if(recreated&&privateDrops>0){
            // Restore only a new fixture for the later independent consent test,
            // AFTER proving the old history was discarded and the unsent draft survived.
            stage=base+"-fresh-local-fixture";
            send("calculate 7+11");reveal(PRIVATE_RESULT);setEditor(DRAFT,true);
            if(prefs.contains("currentChat")||prefs.contains("history"))throw new AssertionError();
        }
    }

    private void verifyCold(Probe probe,SharedPreferences prefs)throws Exception{
        stage="cold-persistence";
        assertPersistedBoundary(prefs);
        launch();await("Menu");await("Send ↑");
        waitFor(()->probe.created==1&&probe.resumed);
        reveal(SAVED_RESULT);
        if(find(root(),PRIVATE_RESULT)!=null)throw new AssertionError();
        AccessibilityNodeInfo composer=editable(root());
        if(composer==null||(!composer.isShowingHintText()&&composer.getText()!=null&&composer.getText().length()!=0))
            throw new AssertionError();
        assertNoReplay();
    }

    private void assertPersistedBoundary(SharedPreferences prefs){
        String current=prefs.getString("currentChat","");
        if(!prefs.getBoolean("historyEnabled",false)||!current.contains(SAVED_RESULT)||current.contains("7+11"))
            throw new AssertionError();
    }

    private void assertNoReplay(){
        long deadline=SystemClock.uptimeMillis()+1300;
        do{
            AccessibilityNodeInfo r=root();
            if(r==null||find(r,"Allow once")!=null||find(r,"Stop")!=null||
                find(r,"Review next step")!=null)throw new AssertionError();
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<deadline);
    }
    private void rotate(Probe probe,int setting,int orientation){
        int originalCreated=probe.created,originalDestroyed=probe.destroyed;
        if(!ui.setRotation(setting))throw new AssertionError();
        waitFor(()->probe.created>originalCreated&&probe.destroyed>originalDestroyed&&
            probe.orientation==orientation&&probe.resumed&&APP.equals(activePackage()));
    }
    private void launch()throws Exception{
        String result=shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n "+APP+"/"+MAIN);
        if(!result.contains("Status: ok")||result.contains("Error:")||result.contains("Exception"))throw new AssertionError();
        waitFor(()->APP.equals(activePackage()));
    }
    private String launcher()throws Exception{
        String result=shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME");
        String resolved="";
        for(String line:result.split("\n")){
            String component=line.trim();
            if(component.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))resolved=component.substring(0,component.indexOf('/'));
        }
        if(resolved.isEmpty()||APP.equals(resolved)||"android".equals(resolved))throw new AssertionError();
        return resolved;
    }
    private String activePackage(){
        AccessibilityNodeInfo n=ui.getRootInActiveWindow();
        return n==null?"":String.valueOf(n.getPackageName());
    }
    private AccessibilityNodeInfo root(){
        AccessibilityNodeInfo n=ui.getRootInActiveWindow();
        return n!=null&&APP.equals(String.valueOf(n.getPackageName()))?n:null;
    }
    private void send(String value){setEditor(value,false);click("Send ↑");}
    private void setEditor(String value,boolean select){
        waitFor(()->editable(root())!=null);
        AccessibilityNodeInfo n=editable(root());
        if(n==null||n.isPassword())throw new AssertionError();
        Bundle edit=new Bundle();edit.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
        if(!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,edit))throw new AssertionError();
        requireEditor(value,false);
        if(select){
            n=editable(root());if(n==null)throw new AssertionError();
            Bundle selection=new Bundle();
            selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,ANCHOR);
            selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,FOCUS);
            if(!n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION,selection))throw new AssertionError();
            requireEditor(value,true);
        }
    }
    private void requireEditor(String value,boolean selection){
        waitFor(()->{
            AccessibilityNodeInfo n=editable(root());
            return n!=null&&!n.isPassword()&&n.getText()!=null&&value.contentEquals(n.getText())&&
                (!selection||(n.getTextSelectionStart()==ANCHOR&&n.getTextSelectionEnd()==FOCUS));
        });
    }
    private void await(String label){waitFor(()->find(root(),label)!=null);}
    private void awaitHeading(String label){
        waitFor(()->{
            AccessibilityNodeInfo n=find(root(),label);
            return n!=null&&n.isHeading()&&n.getText()!=null&&label.contentEquals(n.getText());
        });
    }
    private void historySwitch(boolean checked){
        String label="Keep chat history on this device";reveal(label);
        waitFor(()->{
            AccessibilityNodeInfo n=find(root(),label);
            return n!=null&&n.isCheckable()&&n.isChecked()==checked;
        });
    }
    private void click(String label){
        reveal(label);
        waitFor(()->{
            for(AccessibilityNodeInfo n=find(root(),label);n!=null;n=n.getParent())
                if(n.isVisibleToUser()&&n.isEnabled()&&n.isClickable()&&n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true;
            return false;
        });
    }
    private void reveal(String label){
        long deadline=SystemClock.uptimeMillis()+WAIT;
        int phase=0,attempts=0;
        while(SystemClock.uptimeMillis()<deadline){
            AccessibilityNodeInfo r=root();
            if(find(r,label)!=null)return;
            AccessibilityNodeInfo s=scrollable(r);
            if(s!=null&&phase<2){
                int action=phase==0?AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD:AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                if(!s.performAction(action)||++attempts>=8){phase++;attempts=0;}
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError();
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo n,String label){
        if(n==null)return null;
        CharSequence description=n.getContentDescription();
        // Android may expose the card as a single screen-reader-focusable node,
        // not as its separate title TextView. Match the one exact combined label.
        boolean groupedMemory="Memory & learning".equals(label)&&description!=null&&
            "Memory & learning, Local chats and adaptive preferences".contentEquals(description);
        if(n.isVisibleToUser()&&((n.getText()!=null&&label.contentEquals(n.getText()))||
            (description!=null&&label.contentEquals(description))||groupedMemory))return n;
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo m=find(n.getChild(i),label);if(m!=null)return m;}
        return null;
    }
    private static AccessibilityNodeInfo editable(AccessibilityNodeInfo n){
        if(n==null)return null;
        if(n.isVisibleToUser()&&n.isEditable())return n;
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo m=editable(n.getChild(i));if(m!=null)return m;}
        return null;
    }
    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo n){
        if(n==null)return null;
        if(n.isVisibleToUser()&&n.isScrollable())return n;
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo m=scrollable(n.getChild(i));if(m!=null)return m;}
        return null;
    }
    private interface Condition{boolean met();}
    private static void waitFor(Condition condition){
        long deadline=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<deadline){if(condition.met())return;SystemClock.sleep(100);}
        throw new AssertionError();
    }
    private String shell(String command)throws Exception{
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))){
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[1024];int size;
            while((size=in.read(buf))!=-1){if(out.size()+size>65536)throw new AssertionError();out.write(buf,0,size);}
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    // Android-delivered callbacks, never holding an Activity (or invoking an app test hook).
    private static final class Probe implements Application.ActivityLifecycleCallbacks{
        volatile int created,destroyed,stopped,orientation,configDestroyed,geometryDestroyed,savedCreates,
            ordinaryStops,ordinaryPauses,severedConfig,taskChanges;
        volatile int taskId=-1;
        volatile boolean resumed;
        // Weak keys only; record classification of callbacks, never hold a destroyed Activity.
        private final WeakHashMap<Activity,Boolean> eligible=new WeakHashMap<>();
        private boolean target(Activity a){return MAIN.equals(a.getClass().getName());}
        public void onActivityCreated(Activity a,Bundle b){
            if(target(a)){
                created++;if(b!=null)savedCreates++;
                if(taskId!=-1&&taskId!=a.getTaskId())taskChanges++;
                taskId=a.getTaskId();eligible.put(a,false);
            }
        }
        public void onActivityStarted(Activity a){}
        public void onActivityResumed(Activity a){
            if(target(a)){eligible.put(a,true);orientation=a.getResources().getConfiguration().orientation;resumed=true;}
        }
        public void onActivityPaused(Activity a){
            if(target(a)){resumed=false;if(!a.isChangingConfigurations()){ordinaryPauses++;eligible.put(a,false);}}
        }
        public void onActivityStopped(Activity a){
            if(target(a)){stopped++;if(!a.isChangingConfigurations()){ordinaryStops++;eligible.put(a,false);}}
        }
        public void onActivitySaveInstanceState(Activity a,Bundle b){}
        public void onActivityDestroyed(Activity a){
            if(target(a)){
                destroyed++;
                if(a.isChangingConfigurations()){
                    configDestroyed++;
                    int geometry=ActivityInfo.CONFIG_ORIENTATION|ActivityInfo.CONFIG_SCREEN_SIZE|ActivityInfo.CONFIG_SCREEN_LAYOUT;
                    if((a.getChangingConfigurations()&geometry)!=0)geometryDestroyed++;
                    if(!Boolean.TRUE.equals(eligible.get(a)))severedConfig++;
                }
                eligible.remove(a);
            }
        }
    }
}
