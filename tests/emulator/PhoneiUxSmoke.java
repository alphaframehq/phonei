package com.phonei.emulator;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.Instrumentation;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.service.voice.VoiceInteractionService;
import android.content.pm.ApplicationInfo;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.speech.SpeechRecognizer;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.InputDevice;
import android.view.MotionEvent;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Opt-in, synthetic-fixture-only installed app QA. Never invoke on physical/customer devices. */
public final class PhoneiUxSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev";
    private static final String DIR="/data/local/tmp/phonei-qa";
    private static final long WAIT=16000;
    private static final String MIC="android.permission.RECORD_AUDIO";
    private static final String DRAFT="Example task (QA)";
    private Bundle args;
    private UiAutomation ui;
    private String profile;
    private int screenshots;
    private boolean navDiagnostic;
    private long launchElapsedAt;
    private String voiceOutcome="NOT_REQUESTED";

    @Override public void onCreate(Bundle arguments){
        super.onCreate(arguments);args=arguments;start();
    }

    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            ui=getUiAutomation();
            AccessibilityServiceInfo info=ui.getServiceInfo();
            info.flags|=AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            ui.setServiceInfo(info);
            if(!APP.equals(getTargetContext().getPackageName())||
                !("1".equals(shell("getprop ro.kernel.qemu").trim())||"1".equals(shell("getprop ro.boot.qemu").trim())))
                throw new AssertionError("QA requires the isolated Phonei development emulator");
            profile=args==null?"":args.getString("profile","");
            boolean voice=profile.equals("voice-deny")||profile.equals("voice-once");
            boolean capability=profile.equals("voice-capability");
            boolean assistant=profile.equals("assistant-entry");
            boolean background=profile.equals("background-wake");
            boolean session=profile.equals("assistant-session");
            navDiagnostic=args!=null&&"true".equals(args.getString("nav_diagnostic","false"));
            if(navDiagnostic&&(!profile.equals("compact-dark-large-font")||Build.VERSION.SDK_INT<35))
                throw new AssertionError("Navigation diagnostic requires compact dark API35+ emulator");
            if(!localizedProfile()&&!voice&&!capability&&!assistant&&!background&&!session&&!profile.equals("compact-light")&&!profile.equals("compact-dark-large-font")&&
                !profile.equals("expanded-light")&&!profile.equals("expanded-dark-large-font")&&!profile.equals("compact-short-dark-large-font")&&!profile.equals("compact-light-large-font")&&!profile.equals("phone-landscape-dark-large-font"))
                throw new AssertionError("Unknown QA profile");
            Context context=getTargetContext();
            SharedPreferences prefs=context.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
            // The host clears this test app for each profile; never replace existing records.
            if(!prefs.getAll().isEmpty())throw new AssertionError("Fresh emulator app data required");
            SharedPreferences.Editor fixture=prefs.edit().putString("language","English").putString("theme","System");
            if(localizedProfile())seedLanguageFixture(context,fixture);
            if(voice||background)fixture.putString("wakeTemplates",syntheticTemplates());
            if(capability)fixture.putString("voiceLang","English");
            if(!fixture.commit())throw new AssertionError("Could not seed test-only fixture");
            shell("mkdir -p "+DIR);
            launchElapsedAt=SystemClock.elapsedRealtime();
            if(assistant)verifyAssistantEntry();else{
                launch();await(localizedProfile()?localeLabel(5):"Send ↑");
                if(localizedProfile())verifyLocalizedUx();else if(capability)verifyCapabilityCheck();else if(voice)verifyVoice();else if(background)verifyBackgroundWake();else if(session)verifyAssistantSession();else verifyUx();
            }
            report(result,"PHONEI_QA_PASS profile="+profile+" screenshots="+screenshots+" voice="+voiceOutcome);
            finish(Activity.RESULT_OK,result);
        }catch(Throwable error){
            report(result,"PHONEI_QA_FAIL profile="+profile+" "+error);
            finish(Activity.RESULT_CANCELED,result);
        }
    }

    private void verifyUx() throws Exception{
        verifyConfiguration();
        targetBounds("Send ↑");
        verifyInitialNavigation(false);
        checkpoint("home","Send ↑",false);
        if(navDiagnostic)verifySettledHomeNavigation();
        verifyWelcomeEntries();verifyMinimalDrawer();
        requireReadableTarget("Control my phone");
        checkpoint("home-device-target","Control my phone",false);
        openHomeWorkspace("Control my phone");await("Quick controls");
        checkpoint("device","Quick controls",false);
        checkpoint("device-tools","Calculator",false);
        tapReachable("Calculator");await("Open calculator");
        // The native shortcut goes straight to its one-time review, not the chat composer.
        assertAbsent("Replace current draft?",500);assertAbsent("Always allow",500);
        Rect shortcutWindow=new Rect();root().getBoundsInScreen(shortcutWindow);
        noOverlap(new Rect[]{completeExpandedAction("Allow once",shortcutWindow),completeExpandedAction("Cancel",shortcutWindow)});
        checkpoint("phone-shortcut-approval","Allow once",false);
        tap("Cancel");await("Cancelled.");waitPackage(APP);
        await("Control my phone");assertAbsent("Send ↑",500);
        backHome();

        openHomeWorkspace("Research anything");await("Prepare search");
        checkpoint("research","Prepare search",false);
        tapReachable("Read a public page");await("Public HTTPS page");
        checkpoint("research-dialog","Public HTTPS page",false);
        tap("Cancel");requireReadableTarget("Prepare search");backHome();

        openHomeWorkspace("Automate my tasks");await("Teach a command");
        checkpoint("automation","Teach a command",false);
        requireReadableTarget("Manage learned routes");backHome();

        openHomeSettings();await("AI & language");
        checkpoint("settings","AI & language",false);
        if(expandedProfile())checkpoint("expanded-settings-voice","Voice & wake word",false);
        else requireReadableTarget("Voice & wake word");
        // Privacy is the final Settings card. The checkpoint must expose the complete,
        // 48dp actionable card using fresh scroll/touch fallback at every font scale.
        checkpoint("settings-privacy","Permissions & privacy",false);
        backHome();

        tap("Connect AI");await("AI & offline");await("Local commands ready");
        Rect setupWindow=new Rect();root().getBoundsInScreen(setupWindow);
        completeExpandedAction("Choose AI provider",setupWindow); // actual initial dev connect action, before any scroll
        checkpoint("ai-setup","Choose AI provider",false);
        tapReachable("Connect Phonei server");await("Development server");tap("Cancel");
        tapReachable("Return to chat");await("Send ↑");
        setField("Open calculator");
        if(expandedProfile())checkpoint("expanded-composer-draft","Send ↑",false);
        tap("Send ↑");await("Allow once");
        checkpoint("approval","Allow once",false);
        tap("Cancel");await("Send ↑");waitPackage(APP);
        setField(DRAFT);
        // All destinations still work after the first conversation. Navigation must not
        // reset the current chat or silently replace the unsubmitted composer.
        verifyContextualActions();
        String[][] destinations={{"Control my phone","Quick controls"},{"Research anything","Prepare search"},{"Automate my tasks","Teach a command"},{"Settings","AI & language"}};
        for(String[] destination:destinations){
            if("Settings".equals(destination[0]))openHomeSettings();else openHomeWorkspace(destination[0]);
            await(destination[1]);
            if("Control my phone".equals(destination[0])){
                tapReachable("Calculator");await("Open calculator");assertAbsent("Replace current draft?",500);
                tap("Cancel");await("Control my phone");
            }
            tap("Chat");await("Send ↑");
            if(!DRAFT.equals(fieldText()))throw new AssertionError("Chat draft changed after "+destination[0]);
            await("Cancelled.");
        }
        verifyInitialNavigation(true);checkpoint("conversation-return","Send ↑",false);
        if(args!=null&&"true".equals(args.getString("keyboard_check","false")))verifyKeyboardComposer();
    }
    private void verifyKeyboardComposer() throws Exception{
        AccessibilityServiceInfo info=ui.getServiceInfo();
        info.flags|=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;ui.setServiceInfo(info);
        AccessibilityNodeInfo editor=field(root());
        if(editor==null||!editor.performAction(AccessibilityNodeInfo.ACTION_CLICK))throw new AssertionError("Could not focus composer for IME test");
        // Input-method window appearance can precede app inset/layout settlement.
        // Require three consecutive stable, *valid* actual native geometry samples.
        // A consistently clipped control still fails; thresholds are unchanged.
        Rect ime=new Rect(),viewport=new Rect(),lastEditor=new Rect(),lastSend=new Rect();
        boolean observedIme=false;int stable=0,samples=0;
        int minH=Math.round(48*getTargetContext().getResources().getDisplayMetrics().density);
        int minEditorW=Math.round(100*getTargetContext().getResources().getDisplayMetrics().density);
        long limit=SystemClock.uptimeMillis()+8000;
        while(SystemClock.uptimeMillis()<limit){
            Rect currentIme=new Rect(),currentViewport=new Rect(),currentEditor=new Rect(),currentSend=new Rect();
            for(AccessibilityWindowInfo window:ui.getWindows()){
                if(window.getType()==AccessibilityWindowInfo.TYPE_INPUT_METHOD){window.getBoundsInScreen(currentIme);break;}
            }
            AccessibilityNodeInfo current=root();
            AccessibilityNodeInfo currentField=field(current),currentAction=clickableAncestor(find(current,"Send ↑"));
            if(!currentIme.isEmpty())observedIme=true;
            boolean app=current!=null&&APP.equals(String.valueOf(current.getPackageName()));
            if(app){current.getBoundsInScreen(currentViewport);currentViewport.bottom=Math.min(currentViewport.bottom,currentIme.top);}
            if(currentField!=null)currentField.getBoundsInScreen(currentEditor);
            if(currentAction!=null)currentAction.getBoundsInScreen(currentSend);
            boolean valid=app&&!currentIme.isEmpty()&&currentField!=null&&currentAction!=null
                &&currentField.isVisibleToUser()&&currentAction.isVisibleToUser()
                &&currentEditor.width()>=minEditorW&&currentEditor.height()>=minH
                &&currentSend.width()>=minH&&currentSend.height()>=minH
                &&currentViewport.contains(currentEditor)&&currentViewport.contains(currentSend)
                &&!Rect.intersects(currentEditor,currentSend)&&DRAFT.equals(fieldText());
            boolean same=currentIme.equals(ime)&&currentViewport.equals(viewport)
                &&currentEditor.equals(lastEditor)&&currentSend.equals(lastSend);
            stable=valid?(same?stable+1:1):0;samples++;
            ime.set(currentIme);viewport.set(currentViewport);lastEditor.set(currentEditor);lastSend.set(currentSend);
            if(stable>=3)break;
            SystemClock.sleep(140);
        }
        // Numeric synthetic geometry only; never record editor text, keyboard content or window dumps.
        evidence("PHONEI_QA_IME_GEOMETRY "+new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("observed",observedIme).put("stableValidSamples",stable).put("samples",samples)
            .put("imeTopPx",ime.top).put("viewportBottomPx",viewport.bottom)
            .put("editorHeightPx",lastEditor.height()).put("sendHeightPx",lastSend.height()).put("requiredHeightPx",minH));
        if(!observedIme)throw new AssertionError("Actual software keyboard window not observed; IME test unavailable");
        if(stable<3)throw new AssertionError("Actual IME geometry never settled safely: editor="+lastEditor+" send="+lastSend+" viewport="+viewport);
        // Retain independent exact native bounds assertions on the final active tree.
        Rect edit=visibleBounds(field(root()),viewport,100,48,"composer above IME");
        Rect send=completeExpandedAction("Send ↑",viewport);
        noOverlap(new Rect[]{edit,send});
        if(!DRAFT.equals(fieldText()))throw new AssertionError("Keyboard changed draft");
        if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))throw new AssertionError("Could not dismiss IME");
        await("Menu");verifyInitialNavigation(true);
        if(!DRAFT.equals(fieldText()))throw new AssertionError("IME dismissal changed draft");
        evidence("PHONEI_QA_IME "+new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("type","INPUT_METHOD").put("composerAbove",true).put("sendAbove",true)
            .put("exactDraft",true).put("navRestored",true));
    }

    // Synthetic local fixtures only; all non-anchor values inherit real catalog English.
    private static final String[] LOCALE_EN={"Chat","Control my phone","Automate my tasks","Research anything","Settings","Send ↑",
        "Prepare search","Read a public page","Public HTTPS page","Cancel","Teach a command","Menu","Actions","Back","Close"};
    private static final String[] LOCALE_HI={"चैट","मेरा फ़ोन नियंत्रित करें","मेरे काम ऑटोमेट करें","कुछ भी खोजें","सेटिंग्स","भेजें ↑",
        "खोज तैयार करें","सार्वजनिक पेज पढ़ें","सार्वजनिक HTTPS पेज","रद्द","कमांड सिखाएँ","मेनू","कार्रवाइयाँ","वापस","बंद करें"};
    private static final String[] LOCALE_AR={"دردشة","التحكم بهاتفي","أتمتة مهامي","ابحث عن أي شيء","إعدادات","إرسال ↑",
        "إعداد البحث","قراءة صفحة عامة","صفحة HTTPS عامة","إلغاء","تعليم أمر","القائمة","الإجراءات","رجوع","إغلاق"};
    private boolean localizedProfile(){
        return profile.equals("compact-short-hindi-dark-large-font")||
            profile.equals("compact-short-rtl-dark-large-font")||
            profile.equals("compact-short-rtl-fallback-dark-large-font");
    }
    private boolean rtlFixture(){return profile.equals("compact-short-rtl-dark-large-font");}
    private boolean hindiFixture(){return profile.equals("compact-short-hindi-dark-large-font");}
    private String localeLabel(int n){return hindiFixture()?LOCALE_HI[n]:rtlFixture()?LOCALE_AR[n]:LOCALE_EN[n];}
    private void seedLanguageFixture(Context context,SharedPreferences.Editor fixture) throws Exception{
        if(hindiFixture()){fixture.putString("language","Hindi");return;}
        fixture.putString("language","ar");
        JSONObject catalog;
        try(InputStream in=context.getAssets().open("ui_catalog.json");ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096];int count;
            while((count=in.read(buf))!=-1){if(bytes.size()+count>100000)throw new AssertionError("Unexpected catalog size");bytes.write(buf,0,count);}
            catalog=new JSONObject(bytes.toString("UTF-8"));
        }
        String version=catalog.getString("version");
        if(!version.matches("[0-9a-f]{16}"))throw new AssertionError("Invalid synthetic catalog version");
        JSONObject pack=new JSONObject(),bad=new JSONObject();
        boolean[] found=new boolean[LOCALE_EN.length];
        JSONArray chunks=catalog.getJSONArray("chunks");
        for(int i=0;i<chunks.length();i++){
            JSONObject chunk=chunks.getJSONObject(i);
            java.util.Iterator<String> keys=chunk.keys();
            while(keys.hasNext()){
                String id=keys.next(),original=chunk.getString(id),translated=original;
                if(pack.has(id))throw new AssertionError("Duplicate synthetic catalog key");
                for(int n=0;n<LOCALE_EN.length;n++)if(original.equals(LOCALE_EN[n])){translated=LOCALE_AR[n];found[n]=true;}
                pack.put(id,translated);
                if(original.equals(LOCALE_EN[0]))bad.put(id,translated);
            }
        }
        for(boolean has:found)if(!has)throw new AssertionError("Missing catalog QA anchor");
        fixture.putString("ui_pack_ar_"+version,(rtlFixture()?pack:bad).toString());
    }
    private void verifyLocalizedUx() throws Exception{
        verifyConfiguration();
        Configuration config=getTargetContext().getResources().getConfiguration();
        if(config.screenWidthDp>=340||config.screenHeightDp>600)throw new AssertionError("Localization QA requires short 320dp profile");
        // Narrow/two-row nav must mirror only for the complete installed RTL pack.
        verifyLocalizedNavigation();
        checkpoint("localized-home",localeLabel(5),false);verifyLocalizedWelcomeEntries();
        setField(DRAFT);
        openLocalizedWorkspace(localeLabel(3));await(localeLabel(6));verifyLocalizedWorkspaceHeader();
        tapReachable(localeLabel(7));await(localeLabel(8));
        checkpoint("localized-research-dialog",localeLabel(8),false);
        tap(localeLabel(9));requireReadableTarget(localeLabel(6));
        tap(localeLabel(0));await(localeLabel(5));
        if(!DRAFT.equals(fieldText()))throw new AssertionError("Research changed localized draft");
        openLocalizedWorkspace(localeLabel(2));await(localeLabel(10));verifyLocalizedWorkspaceHeader();
        tap(localeLabel(0));await(localeLabel(5));
        if(!DRAFT.equals(fieldText()))throw new AssertionError("Tasks changed localized draft");
        verifyLocalizedNavigation();checkpoint("localized-conversation-return",localeLabel(5),false);
        evidence("PHONEI_QA_LOCALE "+new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("language",hindiFixture()?"Hindi":"ar").put("fixture",hindiFixture()?"BUILT_IN":rtlFixture()?"COMPLETE_SYNTHETIC":"INCOMPLETE_SYNTHETIC")
            .put("direction",rtlFixture()?"RTL":"LTR").put("navMirroringVerified",true).put("draftExact",true)
            .put("researchCancelVerified",true).put("tasksReturnVerified",true));
    }
    private void openLocalizedWorkspace(String entry){
        await(localeLabel(11));
        if(find(root(),localeLabel(12))!=null){tap(localeLabel(12));await(localeLabel(14));}
        tapReachable(entry);
    }
    private void verifyLocalizedNavigation(){
        waitPackage(APP);Rect viewport=new Rect();root().getBoundsInScreen(viewport);
        Rect menu=completeExpandedAction(localeLabel(11),viewport),send=completeExpandedAction(localeLabel(5),viewport),
            editor=visibleBounds(field(root()),viewport,100,48,"localized composer");
        noOverlap(new Rect[]{menu,send,editor});
        // This locale fixture only has an unsent draft; real welcome entries
        // remain reachable individually at 320dp/200%, with no obsolete tabs.
        if(find(root(),localeLabel(12))!=null||find(root(),localeLabel(0))!=null)
            throw new AssertionError("Localized welcome exposed obsolete/duplicate navigation");
    }
    private void verifyLocalizedWelcomeEntries(){
        for(int index:new int[]{1,2,3})requireReadableTarget(localeLabel(index));
    }
    private void verifyLocalizedWorkspaceHeader(){
        Rect viewport=new Rect();root().getBoundsInScreen(viewport);
        Rect back=completeExpandedAction(localeLabel(13),viewport),chat=completeExpandedAction(localeLabel(0),viewport);
        noOverlap(new Rect[]{back,chat});
        if((back.centerX()>chat.centerX())!=rtlFixture()||Math.abs(back.centerY()-chat.centerY())>Math.max(back.height(),chat.height()))
            throw new AssertionError("Actual localized Back/Chat header did not mirror horizontally");
    }

    /** Diagnostic only: retain original early screenshot; compare a second untouched Home. */
    private void verifySettledHomeNavigation() throws Exception{
        long earlyElapsed=SystemClock.elapsedRealtime()-launchElapsedAt;
        // No app action, tap, scroll, permission, forced appearance change or window rebuild.
        // SystemUI gesture-bar adaptation is asynchronous and separate from accessibility idle.
        SystemClock.sleep(1500);
        waitPackage(APP);await("Send ↑");
        checkpoint("home-nav-settled","Send ↑",false);
        JSONObject data=new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("earlyCaptureCompleteMs",earlyElapsed)
            .put("settledCaptureCompleteMs",SystemClock.elapsedRealtime()-launchElapsedAt)
            .put("minimumUntouchedWaitMs",1500);
        evidence("PHONEI_QA_NAV_DIAGNOSTIC "+data);
    }

    private void verifyConfiguration() throws Exception{
        Configuration config=getTargetContext().getResources().getConfiguration();
        boolean compact=profile.startsWith("compact-");
        boolean dark=profile.contains("-dark-");
        float expectedScale=profile.contains("large-font")?2.0f:1.0f;
        boolean actualDark=(config.uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        boolean phoneLandscape=profile.equals("phone-landscape-dark-large-font");
        if(phoneLandscape?(config.screenWidthDp<480||config.screenWidthDp>=840||config.orientation!=Configuration.ORIENTATION_LANDSCAPE||config.screenHeightDp>=420)
            :compact?(config.screenWidthDp<320||config.screenWidthDp>=400):config.screenWidthDp<840)
            throw new AssertionError("Actual width/orientation does not match profile: "+config.screenWidthDp+"dp");
        if(profile.equals("compact-short-dark-large-font")&&(config.screenWidthDp>=340||config.screenHeightDp>600))
            throw new AssertionError("Expected actual short 320dp compact configuration");
        if(expandedProfile()&&(config.orientation!=Configuration.ORIENTATION_LANDSCAPE||config.screenWidthDp<=config.screenHeightDp))
            throw new AssertionError("Expanded profile is not landscape: "+config.screenWidthDp+"x"+config.screenHeightDp+"dp");
        if(Math.abs(config.fontScale-expectedScale)>.05f||actualDark!=dark)
            throw new AssertionError("Actual font or dark mode differs from requested profile");
        JSONObject data=new JSONObject();
        data.put("profile",profile).put("sdk",Build.VERSION.SDK_INT).put("widthDp",config.screenWidthDp)
            .put("heightDp",config.screenHeightDp).put("fontScale",config.fontScale).put("dark",actualDark);
        evidence("PHONEI_QA_CONFIG "+data);
    }

    private boolean expandedProfile(){return profile.startsWith("expanded-");}

    /** Test the actual installed layout, not a static board or an assumed screen size. */
    private Rect visibleBounds(AccessibilityNodeInfo node,Rect viewport,int minWidthDp,int minHeightDp,String label){
        if(node==null||!node.isVisibleToUser())throw new AssertionError("Missing visible "+label);
        Rect bounds=new Rect();node.getBoundsInScreen(bounds);
        float density=getTargetContext().getResources().getDisplayMetrics().density;
        if(bounds.width()<Math.round(minWidthDp*density)||bounds.height()<Math.round(minHeightDp*density)
            ||!viewport.contains(bounds))
            throw new AssertionError("Clipped or undersized "+label+" bounds="+bounds+" window="+viewport);
        return bounds;
    }
    private Rect completeExpandedAction(String label,Rect viewport){
        AccessibilityNodeInfo action=clickableAncestor(await(label));
        return visibleBounds(action,viewport,48,48,label);
    }
    private static void noOverlap(Rect[] rects){
        for(int i=0;i<rects.length;i++)for(int j=i+1;j<rects.length;j++)
            if(Rect.intersects(rects[i],rects[j]))throw new AssertionError("Critical controls overlap: "+rects[i]+" / "+rects[j]);
    }
    private static final String[] HOME_ENTRY_LABELS={"Control my phone","Research anything","Automate my tasks"};
    /** A layout transition must not mix old editor bounds with a newer footer.
     * Sample one current accessibility tree at a time and require repeated
     * identical, valid visible geometry. A real overlap/clipping still fails. */
    private void verifyInitialNavigation(boolean actionsExpected){
        waitPackage(APP);
        long deadline=SystemClock.uptimeMillis()+8000;
        int stable=0,samples=0;
        String previous="",lastInvalid="no current Home geometry";
        while(SystemClock.uptimeMillis()<deadline){
            try{
                String geometry=homeGeometry(root(),actionsExpected);
                stable=geometry.equals(previous)?stable+1:1;
                previous=geometry;samples++;
                if(stable>=3){
                    evidence("PHONEI_QA_HOME_GEOMETRY profile="+profile+" contextual="+actionsExpected
                        +" stable="+stable+" samples="+samples+" "+geometry);
                    return;
                }
            }catch(AssertionError invalid){
                lastInvalid=invalid.getMessage();
                previous="";stable=0;samples++;
            }
            SystemClock.sleep(140);
        }
        throw new AssertionError("Home critical geometry did not settle (samples="+samples+"): "+lastInvalid
            +"; last valid geometry="+previous);
    }
    private String homeGeometry(AccessibilityNodeInfo current,boolean actionsExpected){
        if(current==null||!APP.equals(String.valueOf(current.getPackageName())))
            throw new AssertionError("Current Phonei Home tree unavailable");
        Rect viewport=new Rect();current.getBoundsInScreen(viewport);
        Rect menu=visibleBounds(clickableAncestor(find(current,"Menu")),viewport,48,48,"Menu");
        Rect send=visibleBounds(clickableAncestor(find(current,"Send ↑")),viewport,48,48,"Send");
        Rect edit=visibleBounds(field(current),viewport,100,48,"initial editable composer");
        Rect actions=null,speak=null,connect=null;
        if(actionsExpected)
            actions=visibleBounds(clickableAncestor(find(current,"Actions")),viewport,48,48,"Actions");
        else if(find(current,"Actions")!=null)throw new AssertionError("Welcome contains duplicate Actions entry");
        for(String oldTab:new String[]{"Chat","Phone","Tasks","Research","Settings","New chat","Past chats"})
            if(find(current,oldTab)!=null)throw new AssertionError("Obsolete persistent navigation visible on Home");
        if(find(current,"Connect AI")!=null)
            connect=visibleBounds(clickableAncestor(find(current,"Connect AI")),viewport,48,48,"Connect AI");
        if(find(current,"Speak")!=null)
            speak=visibleBounds(clickableAncestor(find(current,"Speak")),viewport,48,48,"Speak");
        String geometry="window="+viewport+" Menu="+menu+" Send="+send+" editor="+edit
            +" Actions="+actions+" Speak="+speak+" ConnectAI="+connect;
        try{
            noOverlap(new Rect[]{menu,send,edit});
            if(actions!=null)noOverlap(new Rect[]{menu,actions,send,edit});
            if(speak!=null)noOverlap(new Rect[]{edit,send,speak});
        }catch(AssertionError overlap){throw new AssertionError(overlap.getMessage()+"; "+geometry);}
        return geometry;
    }
    private void verifyWelcomeEntries() throws Exception{
        if(find(root(),"Actions")!=null)throw new AssertionError("Welcome duplicates contextual entries");
        for(String title:HOME_ENTRY_LABELS){
            AccessibilityNodeInfo target=requireReadableTarget(title);
            AccessibilityNodeInfo surface=enclosingScroll(target);
            Rect viewport=new Rect(),bounds=new Rect(),window=new Rect();root().getBoundsInScreen(window);
            (surface==null?root():surface).getBoundsInScreen(viewport);target.getBoundsInScreen(bounds);
            float density=getTargetContext().getResources().getDisplayMetrics().density;
            int margin=Math.max(2,Math.round(2*density)),minimum=Math.round(48*density);
            if(!target.isVisibleToUser()||bounds.width()<minimum||bounds.height()<minimum||
                !viewport.contains(bounds)||bounds.top<viewport.top+margin||bounds.bottom>viewport.bottom-margin)
                throw new AssertionError("Welcome entry not wholly visible after native scroll: "+title);
            Rect menu=completeExpandedAction("Menu",window),send=completeExpandedAction("Send ↑",window);
            Rect editor=visibleBounds(field(root()),window,100,48,"welcome editor");
            noOverlap(new Rect[]{bounds,menu,send,editor});
            evidence("PHONEI_QA_WELCOME_GEOMETRY "+new JSONObject().put("profile",profile).put("label",title)
                .put("surface",surface==null?"ROOT":"NATIVE_SCROLL").put("viewportHeightPx",viewport.height())
                .put("targetWidthPx",bounds.width()).put("targetHeightPx",bounds.height()).put("requiredHeightPx",minimum)
                .put("topMarginPx",bounds.top-viewport.top).put("bottomMarginPx",viewport.bottom-bounds.bottom)
                .put("requiredMarginPx",margin).put("composerHeightPx",editor.height()).put("sendHeightPx",send.height())
                .put("noOverlap",true));
        }
    }
    private void verifyMinimalDrawer(){
        tap("Menu");await("New chat");await("Past chats");await("Settings");await("Close");
        for(String title:new String[]{"New chat","Past chats","Settings","Close"})requireReadableTarget(title);
        for(String title:HOME_ENTRY_LABELS)if(findIncludingClipped(root(),title)!=null)
            throw new AssertionError("Drawer contains duplicate workspace entry");
        tapReachable("Close");await("Menu");await("Send ↑");
    }
    private void verifyContextualActions(){
        tap("Actions");await("Close");
        for(String title:HOME_ENTRY_LABELS)requireReadableTarget(title);
        tapReachable("Close");await("Menu");await("Send ↑");
        if(!DRAFT.equals(fieldText()))throw new AssertionError("Actions modal changed unsent draft");
        for(String title:HOME_ENTRY_LABELS)if(find(root(),title)!=null)
            throw new AssertionError("Contextual chat duplicates welcome entries");
    }
    private void openHomeWorkspace(String entry){
        await("Menu");
        if(find(root(),"Actions")!=null){tap("Actions");await("Close");}
        tapReachable(entry);
    }
    private void openHomeSettings(){
        await("Menu");tap("Menu");await("Settings");tapReachable("Settings");
    }
    private void verifyExpandedComposer(String expectedText){
        waitPackage(APP);
        Rect viewport=new Rect();root().getBoundsInScreen(viewport);
        AccessibilityNodeInfo editor=field(root());
        Rect edit=visibleBounds(editor,viewport,100,24,"editable composer");
        if(expectedText!=null&&!expectedText.equals(fieldText()))throw new AssertionError("Expanded composer lost the fixture");
        Rect send=completeExpandedAction("Send ↑",viewport);
        final boolean[] voice={false};
        runOnMainSync(()->{
            try{voice[0]=Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(getTargetContext());}
            catch(RuntimeException ignored){}
        });
        if(voice[0]){
            Rect speak=completeExpandedAction("Speak",viewport);
            noOverlap(new Rect[]{edit,send,speak});
            if(find(root(),"Hey Phonei")!=null)throw new AssertionError("Wake test must not compete with Speak/Send");
        }else{
            if(find(root(),"Speak")!=null||find(root(),"Hey Phonei")!=null)
                throw new AssertionError("Voice controls shown without local recognition");
            noOverlap(new Rect[]{edit,send});
        }
    }
    private void verifyExpandedApproval(){
        // Root is the active approval dialog, not the dimmed underlying composer.
        await("Open calculator");
        Rect viewport=new Rect();root().getBoundsInScreen(viewport);
        Rect explanation=visibleBounds(await("Check the result in the app Android opens."),viewport,40,20,"approval explanation");
        Rect once=completeExpandedAction("Allow once",viewport),cancel=completeExpandedAction("Cancel",viewport),
            always=completeExpandedAction("Always allow",viewport);
        noOverlap(new Rect[]{explanation,once,cancel,always});
    }

    private void verifyAssistantSession() throws Exception{
        // Fixture operator may select Phonei in Android's real default assistant UI beforehand.
        // Never change role/secure settings or synthesize a trusted wake token in instrumentation.
        boolean selected=false;
        if(Build.VERSION.SDK_INT>=31)try{
            selected=VoiceInteractionService.isActiveService(getTargetContext(),new ComponentName(APP,"com.phonei.app.PhoneiVoiceService"));
        }catch(RuntimeException ignored){}
        String result="NOT_SELECTED_OR_UNSUPPORTED";
        if(selected){
            if(micGranted())throw new AssertionError("Manual gesture fixture must not have microphone grant");
            shell("input keyevent 219"); // public KEYCODE_ASSIST via isolated emulator input
            await("Phonei assistant");assertAbsent("Listening locally. Review before sending.",1200);
            if(micGranted())throw new AssertionError("OS gesture automatically granted mic");
            checkpoint("assistant-session-manual","Speak",false);
            tap("Speak");await("Local speech not available here. Unlock, allow the microphone, stop other listening, or type.");
            if(micGranted())throw new AssertionError("Manual session requested or granted mic unexpectedly");
            setField(DRAFT);tap("Review in Phonei");waitPackage(APP);await("Send ↑");
            long until=SystemClock.uptimeMillis()+WAIT;
            while(!DRAFT.equals(fieldText())&&SystemClock.uptimeMillis()<until)SystemClock.sleep(100);
            if(!DRAFT.equals(fieldText())||find(root(),"Allow once")!=null)throw new AssertionError("Reviewed draft not prepared without action");
            checkpoint("assistant-session-review","Send ↑",false);
            result="MANUAL_OS_SESSION_REVIEWED";
        }
        JSONObject data=new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("outcome",result).put("wakeHandoffAccuracy","NOT_TESTED");
        evidence("PHONEI_QA_ASSIST_SESSION "+data);
    }

    private static final String BG_TITLE="Hands-free wake listener";
    private boolean wakeForegroundService(){
        ActivityManager manager=getTargetContext().getSystemService(ActivityManager.class);
        if(manager==null)throw new AssertionError("Cannot observe own app foreground service");
        for(ActivityManager.RunningServiceInfo info:manager.getRunningServices(Integer.MAX_VALUE))
            if(info.service!=null&&"com.phonei.app.BackgroundWakeService".equals(info.service.getClassName())&&info.foreground)return true;
        return false;
    }
    private void requireWakeService(boolean expected,long timeout){
        long until=SystemClock.uptimeMillis()+timeout;
        while(SystemClock.uptimeMillis()<until){
            if(wakeForegroundService()==expected)return;SystemClock.sleep(100);
        }
        throw new AssertionError("Own microphone foreground service not in expected state: "+expected);
    }
    private void noArmAfterGrant(){
        long until=SystemClock.uptimeMillis()+1500;
        while(SystemClock.uptimeMillis()<until){if(wakeForegroundService())throw new AssertionError("Runtime grant auto-started wake");SystemClock.sleep(100);}
    }
    private void selectBackgroundDuration(){
        tapReachable(BG_TITLE);await("Choose listening duration");tap("Choose listening duration");await("15 minutes");tap("15 minutes");
    }
    private void closeWakeDialog(){
        long until=SystemClock.uptimeMillis()+WAIT;boolean attempted=false;
        Rect lastBounds=new Rect();
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo current=root();
            if(current==null||!APP.equals(packageName())){SystemClock.sleep(150);continue;}
            // Re-query the real modal or the real Voice settings page after every attempt.
            AccessibilityNodeInfo close=find(current,"Close"),title=find(current,BG_TITLE);
            if(attempted&&close==null&&find(current,"Voice & wake word")!=null&&findIncludingClipped(current,BG_TITLE)!=null)return;
            if(close==null||title==null){SystemClock.sleep(150);continue;}
            AccessibilityNodeInfo action=clickableAncestor(close);
            if(action!=null&&action.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                attempted=true;SystemClock.sleep(350);continue;
            }
            // A rejected accessibility click is not evidence that the modal closed.
            // Use only the center of a freshly re-validated, fully visible Close button.
            current=root();
            if(current==null||!APP.equals(packageName())||find(current,BG_TITLE)==null){SystemClock.sleep(150);continue;}
            action=clickableAncestor(find(current,"Close"));
            Rect viewport=new Rect(),bounds=new Rect();current.getBoundsInScreen(viewport);
            if(action!=null)action.getBoundsInScreen(bounds);
            lastBounds.set(bounds);
            int min=Math.round(48*getTargetContext().getResources().getDisplayMetrics().density);
            if(action==null||!action.isVisibleToUser()||bounds.width()<min||bounds.height()<min||!viewport.contains(bounds)){
                SystemClock.sleep(150);continue;
            }
            long down=SystemClock.uptimeMillis();
            injectSwipeEvent(down,MotionEvent.ACTION_DOWN,bounds.exactCenterX(),bounds.exactCenterY());
            SystemClock.sleep(80);
            injectSwipeEvent(down,MotionEvent.ACTION_UP,bounds.exactCenterX(),bounds.exactCenterY());
            attempted=true;SystemClock.sleep(350);
        }
        throw new AssertionError("Could not close actual wake dialog and return to Voice settings; bounds="+lastBounds);
    }
    private String observedWakeStatus(AccessibilityNodeInfo n){
        if(contains(n,"Listening locally.")||contains(n,"Listening locally · a wake phrase was detected."))return "LISTENING";
        if(contains(n,"Starting microphone listener…"))return "STARTING";
        if(contains(n,"Stopping microphone listener…"))return "STOPPING";
        if(contains(n,"Microphone input unavailable."))return "INPUT_FAILED";
        if(contains(n,"Microphone input is silent or silenced."))return "INPUT_SILENCED";
        if(contains(n,"Android did not start the listener."))return "SYSTEM_REJECTED";
        if(contains(n,"Enable Phonei wake notification channels"))return "NOTIFICATIONS";
        if(contains(n,"Microphone permission unavailable."))return "MIC_PERMISSION";
        if(contains(n,"Train three consistent wake samples first."))return "TRAINING";
        if(contains(n,"Open and unlock Phonei before starting."))return "NOT_VISIBLE_OR_LOCKED";
        if(contains(n,"Wait for the current microphone session to finish"))return "MIC_BUSY";
        if(contains(n,"Listener stopped."))return "STOPPED";
        if(contains(n,"Listener is off."))return "IDLE";
        return "UNRECOGNIZED";
    }
    private boolean terminalWakeDialog(AccessibilityNodeInfo n){
        if(n==null||!APP.contentEquals(n.getPackageName()==null?"":n.getPackageName())||find(n,BG_TITLE)==null||find(n,"Close")==null)return false;
        String state=observedWakeStatus(n);
        if("UNRECOGNIZED".equals(state))throw new AssertionError("Unrecognized wake status dialog after service release");
        return !"STARTING".equals(state)&&!"LISTENING".equals(state)&&!"STOPPING".equals(state);
    }
    private void settleWakeNavigation(){
        try{ui.waitForIdle(300,2000);}catch(TimeoutException ignored){}
        waitPackage(APP);
    }
    private String wakeReentrySurface() throws Exception{
        String pkg=packageName();
        if(APP.equals(pkg))return "APP";
        if(pkg.isEmpty())return "EMPTY";
        if(pkg.contains("systemui"))return "SYSTEM_UI";
        return launcherPackage().equals(pkg)?"LAUNCHER":"OTHER";
    }
    private void reopenWakeDialog(boolean shadeOpened,String expectedPid) throws Exception{
        // The test itself opened the shade. Its animation can outlive service
        // silencing, even while the current accessibility root still says Home.
        // Collapse only that test-opened shade and require a known destination.
        if(shadeOpened){
            shell("cmd statusbar collapse");
            long until=SystemClock.uptimeMillis()+3500;int settled=0;
            while(SystemClock.uptimeMillis()<until){
                String surface=wakeReentrySurface();
                if("APP".equals(surface)||"LAUNCHER".equals(surface)){if(++settled>=2)break;}
                else settled=0;
                SystemClock.sleep(140);
            }
            if(settled<2){
                evidence("PHONEI_QA_WAKE_REENTRY shadeOpened=true surface="+wakeReentrySurface()+" sameProcess="+expectedPid.equals(ownPid()));
                throw new AssertionError("Test-opened notification shade did not settle away");
            }
        }
        if(!expectedPid.equals(ownPid()))throw new AssertionError("Wake app process changed before reentry");
        // Real explicit launch, never force-stop/reinstall/retry around a crash.
        try{launch();settleWakeNavigation();}
        catch(AssertionError failure){
            evidence("PHONEI_QA_WAKE_REENTRY shadeOpened="+shadeOpened+" surface="+wakeReentrySurface()+" sameProcess="+expectedPid.equals(ownPid()));
            throw failure;
        }
        if(!expectedPid.equals(ownPid()))throw new AssertionError("Wake app process changed during reentry");
        evidence("PHONEI_QA_WAKE_REENTRY shadeOpened="+shadeOpened+" surface=APP sameProcess=true");
        // An accepted accessibility click during a task/shade transition may be
        // stale. Re-query our actual row and require the real status modal.
        for(int attempt=0;attempt<3;attempt++){
            AccessibilityNodeInfo n=root();
            if(terminalWakeDialog(n))return;
            if(find(n,"Close")!=null){
                if(find(n,BG_TITLE)==null)throw new AssertionError("Unexpected dialog after wake service release");
                closeWakeDialog();settleWakeNavigation();n=root();
            }
            if(findIncludingClipped(n,BG_TITLE)==null){
                if(find(n,"Send ↑")!=null)openVoiceSettingsFromChat();
                else if(findIncludingClipped(root(),"AI & language")!=null)openVoiceSettingsFromSettings();
            }
            // The status row only opens a report; never choose listening duration again.
            // If the actual Voice page is present, expose the card via real scrolling.
            if(findIncludingClipped(root(),BG_TITLE)==null&&findIncludingClipped(root(),"Talk now")==null){
                settleWakeNavigation();continue;
            }
            tapReachable(BG_TITLE);
            long until=SystemClock.uptimeMillis()+2500;
            while(SystemClock.uptimeMillis()<until){
                n=root();if(terminalWakeDialog(n))return;
                if(find(n,"Close")!=null&&find(n,BG_TITLE)!=null){closeWakeDialog();break;}
                SystemClock.sleep(150);
            }
            settleWakeNavigation();
        }
        throw new AssertionError("Could not reopen actual terminal wake status dialog after service release");
    }
    private boolean inputUnavailable(String state){return "INPUT_FAILED".equals(state)||"INPUT_SILENCED".equals(state);}
    private void verifyBackgroundWake() throws Exception{
        if(micGranted()||wakeForegroundService())throw new AssertionError("Fresh wake fixture not idle/ungranted");
        openVoiceSettingsFromChat();
        tapReachable(BG_TITLE);checkpoint("background-consent","Choose listening duration",false);closeWakeDialog();
        selectBackgroundDuration();waitPermissionController();permissionButton("permission_deny_button","Don't allow");
        waitPackage(APP);noArmAfterGrant();if(micGranted())throw new AssertionError("Microphone granted after denial");
        selectBackgroundDuration();waitPermissionController();permissionButton("permission_allow_foreground_only_button","While using the app");
        waitPackage(APP);if(!micGranted())throw new AssertionError("Explicit mic grant not observed");noArmAfterGrant();
        if(Build.VERSION.SDK_INT>=33&&getTargetContext().checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED){
            selectBackgroundDuration();waitPermissionController();permissionButton("permission_allow_button","Allow");
            waitPackage(APP);noArmAfterGrant();
            if(getTargetContext().checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)
                throw new AssertionError("Explicit notification grant not observed");
        }
        selectBackgroundDuration();
        // Real service state, not merely the settings control or a permission result.
        long until=SystemClock.uptimeMillis()+16000;String outcome="",previous="",initialUnavailable="";
        while(SystemClock.uptimeMillis()<until){
            tapReachable(BG_TITLE);await("Close"); // click result is asynchronous; read the actual dialog, not the previous Settings tree.
            String state=observedWakeStatus(root());
            if(!state.equals(previous)){evidence("PHONEI_QA_WAKE_STATE "+state+" fgService="+wakeForegroundService());previous=state;}
            if("LISTENING".equals(state)){requireWakeService(true,3000);outcome="LISTENING";break;}
            if("INPUT_FAILED".equals(state)||"INPUT_SILENCED".equals(state)){
                requireWakeService(false,3000);outcome="RUNTIME_UNAVAILABLE";initialUnavailable=state;break;
            }
            if("SYSTEM_REJECTED".equals(state)||"NOTIFICATIONS".equals(state)||"MIC_PERMISSION".equals(state)||"TRAINING".equals(state)||"NOT_VISIBLE_OR_LOCKED".equals(state)||"MIC_BUSY".equals(state)){
                checkpoint("background-start-result","Close",false);
                throw new AssertionError("Wake start blocked: "+state);
            }
            closeWakeDialog();SystemClock.sleep(350);
        }
        if(outcome.isEmpty()){tapReachable(BG_TITLE);await("Close");checkpoint("background-start-result","Close",false);throw new AssertionError("Wake listener did not settle: "+observedWakeStatus(root()));}
        checkpoint("background-start-result","Close",false);closeWakeDialog();
        String persisted="UNAVAILABLE",stop=initialUnavailable;
        if("LISTENING".equals(outcome)){
            // A no-audio emulator can genuinely start the service, then safely stop on silencing.
            // Keep actual LISTENING/foreground evidence; never credit a missing notification click.
            boolean backgroundObserved=false,shadeOpened=false,stopClicked=false;
            String expectedPid=ownPid();
            if(wakeForegroundService()){
                if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))throw new AssertionError("Could not background app");
                long bgUntil=SystemClock.uptimeMillis()+2000;
                while(SystemClock.uptimeMillis()<bgUntil&&wakeForegroundService()){
                    String pkg=packageName();if(!pkg.isEmpty()&&!APP.equals(pkg))backgroundObserved=true;
                    SystemClock.sleep(100);
                }
            }
            persisted=backgroundObserved?"FOREGROUND_SERVICE_PRESENT":"STARTED_BEFORE_BACKGROUND";
            if(wakeForegroundService()){
                if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))throw new AssertionError("Could not open notification shade");
                shadeOpened=true;
                long stopUntil=SystemClock.uptimeMillis()+WAIT;
                while(SystemClock.uptimeMillis()<stopUntil&&wakeForegroundService()){
                    AccessibilityNodeInfo n=root();
                    if(packageName().contains("systemui")&&(contains(n,"Phonei wake listener is active")||contains(n,"Phonei is starting the wake listener"))
                        &&click(find(n,"Stop listening"))){stopClicked=true;break;}
                    SystemClock.sleep(100);
                }
                if(!stopClicked&&wakeForegroundService())throw new AssertionError("Active Phonei notification Stop was not clickable");
            }
            requireWakeService(false,4000);
            reopenWakeDialog(shadeOpened,expectedPid);
            String end=observedWakeStatus(root());
            evidence("PHONEI_QA_WAKE_STATE "+end+" fgService="+wakeForegroundService());
            if(inputUnavailable(end)){
                outcome="STARTED_"+end;stop=end;
                checkpoint("background-input-unavailable","Close",false);
            }else if(stopClicked&&"STOPPED".equals(end)&&backgroundObserved){
                stop="NOTIFICATION_STOP";checkpoint("background-stopped","Close",false);
            }else throw new AssertionError("Unexpected end after listening: "+end+" notificationStopClicked="+stopClicked);
            closeWakeDialog();noArmAfterGrant();
        }
        // Dedicated virtual-microphone fixture must prove actual background persistence and Stop.
        if(args!=null&&"true".equals(args.getString("require_background_stop","false"))&&!"LISTENING".equals(outcome))
            throw new AssertionError("Synthetic microphone fixture did not complete real notification Stop: "+outcome);
        JSONObject result=new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("startOutcome",outcome).put("backgroundService",persisted).put("stop",stop)
            .put("physicalWakeAccuracy","NOT_TESTED");
        evidence("PHONEI_QA_BACKGROUND_WAKE "+result);
    }

    /** Fresh user-data, cold implicit export plus warm explicit untrusted entry. */
    private static final String ASSIST_TITLE="Android assistant shortcut";
    private static final String ASSIST_FORGED="FORGED_ASSIST_COMMAND";
    private void startAssist(boolean cold) throws Exception{
        String target=cold?" -p "+APP:" -n "+APP+"/com.phonei.app.MainActivity -f 0x34000000 -d https://example.invalid/assist -t text/plain";
        String outcome=shell("am start -W -a android.intent.action.ASSIST -c android.intent.category.DEFAULT"+target
            +" --es android.intent.extra.TEXT "+ASSIST_FORGED
            +" --es android.intent.extra.ASSIST_PACKAGE com.example.other"
            +" --es android.intent.extra.ASSIST_CONTEXT PRIVATE_CONTEXT_FIXTURE");
        if(outcome.contains("Error:")||outcome.contains("Exception")||!outcome.contains("Status: ok"))
            throw new AssertionError("Expected Android to start the activity-only assist entry");
        waitPackage(APP);await("Send ↑");
    }
    private String assistantMembership(){
        if(Build.VERSION.SDK_INT<29)return "UNKNOWN";
        try{
            RoleManager rm=getTargetContext().getSystemService(RoleManager.class);
            if(rm==null)return "UNKNOWN";
            if(!rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT))return "UNAVAILABLE";
            return rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)?"SELECTED":"NOT_SELECTED";
        }catch(RuntimeException ignored){return "UNKNOWN";}
    }
    private String awaitAssistantStatus(){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo n=root();
            if(contains(n,"Phonei is selected in Android."))return "SELECTED";
            if(contains(n,"Phonei is not selected in Android."))return "NOT_SELECTED";
            if(contains(n,"Android does not offer the assistant role here."))return "UNAVAILABLE";
            if(contains(n,"Android selection is not verifiable on this device."))return "UNKNOWN";
            SystemClock.sleep(120);
        }
        throw new AssertionError("Missing honest Android assistant membership status");
    }
    private void assistantQuiet(String expectedDraft){
        long until=SystemClock.uptimeMillis()+1200;
        do{
            capabilityQuiet();
            if(!APP.equals(packageName()))throw new AssertionError("Assist did not stay in Phonei");
            AccessibilityNodeInfo n=root();
            if(contains(n,ASSIST_FORGED)||contains(n,"PRIVATE_CONTEXT_FIXTURE")
                ||contains(n,"example.invalid/assist")||find(n,"Allow once")!=null)
                throw new AssertionError("Untrusted assistant content/approval was exposed");
            AccessibilityNodeInfo editor=field(n);
            if(editor==null)throw new AssertionError("Assistant composer missing");
            String value=editor.isShowingHintText()?"":fieldText();
            if(!expectedDraft.equals(value))throw new AssertionError("Assistant replaced existing composer draft");
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<until);
    }
    private void verifyAssistantEntry() throws Exception{
        String membershipBefore=assistantMembership();
        if(micGranted())throw new AssertionError("Fresh assistant fixture must not already have mic permission");
        startAssist(true);assistantQuiet("");
        checkpoint("assistant-cold","Send ↑",false);

        setField(DRAFT);openVoiceSettingsFromChat();
        tapReachable(ASSIST_TITLE);String shown=awaitAssistantStatus();
        if(!"UNKNOWN".equals(membershipBefore)&&!shown.equals(membershipBefore))
            throw new AssertionError("Displayed assistant status differs from Android role");
        checkpoint("assistant-onboarding","Close",false);
        String settings="ROLE_UNAVAILABLE";
        if(!"UNAVAILABLE".equals(shown)){
            tap("Open Android settings");
            long until=SystemClock.uptimeMillis()+WAIT;settings="";
            while(SystemClock.uptimeMillis()<until){
                String pkg=packageName();
                if(APP.equals(pkg)&&contains(root(),"Android settings unavailable")){
                    settings="SETTINGS_UNAVAILABLE";tap("Close");break;
                }
                if(!pkg.isEmpty()&&!APP.equals(pkg)){
                    try{
                        ApplicationInfo info=getTargetContext().getPackageManager().getApplicationInfo(pkg,0);
                        if((info.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0)
                            throw new AssertionError("Assistant onboarding launched a non-system app");
                        settings="SYSTEM_SETTINGS_OPENED";break;
                    }catch(PackageManager.NameNotFoundException ignored){}
                }
                SystemClock.sleep(150);
            }
            if(settings.isEmpty())throw new AssertionError("No system settings or honest unavailable state");
        }else{if(find(root(),"Open Android settings")!=null)throw new AssertionError("Unavailable role offered setup");tap("Close");}
        // Leave OS role unchanged; do not select an assistant, confirm a role or a permission.
        startAssist(false);assistantQuiet(DRAFT);
        checkpoint("assistant-warm","Send ↑",false);
        setField("Open calculator");tap("Send ↑");await("Allow once");
        startAssist(false);
        if(find(root(),"Allow once")!=null)throw new AssertionError("Stale approval remains on external assist entry");
        // The composer draft may have been consumed by the deliberate Send before this invocation.
        String after=field(root()).isShowingHintText()?"":fieldText();
        if(!after.isEmpty()&&!"Open calculator".equals(after))throw new AssertionError("External assist inserted content");
        assistantQuiet(after);
        checkpoint("assistant-approval-dismissed","Send ↑",false);
        String membershipAfter=assistantMembership();
        if(!"UNKNOWN".equals(membershipBefore)&&!membershipBefore.equals(membershipAfter))
            throw new AssertionError("Assistant entry changed Android role membership");
        JSONObject result=new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("membershipBefore",membershipBefore).put("membershipAfter",membershipAfter)
            .put("settings",settings).put("microphoneOp",capabilityOpUnavailable||!capabilityOpObserved?"UNAVAILABLE":"INACTIVE");
        evidence("PHONEI_QA_ASSISTANT "+result);
    }

    private static final String CAPABILITY_TITLE="Check offline speech language";
    private static final String CAPABILITY_LOCALE="English · en-IN";
    private static final String CAPABILITY_CHECKING="Checking the local speech model…";
    private boolean capabilityOpObserved,capabilityOpUnavailable;

    private void verifyCapabilityCheck() throws Exception{
        int uid=getTargetContext().getApplicationInfo().uid;
        long txBefore=capabilityTraffic(uid,true),rxBefore=capabilityTraffic(uid,false);
        capabilityQuiet();
        final boolean[] local={false};
        runOnMainSync(()->{
            try{local[0]=Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(getTargetContext());}
            catch(RuntimeException ignored){}
        });

        openVoiceSettingsFromChat();
        requireReadableTarget(CAPABILITY_TITLE);
        checkpoint("capability-settings",CAPABILITY_TITLE,false);
        tapReachable(CAPABILITY_TITLE);waitCapabilityDialog();
        String result=awaitCapabilityOutcome(local[0]);
        checkpoint("capability-result","Close",false);
        capabilityQuiet();
        tap("Close");await("Voice & wake word");

        // Repeat and dismiss immediately. A fast response may win the race; record that case
        // honestly rather than claiming we exercised an unobserved pending callback.
        tapReachable(CAPABILITY_TITLE);waitCapabilityDialog();
        boolean pendingObserved=contains(root(),CAPABILITY_CHECKING)&&find(root(),"Close")==null;
        if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))throw new AssertionError("Capability dismiss rejected");
        await("Voice & wake word");tap("Back");await("AI & language");
        long until=SystemClock.uptimeMillis()+11000;
        while(SystemClock.uptimeMillis()<until){
            capabilityQuiet();
            if(contains(root(),CAPABILITY_LOCALE)&&contains(root(),CAPABILITY_TITLE))
                throw new AssertionError("Stale capability dialog after dismiss/navigation");
            SystemClock.sleep(200);
        }
        checkpoint("capability-dismissed","AI & language",false);

        long txAfter=capabilityTraffic(uid,true),rxAfter=capabilityTraffic(uid,false);
        boolean counters=uid==android.os.Process.myUid()&&txBefore>=0&&rxBefore>=0&&txAfter>=0&&rxAfter>=0;
        if(counters&&(txBefore!=txAfter||rxBefore!=rxAfter))
            throw new AssertionError("App UID traffic changed during the capability check; investigate origin");
        String opEvidence=capabilityOpObserved&&!capabilityOpUnavailable?"INACTIVE_OBSERVED":"UNAVAILABLE";
        evidence("PHONEI_QA_CAPABILITY "+new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
            .put("status",result).put("pendingObserved",pendingObserved).put("microphoneOp",opEvidence)
            .put("uidTraffic",counters?"UNCHANGED":"UNAVAILABLE"));
        voiceOutcome=result;
    }

    private long capabilityTraffic(int uid,boolean tx){
        if(uid!=android.os.Process.myUid())return TrafficStats.UNSUPPORTED;
        try{return tx?TrafficStats.getUidTxBytes(uid):TrafficStats.getUidRxBytes(uid);}
        catch(RuntimeException unsupported){return TrafficStats.UNSUPPORTED;}
    }

    private void capabilityQuiet(){
        String pkg=packageName();
        if(pkg.contains("permissioncontroller"))throw new AssertionError("Capability check opened permission controller");
        if(!pkg.isEmpty()&&!APP.equals(pkg))throw new AssertionError("Unexpected foreground package during capability check");
        if(micGranted())throw new AssertionError("Capability check must leave microphone permission ungranted");
        AccessibilityNodeInfo current=root();
        if(find(current,"Stop listening")!=null||find(current,"Microphone active")!=null||find(current,"Listening…")!=null
            ||find(current,"Send to cloud AI?")!=null||find(current,"Download")!=null)
            throw new AssertionError("Capability check exposed capture, cloud consent or download action");
        if(Build.VERSION.SDK_INT<30||getTargetContext().getApplicationInfo().uid!=android.os.Process.myUid()){
            capabilityOpUnavailable=true;return;
        }
        boolean active;
        try{
            AppOpsManager ops=getTargetContext().getSystemService(AppOpsManager.class);
            if(ops==null){capabilityOpUnavailable=true;return;}
            active=ops.isOpActive(AppOpsManager.OPSTR_RECORD_AUDIO,android.os.Process.myUid(),APP);
        }catch(RuntimeException unsupported){capabilityOpUnavailable=true;return;}
        capabilityOpObserved=true;
        if(active)throw new AssertionError("Microphone AppOp unexpectedly active during capability check");
    }

    private void waitCapabilityDialog(){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            capabilityQuiet();
            AccessibilityNodeInfo current=root();
            if(contains(current,CAPABILITY_TITLE)&&contains(current,CAPABILITY_LOCALE)
                &&(find(current,"Cancel")!=null||find(current,"Close")!=null))return;
            SystemClock.sleep(120);
        }
        throw new AssertionError("Explicit capability dialog not visible for exact English locale");
    }

    private String awaitCapabilityOutcome(boolean local){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            capabilityQuiet();
            AccessibilityNodeInfo current=root();
            if(contains(current,CAPABILITY_TITLE)&&contains(current,CAPABILITY_LOCALE)&&find(current,"Close")!=null){
                if(!local){
                    if(contains(current,"Not available on this device. Typing remains available."))return "CAPABILITY_NO_SERVICE";
                }else if(Build.VERSION.SDK_INT<33){
                    if(contains(current,"This Android version cannot report individual offline speech models. Try local speech or type."))
                        return "CAPABILITY_LEGACY_UNKNOWN";
                }else{
                    // Match actual service reporting, including the honest error/timeout/unknown state.
                    if(contains(current,"Local speech model installed for this language. Tap Speak when ready."))return "CAPABILITY_INSTALLED";
                    if(contains(current,"Language model download is pending. Wait or type your command."))return "CAPABILITY_DOWNLOAD_PENDING";
                    if(contains(current,"Local speech model downloadable, not installed. No download was started."))return "CAPABILITY_DOWNLOADABLE";
                    if(contains(current,"Only online speech was reported. Phonei will not use network recognition."))return "CAPABILITY_ONLINE_ONLY";
                    if(contains(current,"No local speech model was reported for this language. Try another language or type."))return "CAPABILITY_NOT_REPORTED";
                    if(contains(current,"Local speech support for this language could not be verified. Try local speech or type."))return "CAPABILITY_UNKNOWN";
                }
                throw new AssertionError("Unexpected capability status for observed API/local-service eligibility");
            }
            SystemClock.sleep(120);
        }
        throw new AssertionError("Explicit capability check did not publish a bounded result");
    }

    private void verifyVoice() throws Exception{
        final boolean[] available={false};
        runOnMainSync(()->{
            try{available[0]=Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(getTargetContext());}
            catch(RuntimeException ignored){}
        });
        if(!available[0]){
            assertAbsent("Speak",700);assertAbsent("Hey Phonei",700);
            openVoiceSettingsFromChat();
            await("Not available on this device. Typing remains available.");
            checkpoint("voice-unavailable","Local speech",false);
            tap("Back");await("AI & language");backHome();
            setField(DRAFT);
            if(!DRAFT.equals(fieldText()))throw new AssertionError("Typing fallback broken");
            voiceOutcome="NO_ON_DEVICE_SERVICE";
            return;
        }
        openVoiceSettingsFromChat();
        requireReachable("Hey Phonei");
        AccessibilityNodeInfo row=clickableAncestor(await("Hey Phonei"));
        if(!contains(row,"Three voice feature samples saved"))throw new AssertionError("Trained wake entry missing");
        checkpoint("trained-entry","Hey Phonei",false);
        if(micGranted())throw new AssertionError("Microphone unexpectedly granted on fresh fixture");
        tap("Hey Phonei");
        waitPermissionController();
        checkpoint("permission-dialog",null,true);
        if(profile.equals("voice-deny")){
            permissionButton("permission_deny_button","Don't allow");
            waitPackage(APP);await("Send ↑");assertAbsent("Stop listening",1100);
            if(micGranted())throw new AssertionError("Microphone granted after denial");
            checkpoint("denied","Send ↑",false);
            setField(DRAFT);if(!DRAFT.equals(fieldText()))throw new AssertionError("Typing fallback broken");
            voiceOutcome="DENIAL_VERIFIED";
            return;
        }
        permissionButton("permission_allow_one_time_button","Only this time");
        waitPackage(APP);await("Send ↑");assertAbsent("Stop listening",1400);
        if(!micGranted())throw new AssertionError("One-time microphone grant not observed");
        checkpoint("grant-no-auto-arm","Send ↑",false);
        setField(DRAFT);
        openTrainedWake(); // explicit fresh settings tap after grant; never auto-arms
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(find(root(),"Stop listening")!=null){
                checkpoint("active","Stop listening",false);
                tap("Stop listening");await("Send ↑");assertAbsent("Stop listening",1200);
                if(!DRAFT.equals(fieldText()))throw new AssertionError("Stop unexpectedly mutated draft");
                checkpoint("stopped","Send ↑",false);
                voiceOutcome="ONE_TIME_AND_STOP_VERIFIED";
                if(micGranted()){
                    openTrainedWake();
                    if(awaitSecondCapture()){
                        boolean before=exactDraftAfterSettle();
                        checkpoint("background-before","Stop listening",false);
                        if(!before)throw new AssertionError("Explicit retrigger mutated draft before background");
                        String beforePid=ownPid();
                        String launcher=launcherPackage();
                        if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))throw new AssertionError("Home action rejected");
                        waitPackage(launcher); // prove the app really left the foreground, not a stale HOME transition
                        launch();await("Send ↑");assertAbsent("Stop listening",1200);
                        boolean after=exactDraftAfterSettle();
                        String afterPid=ownPid();
                        // Preserve actual evidence even if the exact equality assertion now fails.
                        checkpoint("resumed-no-rearm","Send ↑",false);
                        evidence("PHONEI_QA_DRAFT_REENTRY "+new JSONObject().put("profile",profile).put("sdk",Build.VERSION.SDK_INT)
                            .put("beforeExact",before).put("launcherObserved",true).put("afterExact",after)
                            .put("beforePid",beforePid).put("afterPid",afterPid).put("sameProcess",beforePid.equals(afterPid)));
                        if(!after)throw new AssertionError("Background recovery mutated draft after settled launcher reopen");
                        voiceOutcome="ONE_TIME_STOP_BACKGROUND_VERIFIED";
                    }
                }
                return;
            }
            if(find(root(),"Wake listening ended. Tap to retry.")!=null){
                // Emulators may lack a working input route even with an installed recognizer.
                voiceOutcome="ONE_TIME_VERIFIED_CAPTURE_NOT_OBSERVED";
                checkpoint("capture-unavailable","Send ↑",false);return;
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("No observable capture result after explicit trained tap");
    }

    private boolean exactDraftAfterSettle(){
        long limit=SystemClock.uptimeMillis()+3000;int matches=0;
        while(SystemClock.uptimeMillis()<limit){
            if(APP.equals(packageName())&&DRAFT.equals(fieldText())){
                if(++matches>=2)return true;
            }else matches=0;
            SystemClock.sleep(120);
        }
        return false;
    }
    private boolean awaitSecondCapture() throws Exception{
        long limit=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<limit){
            if(APP.equals(packageName())&&find(root(),"Stop listening")!=null)return true;
            if(APP.equals(packageName())&&(find(root(),"Wake listening ended. Tap to retry.")!=null||
                find(root(),"Microphone unavailable. Type a command.")!=null||
                find(root(),"On-device speech unavailable. Type your command.")!=null)){
                checkpoint("background-retry-unavailable","Send ↑",false);
                return false; // first foreground Stop only, no claim that background recovery was exercised
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("Explicit second wake test reached neither capture nor honest terminal state");
    }
    private String ownPid() throws Exception{
        String pid=shell("pidof "+APP).trim().replaceAll("\\s+"," ");
        if(!pid.matches("[0-9]+(?: [0-9]+)*"))throw new AssertionError("Expected actual own Phonei process");
        return pid;
    }
    private String launcherPackage() throws Exception{
        String resolve=shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME");
        String launcher="";
        for(String line:resolve.split("\n")){
            String component=line.trim();
            if(component.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))launcher=component.substring(0,component.indexOf('/'));
        }
        if(launcher.isEmpty()||APP.equals(launcher)||launcher.equals("android"))throw new AssertionError("No resolved real launcher");
        return launcher;
    }
    private void openVoiceSettingsFromChat(){
        // Actual ACTION_CLICK may succeed before accessibility replaces Home.
        // Require the real destination, not a stale non-scrollable root.
        settleWakeNavigation();await("Send ↑");openHomeSettings();
        openVoiceSettingsFromSettings();
    }
    private void openVoiceSettingsFromSettings(){
        await("AI & language");settleWakeNavigation();
        tapReachable("Voice & wake word");await("Talk now");settleWakeNavigation();
    }
    private void openTrainedWake(){
        openVoiceSettingsFromChat();tapReachable("Hey Phonei");
    }

    private static String syntheticTemplates() throws Exception{
        JSONArray outer=new JSONArray();
        for(int n=0;n<3;n++){
            JSONArray row=new JSONArray();row.put(1.0);
            for(int i=0;i<240;i++)row.put(i%10==0?0.9:-0.1);
            outer.put(row);
        }
        return outer.toString();
    }

    private boolean micGranted(){return getTargetContext().checkSelfPermission(MIC)==PackageManager.PERMISSION_GRANTED;}

    private void launch(){
        // Instrumentation runs in the app process. Starting an Activity from that
        // background Context can be denied or race HOME on recent Android. Use the
        // emulator shell's explicit launcher action, just as reopening the app,
        // and require actual Status: ok and the real foreground package.
        try{
            String result=shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n "+APP+"/com.phonei.app.MainActivity");
            if(!result.contains("Status: ok")||result.contains("Error:")||result.contains("Exception"))
                throw new AssertionError("Explicit emulator app reopen rejected");
        }catch(Exception failure){throw new AssertionError("Explicit emulator app reopen failed",failure);}
        waitPackage(APP);
        try{ui.waitForIdle(300,2000);}catch(TimeoutException ignored){}
        waitPackage(APP);
    }
    private void backHome(){tap("Back");waitPackage(APP);await("Send ↑");}
    private AccessibilityNodeInfo root(){return ui.getRootInActiveWindow();}
    private String packageName(){
        AccessibilityNodeInfo node=root();return node==null||node.getPackageName()==null?"":node.getPackageName().toString();
    }
    private void waitPackage(String pkg){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){if(pkg.equals(packageName()))return;SystemClock.sleep(150);}
        throw new AssertionError("Expected foreground package "+pkg);
    }
    private void waitPermissionController(){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){if(packageName().contains("permissioncontroller"))return;SystemClock.sleep(150);}
        throw new AssertionError("Native permission controller not visible");
    }
    private void permissionButton(String suffix,String label){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            if(packageName().contains("permissioncontroller")){
                AccessibilityNodeInfo found=findResource(root(),suffix);
                if(found==null)found=find(root(),label);
                if(click(found))return;
            }
            SystemClock.sleep(150);
        }
        throw new AssertionError("Expected permission control "+suffix);
    }
    private static AccessibilityNodeInfo findResource(AccessibilityNodeInfo node,String suffix){
        if(node==null)return null;
        String id=node.getViewIdResourceName();
        if(node.isVisibleToUser()&&id!=null&&id.endsWith("/"+suffix))return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo child=findResource(node.getChild(i),suffix);if(child!=null)return child;
        }
        return null;
    }
    private static boolean equalsLabel(CharSequence v,String label){
        if(v==null)return false;
        String text=v.toString().toLowerCase(Locale.ROOT),needle=label.toLowerCase(Locale.ROOT);
        return text.equals(needle)||text.startsWith(needle+", ");
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node,String label){
        if(node==null)return null;
        if(node.isVisibleToUser()&&(equalsLabel(node.getText(),label)||equalsLabel(node.getContentDescription(),label)))return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo child=find(node.getChild(i),label);if(child!=null)return child;
        }
        return null;
    }
    private static boolean contains(AccessibilityNodeInfo node,String label){
        if(node==null)return false;
        if(node.getText()!=null&&node.getText().toString().contains(label))return true;
        if(node.getContentDescription()!=null&&node.getContentDescription().toString().contains(label))return true;
        for(int i=0;i<node.getChildCount();i++)if(contains(node.getChild(i),label))return true;
        return false;
    }
    private static AccessibilityNodeInfo clickableAncestor(AccessibilityNodeInfo node){
        for(AccessibilityNodeInfo current=node;current!=null;current=current.getParent())if(current.isClickable()&&current.isEnabled())return current;
        return null;
    }
    private static boolean click(AccessibilityNodeInfo node){
        AccessibilityNodeInfo target=clickableAncestor(node);
        return target!=null&&target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }
    private AccessibilityNodeInfo await(String label){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo target=find(root(),label);if(target!=null)return target;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Expected visible label "+label);
    }
    private void tap(String label){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){if(click(find(root(),label)))return;SystemClock.sleep(150);}
        throw new AssertionError("Could not click "+label);
    }
    private void assertAbsent(String label,long duration){
        long until=SystemClock.uptimeMillis()+duration;
        while(SystemClock.uptimeMillis()<until){
            if(find(root(),label)!=null)throw new AssertionError("Unexpected visible "+label);
            SystemClock.sleep(100);
        }
    }
    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo node){
        if(node==null)return null;
        if(node.isVisibleToUser()&&node.isScrollable())return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo child=scrollable(node.getChild(i));if(child!=null)return child;
        }
        return null;
    }
    private void requireReachable(String label){
        // Check backwards as well as forwards: a rebuilt Home may retain its scroll position.
        for(int phase=0;phase<2;phase++)for(int i=0;i<12;i++){
            if(find(root(),label)!=null)return;
            AccessibilityNodeInfo sc=scrollable(root());
            if(sc==null||!sc.performAction(phase==0?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))break;
            SystemClock.sleep(250);
        }
        await(label);
    }
    /** An accessibility node can exist while its card is clipped or not yet clickable. */
    private static AccessibilityNodeInfo findIncludingClipped(AccessibilityNodeInfo node,String label){
        if(node==null)return null;
        if(equalsLabel(node.getText(),label)||equalsLabel(node.getContentDescription(),label))return node;
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo child=findIncludingClipped(node.getChild(i),label);if(child!=null)return child;
        }
        return null;
    }
    /** A fixed native dialog footer is not a child of its independently scrollable body. */
    private static AccessibilityNodeInfo enclosingScroll(AccessibilityNodeInfo target){
        AccessibilityNodeInfo ancestor=target==null?null:target.getParent();
        for(int depth=0;ancestor!=null&&depth<24;depth++,ancestor=ancestor.getParent()){
            if(ancestor.isScrollable()||"android.widget.ScrollView".equals(String.valueOf(ancestor.getClassName())))return ancestor;
        }
        return null;
    }
    private AccessibilityNodeInfo requireReadableTarget(String label){
        long until=SystemClock.uptimeMillis()+24000;
        boolean forward=true,showRequested=false;
        int pageMoves=0,fallbackMoves=0;
        Rect lastViewport=new Rect(),lastBounds=new Rect();
        while(SystemClock.uptimeMillis()<until){
            waitPackage(APP);
            AccessibilityNodeInfo current=root();
            if(current==null){SystemClock.sleep(150);continue;}
            AccessibilityNodeInfo target=clickableAncestor(findIncludingClipped(current,label));
            AccessibilityNodeInfo firstScroll=scrollable(current),container=target==null?firstScroll:enclosingScroll(target);
            Rect viewport=new Rect(),bounds=new Rect(),otherBody=new Rect();
            if(target!=null)target.getBoundsInScreen(bounds);
            // Footer buttons and headers outside a native ScrollView must be
            // tested against their real window bounds, not an unrelated scroll
            // body. Conservative fallback for a missing/clipped accessibility
            // ancestry that still intersects the first scrollable body.
            boolean fixedOutsideBody=false;
            if(target!=null&&container==null&&firstScroll!=null){
                firstScroll.getBoundsInScreen(otherBody);
                if(bounds.isEmpty()||otherBody.isEmpty()||Rect.intersects(bounds,otherBody))container=firstScroll;
                else fixedOutsideBody=true;
            }
            (container==null?current:container).getBoundsInScreen(viewport);
            lastViewport.set(viewport);lastBounds.set(bounds);
            float density=getTargetContext().getResources().getDisplayMetrics().density;
            int margin=Math.max(2,Math.round(2*density)),min=Math.round(48*density);
            if(target!=null&&target.isVisibleToUser()&&bounds.width()>=min&&bounds.height()>=min
                &&bounds.left>=viewport.left&&bounds.right<=viewport.right
                &&bounds.top>=viewport.top+margin&&bounds.bottom<=viewport.bottom-margin){
                if(fixedOutsideBody&&"Close".equals(label)){
                    if(Rect.intersects(bounds,otherBody))throw new AssertionError("Fixed Close overlaps scroll body");
                    evidence("PHONEI_QA_FIXED_CLOSE profile="+profile+" widthPx="+bounds.width()+" heightPx="+bounds.height()
                        +" requiredPx="+min+" windowHeightPx="+viewport.height()+" bodyHeightPx="+otherBody.height()+" bodyOverlap=false");
                }
                return target;
            }
            // A visible fixed target may be waiting for a native dialog layout;
            // retry its real window geometry for the same bounded deadline,
            // never scroll a body that does not contain it to force a pass.
            if(container==null){SystemClock.sleep(150);continue;}
            if(viewport.height()<min)break;
            if(target!=null&&!showRequested){
                showRequested=true;
                // Native requestRectangleOnScreen where supported; the result is re-queried.
                if(target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId())){
                    SystemClock.sleep(350);continue;
                }
            }
            if(target!=null&&!bounds.isEmpty()&&Rect.intersects(bounds,viewport)){
                // A visible sliver isn't a clickable card. Move the actual scroll viewport,
                // above the fixed composer, until the whole actionable target has settled.
                nudgeScroll(viewport,bounds.centerY()>viewport.centerY());
                continue;
            }
            boolean moved=container.performAction(forward?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            if(moved){
                fallbackMoves=0;SystemClock.sleep(280);
                // A stale accessibility scroll can report success without movement.
                // Every other page retry uses a real bounded gesture in the viewport.
                if(++pageMoves%2==0)nudgeScroll(viewport,forward);
            }else{
                // A transiently false native scroll at the top is not proof of the end.
                // Sweep a bounded series of real nudges toward the requested range before
                // reversing, re-querying fresh bounds after every gesture.
                nudgeScroll(viewport,forward);
                if(++fallbackMoves>=8){forward=!forward;fallbackMoves=0;}
            }
        }
        throw new AssertionError("Could not expose complete actionable control "+label+" bounds="+lastBounds+" viewport="+lastViewport);
    }
    private void nudgeScroll(Rect viewport,boolean forward){
        float x=viewport.exactCenterX(),start=viewport.top+viewport.height()*(forward?.70f:.30f);
        float end=viewport.top+viewport.height()*(forward?.37f:.63f);
        long down=SystemClock.uptimeMillis();
        injectSwipeEvent(down,MotionEvent.ACTION_DOWN,x,start);
        for(int i=1;i<=8;i++){
            SystemClock.sleep(35);
            injectSwipeEvent(down,MotionEvent.ACTION_MOVE,x,start+(end-start)*i/8f);
        }
        SystemClock.sleep(120); // finish at rest, reducing an accidental fling
        injectSwipeEvent(down,MotionEvent.ACTION_UP,x,end);
        SystemClock.sleep(350);
    }
    private void injectSwipeEvent(long down,int action,float x,float y){
        MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{if(!ui.injectInputEvent(event,true))throw new AssertionError("QA scroll gesture rejected");}
        finally{event.recycle();}
    }
    private void tapReachable(String label){
        AccessibilityNodeInfo target=requireReadableTarget(label);
        if(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;
        // Only touch the center of a freshly revalidated, fully visible actionable card.
        // The existing next-page assertions still prove the requested action actually happened.
        target=requireReadableTarget(label);
        Rect bounds=new Rect();target.getBoundsInScreen(bounds);
        long down=SystemClock.uptimeMillis();
        injectSwipeEvent(down,MotionEvent.ACTION_DOWN,bounds.exactCenterX(),bounds.exactCenterY());
        SystemClock.sleep(80);
        injectSwipeEvent(down,MotionEvent.ACTION_UP,bounds.exactCenterX(),bounds.exactCenterY());
    }
    private void targetBounds(String label) throws Exception{
        AccessibilityNodeInfo action=clickableAncestor(await(label));
        if(action==null)throw new AssertionError("No actionable target "+label);
        Rect rect=new Rect();action.getBoundsInScreen(rect);
        if(rect.width()<=0||rect.height()<=0)throw new AssertionError("Empty action bounds");
        float density=getTargetContext().getResources().getDisplayMetrics().density;
        evidence("PHONEI_QA_TARGET "+new JSONObject().put("profile",profile).put("label",label)
            .put("widthDp",Math.round(rect.width()/density)).put("heightDp",Math.round(rect.height()/density)));
    }
    private static AccessibilityNodeInfo field(AccessibilityNodeInfo node){
        if(node==null)return null;if(node.isEditable()&&node.isVisibleToUser())return node;
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo found=field(node.getChild(i));if(found!=null)return found;}
        return null;
    }
    private String fieldText(){
        AccessibilityNodeInfo f=field(root());return f==null||f.getText()==null?"":f.getText().toString();
    }
    private void setField(String value){
        long until=SystemClock.uptimeMillis()+WAIT;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo f=field(root());Bundle b=new Bundle();
            b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
            if(f!=null&&f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,b)&&value.equals(fieldText()))return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Could not enter synthetic fixture");
    }
    private void checkpoint(String name,String label,boolean permission) throws Exception{
        if(!name.matches("[a-z0-9-]+"))throw new AssertionError("Invalid fixed screenshot name");
        // No arbitrary foreground windows, messages, or files enter the artifact.
        try{ui.waitForIdle(300,2500);}catch(TimeoutException ignored){}
        if(permission)waitPermissionController();else waitPackage(APP);
        if("device-tools".equals(name))requireReadableTarget(label);
        else if("home-device-target".equals(name)){Rect viewport=new Rect();root().getBoundsInScreen(viewport);completeExpandedAction(label,viewport);}
        else if("settings-privacy".equals(name)||"expanded-settings-voice".equals(name))requireReadableTarget(label);
        else if(label!=null)await(label);
        if(expandedProfile()){
            if("home".equals(name))verifyExpandedComposer(null);
            else if("expanded-composer-draft".equals(name))verifyExpandedComposer("Open calculator");
            else if("approval".equals(name))verifyExpandedApproval();
        }
        if(permission?!packageName().contains("permissioncontroller"):!APP.equals(packageName()))
            throw new AssertionError("Foreground changed before screenshot");
        String path=DIR+"/"+profile+"-"+name+".png";
        // UiAutomation can use Runtime.exec(String), which does not parse shell quotes.
        // Use fixed, separate commands and remove only this run\'s stale checkpoint first.
        shell("rm -f "+path);
        shell("screencap -p "+path);
        String size=shell("stat -c %s "+path).trim();
        if(!size.matches("[0-9]+")||Long.parseLong(size)<=8)throw new AssertionError("Screenshot capture failed for "+name);
        screenshots++;evidence("PHONEI_QA_SCREEN "+profile+"-"+name+".png");
    }
    private String shell(String command) throws Exception{
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command));
            ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[4096];int count;
            while((count=in.read(buffer))!=-1){if(out.size()+count>65536)throw new AssertionError("Unexpected shell output");out.write(buffer,0,count);}
            return out.toString("UTF-8");
        }
    }
    private void evidence(String line){Bundle p=new Bundle();report(p,line);sendStatus(1,p);}
    private static void report(Bundle result,String line){result.putString("stream","\n"+line+"\n");}
}
