package com.phonei.emulator;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Drives the installed Phonei UI through Android accessibility actions. */
public final class PhoneiSmoke extends Instrumentation {
    private static final String PHONEI = "com.phonei.app.dev";
    private static final String SETTINGS = "com.android.settings";
    private static final long UI_TIMEOUT_MS = 16000;
    private UiAutomation ui;
    private int passed, editorAttempt;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            ui = getUiAutomation();
            if(legacySwitchApi())VerifiedEditor26.enable(ui);
            launch(null);
            verifyNavigation();
            verifyLanguagePhrases();
            verifyApprovalsAndSharing();
            verifyPersonalRoutine();
            report(result, "PHONEI_SMOKE_PASS cases=" + passed);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            android.util.Log.e("PhoneiSmoke", "Emulator assertion failed", error);
            if(android.os.Build.VERSION.SDK_INT==26)report(result,"PHONEI_SMOKE_FAIL case="+(passed+1)+" edit="+editorAttempt+" "+error);
            else report(result, "PHONEI_SMOKE_FAIL " + error + "\nVisible UI: " + visibleLabels());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    // Real native shallow routes: empty welcome entries or contextual Actions
    // for an existing chat/shared/routine. Never choose a hidden obsolete tab.
    private void openHomeWorkspace(String entry){
        expect("Menu");
        if(find(ui.getRootInActiveWindow(),"Actions",false)!=null){
            tap("Actions");expect("Close");
        }
        tapWithBackScroll(entry);
    }

    private void openHomeDrawerItem(String entry){
        expect("Menu");tap("Menu");
        expect("New chat");expect("Past chats");expect("Settings");
        tapWithBackScroll(entry);
    }

    private void verifyNavigation() {
        waitPackage(PHONEI);
        openHomeWorkspace("Research anything");
        expect("Prepare search");
        tap("Read a public page");
        expect("Public HTTPS page");
        tap("Cancel");
        tap("Back");
        openHomeDrawerItem("Settings");
        tap("Language & appearance");
        tap("App language");
        tap("English");
        tap("Back");
        tap("Back");
        expect("Send ↑");
        pass("Home, research and settings navigation");
    }

    private void verifyLanguagePhrases() {
        verifyReview("abre la calculadora", "Open calculator");
        verifyReview("wifi ki settings kholo", "Open Wi-Fi settings");
        verifyReview("५ मिनट का टाइमर लगाओ", "Timer: 5 minutes");
        verifyReview("５分のタイマー", "Timer: 5 minutes");
        verifyReview("افتح الإعدادات", "Open system settings");
        verifyOfflineSkills();
        pass("Multilingual composer and built-in offline skills");
    }

    private void setIntelligenceMode(String visibleLabel){
        openHomeDrawerItem("Settings");tapWithBackScroll("AI & offline");
        tapWithBackScroll("Intelligence mode");tap(visibleLabel);
        tapWithBackScroll("Offline skills");expect("Offline skills");tap("Close");
        tap("Back");tap("Back");expect("Send ↑");
    }

    private void verifyOfflineSkills(){
        setIntelligenceMode("Offline commands");
        send("calculate 2+3*4","Send ↑");expect("2+3*4 = 14");
        send("convert 5 km to m","Send ↑");expect("5 km = 5000 m");
        send("how can I change the brightness","Send ↑");
        expect("Local suggestion");tap("Review");
        expect("Open display settings");expect("Allow once");
        if(find(ui.getRootInActiveWindow(),"Always allow",false)!=null)
            throw new AssertionError("Offline suggestion exposed saved approval");
        tap("Cancel");waitPackage(PHONEI);
        send("tell me a fictional story","Send ↑");
        expectContaining("Open-ended chat needs configured cloud AI.");
        launch("how can I change the brightness");
        expect("Analyze ↑");
        send("how can I change the brightness","Analyze ↑");
        expectContaining("Shared text stays analysis-only.");
        if(find(ui.getRootInActiveWindow(),"Local suggestion",false)!=null)
            throw new AssertionError("Shared text entered local suggestion review");
        setIntelligenceMode("Smart Auto");
        // Smart Auto must keep deterministic skills local even without a configured AI session.
        send("calculate 5+6*2","Send ↑");expect("5+6*2 = 17");
        send("how can I change the brightness","Send ↑");
        expect("Local suggestion");
        if(find(ui.getRootInActiveWindow(),"Ask AI instead",false)!=null)
            throw new AssertionError("Cloud alternative shown without ready session");
        tap("Review");expect("Open display settings");expect("Allow once");
        if(find(ui.getRootInActiveWindow(),"Always allow",false)!=null)throw new AssertionError("Smart Auto suggestion borrowed saved approval");
        tap("Cancel");expect("Send ↑");
        verifyFutureOnlyHistory();
        android.util.Log.i("PhoneiSmoke","Built-in offline and Smart Auto arithmetic, conversion, fresh review, abstention and future-only history assertions passed");
    }

