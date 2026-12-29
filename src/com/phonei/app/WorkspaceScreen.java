package com.phonei.app;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.LinearLayout;
import java.util.Map;

/** Purpose-built native workflows. Fixed Phone tiles open a one-time review; parameterized examples stay editable. */
final class WorkspaceScreen {
    static boolean isWorkspace(String page){return page.equals("device")||page.equals("research")||page.equals("automate");}
    static void render(MainActivity a,String page){
        switch(page){
            case "device":
                a.base(a.tr("Control my phone","मेरा फ़ोन नियंत्रित करें"),false);
                a.phoneActionStatus=a.txt("",13,a.muted);
                a.phoneActionStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                a.phoneActionStatus.setVisibility(View.GONE);
                a.root.addView(a.phoneActionStatus,a.root.indexOfChild(a.scroll),new LinearLayout.LayoutParams(-1,-2));
                ScreenWidgets.group(a,a.content,a.tr("Quick controls","त्वरित नियंत्रण"));
                ScreenWidgets.tiles(a,a.content,
                    shortcut(a,"wifi",a.tr("Wi-Fi","वाई-फ़ाई"),a.tr("Open Android Wi-Fi settings","Android वाई-फ़ाई सेटिंग्स खोलें"),Command.Kind.WIFI,UiDesign.Tone.DEVICE),
                    shortcut(a,"bluetooth",a.tr("Bluetooth","ब्लूटूथ"),a.tr("Open Android Bluetooth settings","Android ब्लूटूथ सेटिंग्स खोलें"),Command.Kind.BLUETOOTH,UiDesign.Tone.DEVICE),
                    shortcut(a,"☼",a.tr("Display","डिस्प्ले"),a.tr("Brightness and screen settings","चमक और स्क्रीन सेटिंग्स"),Command.Kind.DISPLAY,UiDesign.Tone.DEVICE),
                    shortcut(a,"♪",a.tr("Sound","आवाज़"),a.tr("Volume and sound settings","वॉल्यूम और आवाज़ सेटिंग्स"),Command.Kind.SOUND,UiDesign.Tone.DEVICE));
                a.showFrequentAction(false);
                ScreenWidgets.group(a,a.content,a.tr("Device settings","डिवाइस सेटिंग्स"));
                ScreenWidgets.tiles(a,a.content,
                    shortcut(a,"▰",a.tr("Battery","बैटरी"),a.tr("Open battery settings","बैटरी सेटिंग्स खोलें"),Command.Kind.BATTERY,UiDesign.Tone.DEVICE),
                    shortcut(a,"⌑",a.tr("Storage","स्टोरेज"),a.tr("Open storage settings","स्टोरेज सेटिंग्स खोलें"),Command.Kind.STORAGE,UiDesign.Tone.DEVICE),
                    shortcut(a,"◷",a.tr("Date & time","तारीख और समय"),a.tr("Open date and time settings","समय सेटिंग्स खोलें"),Command.Kind.DATE_TIME,UiDesign.Tone.DEVICE),
                    shortcut(a,"↗",a.tr("Data usage","डेटा उपयोग"),a.tr("Open data usage settings","डेटा सेटिंग्स खोलें"),Command.Kind.DATA_USAGE,UiDesign.Tone.DEVICE),
                    shortcut(a,"✳",a.tr("Phonei notifications","Phonei नोटिफिकेशन"),a.tr("Open Phonei notification settings","Phonei नोटिफिकेशन सेटिंग्स खोलें"),Command.Kind.NOTIFICATIONS,UiDesign.Tone.DEVICE),
                    shortcut(a,"◇",a.tr("System settings","सिस्टम सेटिंग्स"),a.tr("Open system settings","सिस्टम सेटिंग्स खोलें"),Command.Kind.SETTINGS,UiDesign.Tone.DEVICE));
                ScreenWidgets.group(a,a.content,a.tr("Tools","उपकरण"));
                ScreenWidgets.tiles(a,a.content,
                    draft(a,"◷",a.tr("Alarm","अलार्म"),a.tr("Edit a sample alarm time","अलार्म का समय बदलें"),"Set an alarm for 7 AM",UiDesign.Tone.DEVICE),
                    draft(a,"◴",a.tr("Timer","टाइमर"),a.tr("Edit a sample duration","समय बदलें"),"Set a timer for 5 minutes",UiDesign.Tone.DEVICE),
                    shortcut(a,"▦",a.tr("Calculator","कैलकुलेटर"),a.tr("Open calculator","कैलकुलेटर खोलें"),Command.Kind.CALCULATOR,UiDesign.Tone.DEVICE),
                    shortcut(a,"◎",a.tr("Camera","कैमरा"),a.tr("Open camera","कैमरा खोलें"),Command.Kind.CAMERA,UiDesign.Tone.DEVICE));
                break;
            case "research":
                a.base(a.tr("Research anything","कुछ भी खोजें"),false);
                // Query is user-entered and never silently submitted.
                EditText search=new EditText(a);search.setSingleLine();search.setTextColor(a.fg);search.setHintTextColor(a.muted);
                String prompt=a.tr("What do you want to find?","क्या खोजना चाहते हैं?");
                if(InputPresentationPolicy.persistentResearchPrompt(a.availableWidth(),a.getResources().getConfiguration().fontScale)){
                    // Preserve the single-line value contract but let its accessible prompt wrap.
                    search.setId(View.generateViewId());
                    TextView promptLabel=a.txt(prompt,15,a.muted);promptLabel.setLabelFor(search.getId());
                    a.content.addView(promptLabel,new LinearLayout.LayoutParams(-1,-2));a.gap(a.content,6);
                }else search.setHint(prompt);
                search.setBackground(ScreenWidgets.surface(a,a.design.surface,a.design.border,16));search.setPadding(a.dp(14),a.dp(12),a.dp(14),a.dp(12));
                a.content.addView(search,new android.widget.LinearLayout.LayoutParams(-1,-2));a.gap(a.content,10);
                Runnable prepareSearch=()->{
                    String query=search.getText().toString().trim();
                    if(query.isEmpty()){search.setError(a.tr("Enter a search topic","खोज का विषय लिखें"));return;}
                    if(query.length()>400){search.setError(a.tr("Use up to 400 characters","अधिकतम 400 अक्षर लिखें"));return;}
                    a.prepareDraft("Search for "+query);
                };
                search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
                search.setOnEditorActionListener((v,action,event)->{
                    if(action!=EditorInfo.IME_ACTION_SEARCH)return false;
                    prepareSearch.run();
                    return true;
                });
                a.fullButton(a.content,a.tr("Prepare search","खोज तैयार करें"),true,v->prepareSearch.run());
                a.showFrequentAction(true);
                ScreenWidgets.cards(a,a.content,
                    new ScreenWidgets.Card("↗",a.tr("Read a public page","सार्वजनिक पेज पढ़ें"),a.tr("HTTPS text preview on this phone","इस फ़ोन पर HTTPS टेक्स्ट देखें"),UiDesign.Tone.RESEARCH,()->askUrl(a)),
                    draft(a,"☁",a.tr("Weather","मौसम"),a.tr("Open weather search, not a live reading","मौसम खोज खोलें, लाइव रीडिंग नहीं"),"Weather",UiDesign.Tone.RESEARCH),
                    new ScreenWidgets.Card("⌖",a.tr("Find a place","जगह खोजें"),a.tr("Look up a place in your maps app","मैप ऐप में जगह खोजें"),UiDesign.Tone.RESEARCH,()->askPlace(a)));
                a.label(a.content,a.tr("Pages and search requests use your phone connection. Send selected text to AI only after review.","पेज और खोज अनुरोध फ़ोन के कनेक्शन से चलते हैं। चुना टेक्स्ट जाँच के बाद ही AI को भेजें।"),14,a.muted);
                break;
            default:
                a.base(a.tr("Automate my tasks","मेरे काम ऑटोमेट करें"),false);
                // Keep routine creation above the review list. Wide layouts can show both ways side by side.
                LinearLayout authoring=a.getResources().getConfiguration().fontScale<=1.25f&&a.availableWidth()>=560
                    ?a.horizontal():a.vertical();
                boolean horizontal=authoring.getOrientation()==LinearLayout.HORIZONTAL;
                authoring.addView(a.button(a.tr("Teach a command","कमांड सिखाएँ"),true,v->a.teachDialog()),
                    horizontal?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
                if(horizontal)authoring.addView(new View(a),new LinearLayout.LayoutParams(a.dp(8),1));
                else a.gap(authoring,8);
                authoring.addView(a.button(a.tr("Teach by doing","करके सिखाएँ"),false,v->a.startTeachByDoing()),
                    horizontal?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
                a.content.addView(authoring,new LinearLayout.LayoutParams(-1,-2));a.gap(a.content,8);
                ScreenWidgets.group(a,a.content,a.tr("Your offline routines","आपकी ऑफ़लाइन रूटीन"));
                Map<String,String> routes=a.store.routes();
                Map<String,RoutineReminder> reminders=a.store.savedReminders();
                if(reminders==null){
                    a.label(a.content,a.tr("Reminder data unavailable. No reminders will be delivered.","रिमाइंडर डेटा उपलब्ध नहीं। कोई रिमाइंडर नहीं भेजा जाएगा।"),14,a.muted);
                    a.fullButton(a.content,a.tr("Reset invalid reminder data","खराब रिमाइंडर डेटा मिटाएँ"),false,v->a.resetInvalidReminderDialog());
                }else{
                    int active=0;
                    for(RoutineReminder reminder:reminders.values())if(reminder.state==RoutineReminder.State.ARMED||reminder.state==RoutineReminder.State.CLAIMED)active++;
                    a.label(a.content,a.tr("Reminder slots: ","रिमाइंडर स्थान: ")+active+" / "+RoutineReminderBook.MAX_ACTIVE,13,a.muted);
                    a.gap(a.content,8);
                }
                if(routes.isEmpty()){
                    a.label(a.content,a.tr("No saved routines yet. Teach a phrase such as “Focus mode” for supported steps.","अभी कोई रूटीन नहीं। समर्थित चरणों के लिए “Focus mode” जैसा वाक्य सिखाएँ।"),15,a.muted);
                    a.gap(a.content,14);
                }
                for(Map.Entry<String,String> e:routes.entrySet()){
                    final String name=e.getKey();int count=RouteBook.steps(e.getValue()).size();
                    LinearLayout routine=a.vertical();
                    routine.setBackground(ScreenWidgets.surface(a,a.design.surface,a.design.border,20));routine.setPadding(a.dp(14),a.dp(14),a.dp(14),a.dp(10));
                    routine.addView(ScreenWidgets.heading(a,name));a.gap(routine,6);
                    a.label(routine,count+" "+a.tr("reviewed steps","समीक्षा वाले चरण"),13,a.muted);
                    String[] targets=e.getValue().split("[;\\n]",-1);
                    for(int i=0;i<targets.length;i++){
                        a.gap(routine,10);a.rule(routine);a.gap(routine,9);
                        LinearLayout step=a.horizontal();TextView number=a.txt(String.valueOf(i+1),13,a.design.tint(UiDesign.Tone.AUTOMATION));
                        number.setGravity(android.view.Gravity.CENTER);number.setBackground(a.round(a.design.wash(UiDesign.Tone.AUTOMATION),14));
                        step.addView(number,new LinearLayout.LayoutParams(a.dp(30),a.dp(30)));
                        TextView detail=a.txt(targets[i].trim(),14,a.fg);detail.setPaddingRelative(a.dp(10),0,0,0);step.addView(detail,new LinearLayout.LayoutParams(0,-2,1));routine.addView(step);
                    }
                    a.gap(routine,14);
                    String reviewTitle=a.tr("Review routine","रूटीन देखें");
                    android.widget.Button review=a.button(reviewTitle,true,v->a.prepareDraft(name));
                    review.setContentDescription(reviewTitle+", "+name);
                    routine.addView(review,new LinearLayout.LayoutParams(-1,-2));a.gap(routine,8);
                    a.fullButton(routine,a.tr("Edit steps","चरण बदलें"),false,v->a.editRouteDialog(name));
                    String dryRunTitle=a.tr("Check routine readiness","रूटीन की तैयारी जाँचें");
                    android.widget.Button dryRun=a.button(dryRunTitle,false,v->a.showRoutineReadiness(name));
                    dryRun.setContentDescription(dryRunTitle+", "+name);
                    routine.addView(dryRun,new LinearLayout.LayoutParams(-1,-2));
                    RoutineReminder reminder=reminders==null?null:reminders.get(name);
                    if(reminder!=null){
                        a.gap(routine,6);
                        a.label(routine,a.reminderStatus(reminder),13,a.muted);
                    }
                    if(reminders!=null){
                        String reminderTitle=a.tr("Routine reminder","रूटीन रिमाइंडर");
                        android.widget.Button control=a.button(reminderTitle,false,v->a.showRoutineReminder(name));
                        control.setContentDescription(reminderTitle+", "+name);
                        routine.addView(control,new LinearLayout.LayoutParams(-1,-2));a.gap(routine,8);
                    }
                    a.content.addView(routine);a.gap(a.content,12);
                }
                a.fullButton(a.content,a.tr("Manage learned routes","सीखी रूटीन प्रबंधित करें"),false,v->a.go("actions"));
                break;
        }
    }
    private static ScreenWidgets.Card shortcut(MainActivity a,String icon,String title,String description,Command.Kind kind,UiDesign.Tone tone){
        final View owner=a.root;
        return new ScreenWidgets.Card(icon,title,description,tone,()->a.reviewPhoneShortcut(kind,owner));
    }
    private static ScreenWidgets.Card draft(MainActivity a,String icon,String title,String description,String command,UiDesign.Tone tone){
        return new ScreenWidgets.Card(icon,title,description,tone,()->a.prepareDraft(command));
    }
    private static void askUrl(MainActivity a){ask(a,a.tr("Public HTTPS page","सार्वजनिक HTTPS पेज"),"https://example.org",true);}
    private static void askPlace(MainActivity a){ask(a,a.tr("Where to?","कहाँ जाना है?"),a.tr("Place or address","स्थान या पता"),false);}
    private static void ask(MainActivity a,String title,String hint,boolean url){
        AlertDialog.Builder builder=a.dialogBuilder();
        // The Activity has a light native theme even in Phonei dark mode: use the dialog context.
        EditText field=new EditText(builder.getContext());
        field.setInputType(InputType.TYPE_CLASS_TEXT|(url?InputType.TYPE_TEXT_VARIATION_URI:InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS));
        field.setSingleLine(true);field.setId(View.generateViewId());
        field.setTextColor(a.fg);field.setHintTextColor(a.muted);
        field.setBackground(ScreenWidgets.surface(a,a.design.surface,a.design.secondary,12));
        field.setPadding(a.dp(12),a.dp(10),a.dp(12),a.dp(10));field.setMinHeight(a.dp(48));field.setMinimumHeight(a.dp(48));
        // Show the example as a wrapping persistent label; the URL/address value stays single-line.
        LinearLayout fieldBox=a.vertical();fieldBox.setPaddingRelative(a.dp(24),a.dp(12),a.dp(24),a.dp(8));
        TextView fieldLabel=a.txt(hint,14,a.muted);fieldLabel.setLabelFor(field.getId());
        fieldBox.addView(fieldLabel,new LinearLayout.LayoutParams(-1,-2));a.gap(fieldBox,8);
        fieldBox.addView(field,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog dialog=builder.setTitle(title).setView(fieldBox)
            .setNegativeButton(a.tr("Cancel","रद्द"),null).setPositiveButton(a.tr("Review","देखें"),null).create();
        a.activeDialog=dialog;dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            String value=field.getText().toString().trim();
            if(value.isEmpty()||(url?!Command.safeWebUrl(value):value.length()>300)){field.setError(a.tr("Enter a valid value","सही जानकारी लिखें"));return;}
            dialog.dismiss();a.prepareDraft((url?"Read ":"Map ")+value);
        }));dialog.show();
    }
    private WorkspaceScreen(){}
}
