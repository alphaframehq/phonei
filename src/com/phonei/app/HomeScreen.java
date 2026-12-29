package com.phonei.app;

import android.graphics.Typeface;
import android.text.InputType;
import android.view.*;
import android.widget.*;

/** Home presentation: branded empty state, task entry points and the shared composer. */
final class HomeScreen {
    static void render(MainActivity a){
        a.base("Phonei",true);
        a.transcript=a.content;
        a.heroTitle=null;a.heroSubtitle=null;a.heroStatus=null;a.heroOrb=null;a.homeQuickActions=null;
        if(a.teaching!=null||(a.workflow!=null&&!a.workflow.done())){a.renderMessages();}
        else if(a.messages.length()==0&&a.sharedDraft){
            ScreenWidgets.group(a,a.content,a.tr("Review shared text","साझा टेक्स्ट की समीक्षा"));
            a.label(a.content,a.tr("This content is analysis only. Review it before choosing whether to send it to AI.","यह सामग्री केवल विश्लेषण के लिए है। AI को भेजने से पहले इसकी समीक्षा करें।"),15,a.muted);
        }else if(a.messages.length()==0){
            LinearLayout greeting=a.vertical();greeting.setGravity(Gravity.CENTER);
            greeting.setPadding(a.dp(8),a.dp(8),a.dp(8),a.dp(14));
            GlowOrb orb=new GlowOrb(a);a.heroOrb=orb;greeting.addView(orb,new LinearLayout.LayoutParams(a.dp(140),a.dp(140)));
            TextView title=a.txt(a.tr("Hey, how can I help?","नमस्ते, कैसे मदद करूँ?"),29,a.fg);
            title.setGravity(Gravity.CENTER);title.setTypeface(Typeface.DEFAULT_BOLD);a.heroTitle=title;
            greeting.addView(title,new LinearLayout.LayoutParams(-1,-2));a.gap(greeting,8);
            TextView sub=a.txt(a.tr("Your personal AI agent","आपका निजी AI एजेंट"),15,a.muted);
            sub.setGravity(Gravity.CENTER);a.heroSubtitle=sub;greeting.addView(sub,new LinearLayout.LayoutParams(-1,-2));a.gap(greeting,14);
            TextView ready=a.txt("●  "+a.tr("Ready","तैयार"),13,a.design.success);
            ready.setGravity(Gravity.CENTER);a.heroStatus=ready;ready.setPadding(a.dp(12),a.dp(6),a.dp(12),a.dp(6));
            ready.setBackground(a.round(a.design.elevated,24));greeting.addView(ready);
            LinearLayout actions=a.vertical();a.homeQuickActions=actions;
            boolean split=UiDesign.width(a.availableWidth())==UiDesign.Width.EXPANDED&&a.getResources().getConfiguration().fontScale<=1.3f;
            if(split){
                LinearLayout hub=a.horizontal();hub.setGravity(Gravity.CENTER_VERTICAL);
                hub.addView(greeting,new LinearLayout.LayoutParams(0,-2,1));
                hub.addView(new View(a),new LinearLayout.LayoutParams(a.dp(22),1));
                hub.addView(actions,new LinearLayout.LayoutParams(0,-2,1));
                a.content.addView(hub,new LinearLayout.LayoutParams(-1,-2));
            }else{a.content.addView(greeting,new LinearLayout.LayoutParams(-1,-2));a.gap(a.content,8);a.content.addView(actions,new LinearLayout.LayoutParams(-1,-2));}
            String favorite=a.store.preferredShortcut();
            if(favorite!=null)ScreenWidgets.cardsWithColumns(a,actions,1,new ScreenWidgets.Card("↗",a.tr("Frequent action","अक्सर उपयोग"),favorite,UiDesign.Tone.NEUTRAL,()->a.prepareDraft(favorite)));
            ScreenWidgets.cardsWithColumns(a,actions,split?1:UiDesign.columns(a.availableWidth(),a.getResources().getConfiguration().fontScale),
                new ScreenWidgets.Card("⌘",a.tr("Control my phone","मेरा फ़ोन नियंत्रित करें"),a.tr("Device controls and quick actions","डिवाइस नियंत्रण और त्वरित कार्य"),UiDesign.Tone.DEVICE,()->a.go("device")),
                new ScreenWidgets.Card("⌕",a.tr("Research anything","कुछ भी खोजें"),a.tr("Search and read on your phone","फ़ोन पर खोजें और पढ़ें"),UiDesign.Tone.RESEARCH,()->a.go("research")),
                new ScreenWidgets.Card("↻",a.tr("Automate my tasks","मेरे काम ऑटोमेट करें"),a.tr("Teach and review offline routines","ऑफ़लाइन रूटीन सिखाएँ और देखें"),UiDesign.Tone.AUTOMATION,()->a.go("automate")));
        }else a.renderMessages();
        a.state=a.txt(a.sharedDraft ? a.analysisStatus() : a.modeStatus(),12,a.muted);
        a.state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout indicator=a.horizontal();a.activityIndicator=new ProgressBar(a,null,android.R.attr.progressBarStyleSmall);
        a.activityIndicator.setIndeterminate(true);a.activityIndicator.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(a.design.primary));
        a.activityIndicator.setVisibility(View.GONE);a.activityIndicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        indicator.addView(a.activityIndicator,new LinearLayout.LayoutParams(a.dp(18),a.dp(18)));
        a.state.setPaddingRelative(a.dp(5),0,0,0);indicator.addView(a.state,new LinearLayout.LayoutParams(0,-2,1));
        a.root.addView(indicator,new LinearLayout.LayoutParams(-1,-2));a.gap(a.root,7);
        LinearLayout composer=a.vertical();
        composer.setBackground(ScreenWidgets.surface(a,a.design.surface,a.design.border,24));
        composer.setPadding(a.dp(14),a.dp(8),a.dp(12),a.dp(10));
        a.input=new EditText(a);a.input.setTextColor(a.fg);a.input.setHintTextColor(a.muted);a.input.setTextSize(17);
        a.input.setBackgroundColor(android.graphics.Color.TRANSPARENT);a.input.setHint(a.tr("Ask Phonei anything…","Phonei से कुछ भी पूछें…"));
        a.input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);a.input.setMaxLines(4);
        a.input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});
        a.input.setText(a.draft);a.draft="";composer.addView(a.input,new LinearLayout.LayoutParams(-1,-2));
        a.voiceMeter=new VoiceMeter(a,a.design.tint(UiDesign.Tone.VOICE));
        a.voiceMeter.setVisibility(View.GONE);composer.addView(a.voiceMeter,new LinearLayout.LayoutParams(-1,a.dp(30)));
        LinearLayout controlGroup=a.vertical();a.normalComposerControls=controlGroup;
        LinearLayout controls=a.horizontal();
        boolean voice=a.hasOnDeviceSpeech()&&!a.sharedDraft;
        a.mic=null;
        if(voice){
            a.mic=a.button(a.tr("Speak","बोलें"),false,v->{if(a.capturingWake){a.stopWake();a.updateState(a.tr("Stopped","रोक दिया"));}else if(a.speech!=null){a.stopSpeech();a.updateState(a.tr("Stopped","रोक दिया"));}else a.requestSpeech(false);});
            controls.addView(a.mic,new LinearLayout.LayoutParams(0,-2,1));
            controls.addView(new View(a),new LinearLayout.LayoutParams(a.dp(8),1));
            Button hey=a.button("Hey Phonei",false,v->{if(a.capturingWake){a.stopWake();a.updateState(a.tr("Stopped","रोक दिया"));}else if(PersonalWake.load(a.store).length==3)a.startPersonalWake();else a.requestSpeech(true);});
            hey.setContentDescription(a.tr("Test foreground wake word","वेक वर्ड का परीक्षण"));
            controls.addView(hey,new LinearLayout.LayoutParams(0,-2,1));
            if(UiDesign.stackComposer(a.availableWidth(),a.getResources().getConfiguration().fontScale)){
                controlGroup.addView(controls);a.gap(controlGroup,8);controls=a.horizontal();
            }else controls.addView(new View(a),new LinearLayout.LayoutParams(a.dp(8),1));
        }
        if(a.sharedDraft){
            controls.addView(a.button(a.tr("Discard","हटाएँ"),false,v->a.discardAnalysisDraft()),new LinearLayout.LayoutParams(0,-2,1));
            controls.addView(new View(a),new LinearLayout.LayoutParams(a.dp(8),1));
        }
        a.send=a.button(a.sharedDraft?a.tr("Analyze ↑","विश्लेषण ↑"):a.tr("Send ↑","भेजें ↑"),true,v->{
            if(a.activeReader){a.cancelReader();a.updateState(a.tr("Stopped","रोक दिया"));}
            else if(a.activeCloud){a.cancelCloud();a.updateState(a.tr("Stopped","रोक दिया"));}
            else a.submit();
        });
        controls.addView(a.send,new LinearLayout.LayoutParams(0,-2,1));
        controlGroup.addView(controls,new LinearLayout.LayoutParams(-1,-2));composer.addView(controlGroup,new LinearLayout.LayoutParams(-1,-2));
        a.voiceStop=a.button(a.tr("Stop listening","सुनना रोकें"),false,v->{a.stopWake();a.stopSpeech();a.updateState(a.tr("Stopped","रोक दिया"));});
        a.voiceStop.setVisibility(View.GONE);composer.addView(a.voiceStop,new LinearLayout.LayoutParams(-1,-2));
        a.root.addView(composer,new LinearLayout.LayoutParams(-1,-2));
        a.root.setFocusableInTouchMode(true);a.root.requestFocus();
        if(a.messages.length()>0){ScrollView target=a.scroll;target.post(()->target.fullScroll(View.FOCUS_DOWN));}
    }
    private HomeScreen(){}
}