    private void verifyFutureOnlyHistory(){
        SharedPreferences prefs=getTargetContext().getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
        if(prefs.getBoolean("historyEnabled",false))throw new AssertionError("Expected history off on fresh fixture");
        send("calculate 7+11","Send ↑");expect("7+11 = 18");
        openHomeDrawerItem("Settings");tapWithBackScroll("Memory & learning");tapHistorySwitch(false);
        if(!prefs.getBoolean("historyEnabled",false))throw new AssertionError("Explicit history enable was not confirmed");
        if(prefs.getString("currentChat","").contains("7+11"))throw new AssertionError("Pre-opt-in conversation saved on toggle");
        tap("Back");tap("Back");expect("Send ↑");expectContainingWithBackScroll("7+11 = 18");
        send("calculate 9+13","Send ↑");expect("9+13 = 22");
        String saved=prefs.getString("currentChat","");
        if(!saved.contains("9+13")||saved.contains("7+11"))throw new AssertionError("History did not retain only post-opt-in messages");
        openHomeDrawerItem("Settings");tapWithBackScroll("Memory & learning");tapHistorySwitch(true);
        if(prefs.getBoolean("historyEnabled",false)||prefs.contains("history")||prefs.contains("currentChat"))
            throw new AssertionError("Atomic history disable did not clear persisted records");
        tap("Back");tap("Back");expect("Send ↑");expectContainingWithBackScroll("9+13 = 22");
        openHomeDrawerItem("New chat");expect("Send ↑");
    }

    private static boolean legacySwitchApi(){return android.os.Build.VERSION.SDK_INT==26||android.os.Build.VERSION.SDK_INT==27;}
    private void tapHistorySwitch(boolean previouslyChecked){
        final String title="Keep chat history on this device";
        if(!legacySwitchApi()){tapWithBackScroll(title);return;}
        // Oreo Switch appends its localized native state text to the accessible
        // title, even with showText=false. Use the same platform theme defaults;
        // this unattached reference widget never changes actual app state.
        final String[] suffix=new String[2];
        runOnMainSync(()->{
            android.widget.Switch reference=new android.widget.Switch(new android.view.ContextThemeWrapper(
                getTargetContext(),android.R.style.Theme_Material_Light_NoActionBar));
            suffix[0]=reference.getTextOff()==null?"":reference.getTextOff().toString();
            suffix[1]=reference.getTextOn()==null?"":reference.getTextOn().toString();
        });
        if(suffix[0].isEmpty()||suffix[1].isEmpty()||suffix[0].equals(suffix[1]))
            throw new AssertionError("Native Oreo Switch state labels unavailable");
        final long until=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;
        boolean clicked=false;
        while(SystemClock.uptimeMillis()<until){
            AccessibilityNodeInfo root=VerifiedEditor26.targetRoot(ui,PHONEI),target=null;
            try{
                boolean expected=clicked?!previouslyChecked:previouslyChecked;
                if(root!=null)target=findHistorySwitch(root,title,suffix[expected?1:0],expected);
                if(target!=null&&target.refresh()&&target.isVisibleToUser()&&target.isEnabled()&&target.isClickable()
                        &&target.isCheckable()&&target.isChecked()==expected
                        &&target.getClassName()!=null&&"android.widget.Switch".contentEquals(target.getClassName())
                        &&target.getPackageName()!=null&&PHONEI.contentEquals(target.getPackageName())
                        &&LegacySwitchLabel.matches(title,suffix[expected?1:0],target.getText())){
                    if(clicked)return; // verify the actual updated native control after the redraw
                    clicked=target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                }
            }finally{if(target!=null)target.recycle();if(root!=null)root.recycle();}
            SystemClock.sleep(180);
        }
        throw new AssertionError("Expected exact visible native history switch "+(clicked?"new checked state":"before click"));
    }
    private static AccessibilityNodeInfo findHistorySwitch(AccessibilityNodeInfo n,String title,String suffix,boolean checked){
        if(n==null||n.getPackageName()==null||!PHONEI.contentEquals(n.getPackageName()))return null;
        if(n.getClassName()!=null&&"android.widget.Switch".contentEquals(n.getClassName())&&n.isVisibleToUser()
                &&n.isEnabled()&&n.isClickable()&&n.isCheckable()&&n.isChecked()==checked
                &&LegacySwitchLabel.matches(title,suffix,n.getText())){
            android.graphics.Rect bounds=new android.graphics.Rect();n.getBoundsInScreen(bounds);
            if(!bounds.isEmpty())return AccessibilityNodeInfo.obtain(n);
        }
        for(int i=0;i<n.getChildCount();i++){
            AccessibilityNodeInfo child=n.getChild(i);
            if(child==null)continue;
            try{AccessibilityNodeInfo found=findHistorySwitch(child,title,suffix,checked);if(found!=null)return found;}
            finally{child.recycle();}
        }
        return null;
    }

    private void verifyApprovalsAndSharing() {
        send("Open settings", "Send ↑");
        expect("Open system settings");
        tap("Allow once");
        returnFromSettings();

        send("सेटिंग्स खोलें", "Send ↑");
        expect("Allow once");
        tap("Always allow");
        tap("Save and open");
        returnFromSettings();

        send("phone settings kholo", "Send ↑");
        returnFromSettings();

        verifyNativePhoneShortcut();
        launch("Open settings");
        expect("Analyze ↑");
        openHomeWorkspace("Control my phone");tapWithScroll("System settings");
        expect("Finish or discard your shared analysis draft first.");
        if(find(ui.getRootInActiveWindow(),"Allow once",false)!=null)
            throw new AssertionError("Shared analysis draft entered Phone shortcut review");
        waitPackage(PHONEI);tap("Chat");expect("Analyze ↑");
        send("Open settings", "Analyze ↑");
        expectContaining("AI is not connected yet");
        waitPackage(PHONEI);

        openHomeDrawerItem("Settings");
        tapWithScroll("Permissions & privacy");
        tap("Action approvals");
        tap("Open system settings");
        tap("Revoke");
        expect("No saved action approvals.");
        tap("Back");
        expect("Android app permissions");
        tap("Back");
        expect("AI & language");
        tap("Back");
        expect("Send ↑");
        verifyReview("Open settings", "Open system settings");
        pass("Real Settings handoff, allow once, saved scope, shared text isolation and revoke");
    }

    private void verifyNativePhoneShortcut(){
        final String unsent="qa unsent phone draft";
        setField(0,unsent);
        openHomeWorkspace("Control my phone");tapWithScroll("System settings");
        expect("Open system settings");expect("Allow once");
        if(find(ui.getRootInActiveWindow(),"Always allow",false)!=null||
            find(ui.getRootInActiveWindow(),"Replace current draft?",false)!=null)
            throw new AssertionError("Shortcut attempted saved scope or draft replacement");
        tap("Cancel");expect("Cancelled.");waitPackage(PHONEI);expect("Control my phone");
        // Background the real modal without choosing anything, then return. No stale
        // approval may launch or preserve a confirmable modal after onPause.
        tapWithBackScroll("System settings");expect("Allow once");
        if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))throw new AssertionError("Could not background shortcut review");
        long away=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;boolean launcher=false;
        while(SystemClock.uptimeMillis()<away){
            AccessibilityNodeInfo n=ui.getRootInActiveWindow();
            if(n!=null&&n.getPackageName()!=null&&!PHONEI.contentEquals(n.getPackageName())&&!SETTINGS.contentEquals(n.getPackageName())){launcher=true;break;}
            SystemClock.sleep(150);
        }
        if(!launcher)throw new AssertionError("Shortcut review did not reach launcher");
        launch(null);waitPackage(PHONEI);expect("Control my phone");
        if(find(ui.getRootInActiveWindow(),"Allow once",false)!=null)throw new AssertionError("Stale shortcut review survived background");
        tapWithBackScroll("System settings");expect("Allow once");
        tap("Allow once");waitPackage(SETTINGS);
        if(!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))throw new AssertionError("Native shortcut back rejected");
        waitPackage(PHONEI);expect("Control my phone");
        expect("Request handed to Android. Check the other app.");
        tap("Chat");expect("Send ↑");List<AccessibilityNodeInfo> fields=new ArrayList<>();
        collectFields(ui.getRootInActiveWindow(),fields);
        if(fields.isEmpty()||!unsent.contentEquals(fields.get(0).getText()))throw new AssertionError("Native shortcut edited unsent draft");
        setField(0,"");
        android.util.Log.i("PhoneiSmoke","Fixed native shortcut reviewed despite saved scope; cancel, Settings handoff and draft intact");
    }

    private void verifyPersonalRoutine() {
        openHomeDrawerItem("New chat");
        openHomeWorkspace("Automate my tasks");
        tap("Teach a command");
        setField(0, "शुरू काम");
        setField(1, "Open Wi-Fi settings; abre los ajustes");
        tap("Save");

        tapWithScroll("Edit steps");
        expect("Edit routine steps");
        setField(0, "Open camera; abre los ajustes");
        tap("Cancel");
        expect("Open Wi-Fi settings");

        tapWithScroll("Edit steps");
        expect("Edit routine steps");
        setField(0, "Call 1234567890");
        tap("Save");
        // A rejected edit leaves the same dialog open for correction.
        expect("Edit routine steps");
        setField(0, "Open settings; abre los ajustes");
        tap("Save");
        expect("Open settings");
        waitPackage(PHONEI);

        verifyRoutineReadinessUi();
        verifyReminderUi();
        verifyMultipleReminderUi();
        tapWithBackScroll("Review routine, शुरू काम");
        send("शुरू काम", "Send ↑");
        expectContaining("Your learned offline routine is ready.");
        openHomeDrawerItem("New chat");expect("Start a new chat?");tap("Keep current chat");
        openHomeWorkspace("Control my phone");expect("Quick controls");tapWithScroll("System settings");
        expect("Finish or cancel your active routine first.");
        if(find(ui.getRootInActiveWindow(),"Allow once",false)!=null)throw new AssertionError("Shortcut bypassed active routine");
        waitPackage(PHONEI);tap("Chat");
        tapWithScroll("Review next step");
        expect("Open system settings");
        tap("Allow once");
        returnFromSettings();
        // Recreate the Activity after a native handoff. The new card must wait for result,
        // not redispatch the handoff or skip to the next step.
        try {
            if(!ui.setRotation(UiAutomation.ROTATION_FREEZE_90))throw new AssertionError("Rotation rejected");
            waitOrientation(true);
            if(!ui.setRotation(UiAutomation.ROTATION_FREEZE_0))throw new AssertionError("Portrait rejected");
            waitOrientation(false);
        } finally { ui.setRotation(UiAutomation.ROTATION_UNFREEZE); }
        waitPackage(PHONEI);
        expectContainingWithBackScroll("Recovered routine.");
        tapWithScroll("Step succeeded · continue");
        expectContaining("Result confirmed.");
        tapWithScroll("Review next step");
        expect("Open system settings");
        tap("Cancel");
        tapWithScroll("Cancel routine");
        expectContaining("Routine stopped.");
        verifyCancelledRemindersAfterRecreation();
        verifyTeachingUi();
        pass("Local routine edits, reminders, teaching and result confirmation");
    }

    private void verifyRoutineReadinessUi(){
        tapWithBackScroll("Check routine readiness, शुरू काम");
        expect("Routine readiness");
        expectContaining("Dry run only. No actions launched.");
        expectContaining("Open system settings");
        expectContaining("Repeats an earlier step.");
        expectContaining("Android can hide apps from this check.");
        if(find(ui.getRootInActiveWindow(),"Allow once",false)!=null||find(ui.getRootInActiveWindow(),"Always allow",false)!=null)
            throw new AssertionError("Dry run exposed an approval");
        tap("Close");waitPackage(PHONEI);
        // The existing routine smoke still separately opens review and explicitly allows the first step.
        android.util.Log.i("PhoneiSmoke","Routine readiness dry run and duplicate warning passed; no native action approved.");
    }

    /** UI only: verify explicit setup and cancellation, not timed delivery. */
    private void verifyReminderUi(){
        String route="शुरू काम",control="Routine reminder, "+route;
        openReminderDialog(control,route);
        long firstStart=System.currentTimeMillis();
        tapReminderChoice("Remind in 15 minutes");

        if(android.os.Build.VERSION.SDK_INT>=33){
            expect("Allow reminder notifications?");
            tap("Allow notifications");
            tapAny("Don't allow","Don’t allow");
            waitPackage(PHONEI);
            openReminderDialog(control,route);
            assertReminderNotActive(route,"Permission denial armed a reminder");
            tapReminderChoice("Remind in 15 minutes");
            expect("Allow reminder notifications?");
            tap("Allow notifications");
            tap("Allow");
            waitPackage(PHONEI);
            openReminderDialog(control,route);
            assertReminderNotActive(route,"Notification permission alone armed a reminder");
            firstStart=System.currentTimeMillis();
            tapReminderChoice("Remind in 15 minutes");
        }
        waitPackage(PHONEI);
        openReminderDialog(control,route);
        String first=readReminderDue(route,firstStart,15*60*1000L);
        expect("Cancel reminder");
        long replacementStart=System.currentTimeMillis();
        tapReminderChoice("Remind in 1 hour");
        waitPackage(PHONEI);
        openReminderDialog(control,route);
        String replacement=readReminderDue(route,replacementStart,60*60*1000L);
        if(first.equals(replacement))throw new AssertionError("Replacement did not change reminder time: "+first);
        tapReminderChoice("Cancel reminder");
        openReminderDialog(control,route);
        expectReminderText(route,"Reminder cancelled.",false);
        assertReminderNotActive(route,"Cancelled reminder still presented as active");
        closeReminderDialog();
        waitPackage(PHONEI);
        android.util.Log.i("PhoneiSmoke","Reminder UI assertions passed (no delivery claim)");
    }

    /** Two schedules, no implicit eviction, nominal overlap refusal and independent cancel. */
    private void verifyMultipleReminderUi(){
        String firstName="शुरू काम",firstControl="Routine reminder, "+firstName,secondName="qa quiet focus";
        String secondControl="Routine reminder, "+secondName;
        openReminderDialog(firstControl,firstName);
        long firstStart=System.currentTimeMillis();
        tapReminderChoice("Remind in 15 minutes");
        openReminderDialog(firstControl,firstName);
        String firstDue=readReminderDue(firstName,firstStart,15*60*1000L);
        closeReminderDialog();

        tapWithBackScroll("Teach a command");
        setField(0,secondName);
        setField(1,"Open calculator");
        tap("Save");
        openReminderDialog(secondControl,secondName);
        tapReminderChoice("Remind in 15 minutes"); // Known nominal overlap with first.
        waitPackage(PHONEI);
        openReminderDialog(secondControl,secondName);
        assertReminderNotActive(secondName,"Overlapping second reminder was scheduled");
        long secondStart=System.currentTimeMillis();
        tapReminderChoice("Remind in 1 hour");
        waitPackage(PHONEI);

        openReminderDialog(secondControl,secondName);
        String secondDue=readReminderDue(secondName,secondStart,60*60*1000L);
        if(firstDue.equals(secondDue))throw new AssertionError("Independent due times were not stored: "+firstDue);
        tapReminderChoice("Cancel reminder");
        openReminderDialog(secondControl,secondName);
        expectReminderText(secondName,"Reminder cancelled.",false);
        closeReminderDialog();

        openReminderDialog(firstControl,firstName);
        String retained=expectReminderText(firstName,"Saved reminder:",true).getText().toString();
        if(!firstDue.equals(retained))throw new AssertionError("Cancelling second reminder changed the first: "+firstDue+" -> "+retained);
        tapReminderChoice("Cancel reminder");
        openReminderDialog(firstControl,firstName);
        expectReminderText(firstName,"Reminder cancelled.",false);
        closeReminderDialog();
        waitPackage(PHONEI);
        android.util.Log.i("PhoneiSmoke","Independent reminders and overlap/cancel assertions passed (no timed delivery claim)");
    }

    private void verifyCancelledRemindersAfterRecreation(){
        openHomeDrawerItem("New chat");
        openHomeWorkspace("Automate my tasks");
        openReminderDialog("Routine reminder, शुरू काम","शुरू काम");
        expectReminderText("शुरू काम","Reminder cancelled.",false);
        assertReminderNotActive("शुरू काम","First cancelled reminder appeared active after recreation");
        closeReminderDialog();
        openReminderDialog("Routine reminder, qa quiet focus","qa quiet focus");
        expectReminderText("qa quiet focus","Reminder cancelled.",false);
        assertReminderNotActive("qa quiet focus","Second cancelled reminder appeared active after recreation");
        closeReminderDialog();
        waitPackage(PHONEI);
    }

    private void startTeachingUi(){
        tapWithBackScroll("Teach by doing");
        tap("Start teaching");
        expectContainingWithBackScroll("Confirmed steps: 0 / 5");
    }

    /** Real Settings handoffs only; no clocks, recordings or external app inspection. */
    private void verifyTeachingUi(){
        tap("Back");
        expect("Send ↑");
        // Seed an ordinary direct approval. Teaching must still show Allow once.
        send("Open settings","Send ↑");
        tap("Always allow");
        tap("Save and open");
        returnFromSettings();
        openHomeDrawerItem("New chat");
        openHomeWorkspace("Automate my tasks");
        startTeachingUi();
        send("Search for synthetic private query","Send ↑");
        expectContainingWithBackScroll("This is not a supported local teaching action.");
        send("Open settings","Send ↑");
        expect("Allow once");
        if(find(ui.getRootInActiveWindow(),"Always allow",false)!=null)
            throw new AssertionError("Teaching exposed saved approval scope");
        tap("Allow once");returnFromSettings();
        tapWithScroll("Action worked · record step");
        expectContainingWithBackScroll("Confirmed steps: 1 / 5");
        send("Open settings","Send ↑");
        tap("Allow once");returnFromSettings();
        // Stop before confirming the second handoff; it must not enter the saved draft.
        tapWithScroll("Stop and review");
        expectContainingWithBackScroll("Teaching stopped. Unconfirmed actions were not recorded.");
        expectTeachingCount(1);
        tapWithScroll("Review and save teaching");
        expect("Save taught routine");
        expect("Open settings");
        setField(0,"qa taught settings");
        setField(1,"Search for synthetic private query");
        tap("Save");
        expect("Save taught routine");
        setField(1,"Open settings; Open calculator");
        tap("Save");
        expect("Automate my tasks");
        // Returning from Save can restore the list near the new card instead of the
        // heading. Verify the heading by navigating back to it, then the exact saved card.
        expectContainingWithBackScroll("Your offline routines");
        expectTaughtRoutineCard();
        tapWithScroll("Review routine, qa taught settings");
        send("qa taught settings","Send ↑");
        tapWithScroll("Review next step");expect("Allow once");
        tap("Cancel");tapWithScroll("Cancel routine");
        expectContaining("Routine stopped.");

        // Discard a second empty teaching draft, then recreate with a pending result.
        openHomeDrawerItem("New chat");openHomeWorkspace("Automate my tasks");startTeachingUi();
        tapWithScroll("Discard teaching");
        expectContaining("Teaching draft discarded.");
        openHomeDrawerItem("New chat");openHomeWorkspace("Automate my tasks");startTeachingUi();
        send("Open settings","Send ↑");tap("Allow once");returnFromSettings();
        try {
            if(!ui.setRotation(UiAutomation.ROTATION_FREEZE_90))throw new AssertionError("Teaching rotation rejected");
            waitOrientation(true);
            waitPackage(PHONEI);
            expectContainingWithBackScroll("Teaching stopped when Phonei reopened.");
            if(find(ui.getRootInActiveWindow(),"Action worked · record step",false)!=null)
                throw new AssertionError("Unconfirmed teaching action restored after recreation");
            if(!ui.setRotation(UiAutomation.ROTATION_FREEZE_0))throw new AssertionError("Teaching portrait rejected");
            waitOrientation(false);
        }finally{ui.setRotation(UiAutomation.ROTATION_UNFREEZE);}
        waitPackage(PHONEI);
        expect("Send ↑");
        if(find(ui.getRootInActiveWindow(),"Action worked · record step",false)!=null)
            throw new AssertionError("Teaching was replayed on second recreation");
        android.util.Log.i("PhoneiSmoke","Teach by doing assertions passed (no timer/alarm execution)");
    }

    /** Observe one settled dialog root: never read timing from the underlying route card. */
    private boolean reminderModal(AccessibilityNodeInfo root,String route){
        return root!=null&&root.getPackageName()!=null&&PHONEI.contentEquals(root.getPackageName())
            &&find(root,"Routine reminder",false)!=null&&find(root,route,false)!=null
            &&find(root,"Close",false)!=null&&find(root,"Remind in 15 minutes",false)!=null;
    }
    private void openReminderDialog(String control,String route){
        waitReminderClosed();
        tapWithBackScroll(control);
        long deadline=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;
        while(SystemClock.uptimeMillis()<deadline){
            if(reminderModal(ui.getRootInActiveWindow(),route))return;
            SystemClock.sleep(180);
        }
        throw new AssertionError("Expected settled reminder dialog for "+route);
    }
    private void waitReminderClosed(){
        long deadline=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;
        while(SystemClock.uptimeMillis()<deadline){
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(find(root,"Close",false)==null&&find(root,"Remind in 15 minutes",false)==null)return;
            SystemClock.sleep(180);
        }
        throw new AssertionError("Previous reminder dialog did not close");
    }
    private void closeReminderDialog(){tap("Close");waitReminderClosed();}
    private void tapReminderChoice(String choice){tapWithScroll(choice);waitReminderClosed();}
    private AccessibilityNodeInfo expectReminderText(String route,String label,boolean partial){
        long deadline=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;
        while(SystemClock.uptimeMillis()<deadline){
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(reminderModal(root,route)){
                AccessibilityNodeInfo node=find(root,label,partial);
                if(node!=null)return node;
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError("Expected "+label+" inside reminder dialog for "+route);
    }
    private void assertReminderNotActive(String route,String message){
        AccessibilityNodeInfo root=ui.getRootInActiveWindow();
        if(!reminderModal(root,route)||find(root,"Cancel reminder",false)!=null
                ||find(root,"Saved reminder:",true)!=null)throw new AssertionError(message+" ("+route+")");
    }
    private String readReminderDue(String route,long requestStart,long delay){
        String displayed=expectReminderText(route,"Saved reminder:",true).getText().toString();
        String prefix="Saved reminder: ";int separator=displayed.indexOf(" · ");
        if(!displayed.startsWith(prefix)||separator<=prefix.length())throw new AssertionError("Unreadable due label: "+displayed);
        String date=displayed.substring(prefix.length(),separator);
        java.text.DateFormat parser=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT);
        parser.setLenient(false);
        java.text.ParsePosition position=new java.text.ParsePosition(0);
        java.util.Date due=parser.parse(date,position);
        long latest=System.currentTimeMillis()+delay+60000L;
        long earliest=requestStart+delay-60000L; // SHORT format truncates seconds.
        if(due==null||position.getIndex()!=date.length()||due.getTime()<earliest||due.getTime()>latest)
            throw new AssertionError("Wrong due for "+route+" expected delay "+delay+"ms: "+displayed
                +" range "+earliest+".."+latest);
        return displayed;
    }

    private void expectTaughtRoutineCard(){
        long deadline=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;
        while(SystemClock.uptimeMillis()<deadline){
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            AccessibilityNodeInfo control=find(root,"Review routine, qa taught settings",false);
            if(control!=null){
                for(AccessibilityNodeInfo card=control.getParent();card!=null;card=card.getParent()){
                    if(find(card,"qa taught settings",false)==null)continue;
                    if(find(card,"2 reviewed steps",false)!=null&&find(card,"Open settings",false)!=null
                            &&find(card,"Open calculator",false)!=null)return;
                    // A real named card is visible but its step labels may be clipped.
                    break;
                }
            }
            AccessibilityNodeInfo scroll=findScrollable(root);
            if(scroll!=null)scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            SystemClock.sleep(400);
        }
        throw new AssertionError("Expected saved qa taught settings card with its two reviewed steps");
    }

    private void tapAny(String... labels){
        long until=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;
        while(SystemClock.uptimeMillis()<until){
            for(String label:labels){
                AccessibilityNodeInfo node=find(ui.getRootInActiveWindow(),label,false);
                if(node!=null&&tryClick(node))return;
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError("Could not click any expected permission action "+java.util.Arrays.toString(labels));
    }
    private void tapWithBackScroll(String label){
        for(int i=0;i<6;i++){
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(find(root,label,false)!=null){tap(label);return;}
            AccessibilityNodeInfo scroll=findScrollable(root);
            if(scroll!=null)scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            SystemClock.sleep(400);
        }
        tapWithScroll(label);
    }
    private void waitOrientation(boolean landscape){
        long end=SystemClock.uptimeMillis()+UI_TIMEOUT_MS;
        while(SystemClock.uptimeMillis()<end){
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(root!=null&&PHONEI.contentEquals(root.getPackageName())){
                android.graphics.Rect rect=new android.graphics.Rect();
                root.getBoundsInScreen(rect);
                if((rect.width()>rect.height())==landscape&&rect.width()>0&&rect.height()>0)return;
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError("Phonei did not rotate");
    }

    // The rebuilt transcript may restore an offset before OR after the teaching
    // review card. Require the real visible exact count, searching both directions.
    private void expectTeachingCount(int count){
        String label="Confirmed steps: "+count+" / 5";
        for(int direction:new int[]{AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD}){
            for(int attempt=0;attempt<10;attempt++){
                AccessibilityNodeInfo root=ui.getRootInActiveWindow();
                AccessibilityNodeInfo found=find(root,label,false);
                if(found!=null){
                    android.graphics.Rect bounds=new android.graphics.Rect();
                    found.getBoundsInScreen(bounds);
                    if(!bounds.isEmpty())return;
                }
                AccessibilityNodeInfo scroll=findScrollable(root);
                if(scroll==null)break;
                boolean moved=scroll.performAction(direction);
                SystemClock.sleep(250);
                if(!moved)break;
            }
        }
        AccessibilityNodeInfo last=waitNode(label,false);
        android.graphics.Rect bounds=new android.graphics.Rect();
        last.getBoundsInScreen(bounds);
        if(bounds.isEmpty())throw new AssertionError("Teaching count exists but is not visible");
    }

    private void expectContainingWithBackScroll(String label){
        for(int i=0;i<6;i++){
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(find(root,label,true)!=null)return;
            AccessibilityNodeInfo scroll=findScrollable(root);
            if(scroll!=null)scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            SystemClock.sleep(400);
        }
        expectContaining(label);
    }

    private void verifyReview(String phrase, String title) {
        send(phrase, "Send ↑");
        expect(title);
        tap("Cancel");
    }

    private void launch(String sharedText) {
        Intent intent = new Intent(sharedText == null ? Intent.ACTION_MAIN : Intent.ACTION_SEND)
            .setClassName(PHONEI, "com.phonei.app.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (sharedText != null) intent.setType("text/plain").putExtra(Intent.EXTRA_TEXT, sharedText);
        getTargetContext().startActivity(intent);
    }

    private void returnFromSettings() {
        waitPackage(SETTINGS);
        if (!ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) throw new AssertionError("Back action rejected");
        waitPackage(PHONEI);
        expect("Send ↑");
    }

    private void send(String phrase, String button) {
        setField(0, phrase);
        tap(button);
    }

    private void setField(int index, String value) {
        if(android.os.Build.VERSION.SDK_INT==26){
            editorAttempt++;
            VerifiedEditor26.set(ui,getTargetContext(),index,value,UI_TIMEOUT_MS);return;
        }
        long until = SystemClock.uptimeMillis() + UI_TIMEOUT_MS;
        while (SystemClock.uptimeMillis() < until) {
            List<AccessibilityNodeInfo> fields = new ArrayList<>();
            collectFields(ui.getRootInActiveWindow(), fields);
            if (fields.size() > index) {
                Bundle text = new Bundle();
                text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
                if (fields.get(index).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)) return;
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError("Could not enter text into field " + index);
    }

    private static void collectFields(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> fields) {
        if (node == null) return;
        if (node.isEditable() && node.isVisibleToUser()) fields.add(node);
        for (int i = 0; i < node.getChildCount(); i++) collectFields(node.getChild(i), fields);
    }

    private void waitPackage(String expected) {
        long until = SystemClock.uptimeMillis() + UI_TIMEOUT_MS;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null && root.getPackageName() != null && expected.contentEquals(root.getPackageName())) return;
            SystemClock.sleep(180);
        }
        throw new AssertionError("Expected foreground package " + expected);
    }

    private void expect(String label) {
        waitNode(label, false);
    }

    private void expectContaining(String label) {
        waitNode(label, true);
    }

    private void tap(String label) {
        long until = SystemClock.uptimeMillis() + UI_TIMEOUT_MS;
        boolean found = false;
        while (SystemClock.uptimeMillis() < until) {
            // Re-query after a dialog dismissal or screen rebuild invalidates a node.
            AccessibilityNodeInfo target = find(ui.getRootInActiveWindow(), label, false);
            if (target != null) {
                found = true;
                if (tryClick(target)) return;
            }
            SystemClock.sleep(180);
        }
        throw new AssertionError((found ? "Could not click " : "Expected visible label ") + label);
    }

    private void tapWithScroll(String label) {
        for (int i = 0; i < 6; i++) {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            AccessibilityNodeInfo target = find(root, label, false);
            if (target != null) {
                tap(label);
                return;
            }
            AccessibilityNodeInfo scroll = findScrollable(root);
            if (scroll != null) scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            SystemClock.sleep(400);
        }
        tap(label);
    }

    private boolean tryClick(AccessibilityNodeInfo node) {
        for (AccessibilityNodeInfo current = node; current != null; current = current.getParent()) {
            if (current.isEnabled() && current.isClickable()
                    && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        }
        return false;
    }

    private AccessibilityNodeInfo waitNode(String label, boolean partial) {
        long until = SystemClock.uptimeMillis() + UI_TIMEOUT_MS;
        while (SystemClock.uptimeMillis() < until) {
            AccessibilityNodeInfo node = find(ui.getRootInActiveWindow(), label, partial);
            if (node != null) return node;
            SystemClock.sleep(180);
        }
        throw new AssertionError("Expected visible label " + label);
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String label, boolean partial) {
        if (node == null) return null;
        if (node.isVisibleToUser() && (matches(node.getText(), label, partial)
                || matches(node.getContentDescription(), label, partial))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = find(node.getChild(i), label, partial);
            if (child != null) return child;
        }
        return null;
    }

    private static boolean matches(CharSequence value, String label, boolean partial) {
        if (value == null) return false;
        String text = value.toString().toLowerCase(Locale.ROOT);
        String expected = label.toLowerCase(Locale.ROOT);
        return partial ? text.contains(expected) : text.equals(expected) || text.startsWith(expected + ", ");
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isVisibleToUser() && node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = findScrollable(node.getChild(i));
            if (child != null) return child;
        }
        return null;
    }

    private String visibleLabels() {
        if (ui == null) return "";
        StringBuilder labels = new StringBuilder();
        collectLabels(ui.getRootInActiveWindow(), labels);
        return labels.toString();
    }

    private static void collectLabels(AccessibilityNodeInfo node, StringBuilder result) {
        if (node == null || result.length() >= 3000) return;
        if (node.isVisibleToUser() && node.getText() != null) result.append(node.getText()).append(" | ");
        for (int i = 0; i < node.getChildCount(); i++) collectLabels(node.getChild(i), result);
    }

    private void pass(String name) {
        passed++;
        Bundle progress = new Bundle();
        report(progress, "PASS " + name);
        sendStatus(1, progress);
    }

    private static void report(Bundle bundle, String text) {
        bundle.putString("stream", "\n" + text + "\n");
    }

}
