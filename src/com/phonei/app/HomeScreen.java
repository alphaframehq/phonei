package com.phonei.app;

import android.graphics.Typeface;
import android.text.InputType;
import android.view.*;
import android.widget.*;

/** Command-first chat and persistent navigation; the composer prepares, never auto-sends. */
final class HomeScreen {
    static void render(MainActivity a){
        a.base("Phonei",true);
        a.transcript=a.content;
        if(a.teaching!=null||a.workflow!=null){a.renderMessages();}
        else if(a.messages.length()==0&&a.sharedDraft){
            ScreenWidgets.group(a,a.content,a.tr("Review shared text","साझा टेक्स्ट की समीक्षा"));
            a.label(a.content,a.tr("This content is analysis only. Review it before choosing whether to send it to AI.","यह सामग्री केवल विश्लेषण के लिए है। AI को भेजने से पहले इसकी समीक्षा करें।"),15,a.muted);
        }else if(a.messages.length()==0){
            LinearLayout greeting=a.horizontal();greeting.setGravity(Gravity.CENTER_VERTICAL);
            if(UiDesign.showWelcomeMark(a.availableWidth(),a.getResources().getConfiguration().screenHeightDp,a.getResources().getConfiguration().fontScale)){
                GlowOrb orb=new GlowOrb(a);orb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                greeting.addView(orb,new LinearLayout.LayoutParams(a.dp(52),a.dp(52)));
            }
            TextView title=a.txt(a.tr("Hey, how can I help?","नमस्ते, कैसे मदद करूँ?"),22,a.fg);
            title.setTypeface(Typeface.DEFAULT_BOLD);greeting.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            a.content.addView(greeting,new LinearLayout.LayoutParams(-1,-2));a.gap(a.content,8);
            a.label(a.content,a.hasOnDeviceSpeech()?a.tr("Type a command, speak, or choose a task above.","कमांड लिखें, बोलें या ऊपर काम चुनें।")
                :a.tr("Type a command or choose a task above.","कमांड लिखें या ऊपर काम चुनें।"),15,a.muted);
            String favorite=a.store.preferredShortcut();
            if(favorite!=null){
                a.gap(a.content,8);
                ScreenWidgets.cardsWithColumns(a,a.content,1,new ScreenWidgets.Card("↗",a.tr("Frequent action","अक्सर उपयोग"),favorite,UiDesign.Tone.NEUTRAL,()->a.prepareDraft(favorite)));
            }
        }else a.renderMessages();
        a.state=a.txt(a.sharedDraft ? a.analysisStatus() : a.modeStatus(),13,a.muted);
        a.state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout indicator=a.horizontal();a.activityIndicator=new ProgressBar(a,null,android.R.attr.progressBarStyleSmall);
        a.activityIndicator.setIndeterminate(true);a.activityIndicator.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(a.design.primary));
        a.activityIndicator.setVisibility(View.GONE);a.activityIndicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        indicator.addView(a.activityIndicator,new LinearLayout.LayoutParams(a.dp(18),a.dp(18)));
        a.state.setPaddingRelative(a.dp(5),0,0,0);indicator.addView(a.state,new LinearLayout.LayoutParams(0,-2,1));
        a.connectAi=a.button(a.tr("Connect AI","AI जोड़ें"),false,v->a.navigateDestination("ai"));
        a.connectAi.setVisibility(!a.sharedDraft&&a.connectionNeedsSetup()?View.VISIBLE:View.GONE);
        boolean reflow=UiDesign.navColumns(a.availableWidth(),a.getResources().getConfiguration().fontScale)==2;
        indicator.addView(a.connectAi,reflow?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-2,-2));
        LinearLayout statusChrome=a.vertical();statusChrome.addView(indicator,new LinearLayout.LayoutParams(-1,-2));a.gap(statusChrome,4);
        a.root.addView(statusChrome,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout composer=a.vertical();
        boolean inline=UiDesign.inlineChatChrome(a.availableWidth(),a.getResources().getConfiguration().screenHeightDp);
        LinearLayout composeRow=inline?a.horizontal():composer;
        if(inline)composer.addView(composeRow,new LinearLayout.LayoutParams(-1,-2));
        composer.setBackground(ScreenWidgets.surface(a,a.design.surface,a.design.border,20));
        composer.setPadding(a.dp(10),a.dp(4),a.dp(10),a.dp(6));
        a.input=new EditText(a);a.input.setTextColor(a.fg);a.input.setHintTextColor(a.muted);a.input.setTextSize(16);
        a.input.setBackgroundColor(android.graphics.Color.TRANSPARENT);a.input.setHint(a.tr("Ask Phonei anything…","Phonei से कुछ भी पूछें…"));
        a.input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);a.input.setMinHeight(a.dp(48));
        a.input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI|android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        // An expanding editor may scroll internally rather than cover Send/Stop above the IME.
        a.input.setMaxLines(UiDesign.editorLines(a.availableWidth(),a.getResources().getConfiguration().screenHeightDp,a.getResources().getConfiguration().fontScale));
        a.input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});
        a.input.setText(a.draft);a.draft="";composeRow.addView(a.input,inline?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
        a.voicePreview=a.txt("",14,a.fg);a.voicePreview.setVisibility(View.GONE);
        a.voicePreview.setMaxLines(3);a.voicePreview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        composer.addView(a.voicePreview,new LinearLayout.LayoutParams(-1,-2));
        a.voiceMeter=new VoiceMeter(a,a.design.tint(UiDesign.Tone.VOICE));
        a.voiceMeter.setVisibility(View.GONE);composer.addView(a.voiceMeter,new LinearLayout.LayoutParams(-1,a.dp(20)));
        LinearLayout controls=a.horizontal();a.normalComposerControls=controls;
        boolean voice=a.hasOnDeviceSpeech()&&!a.sharedDraft;
        a.mic=null;
        if(voice){
            a.mic=a.button(a.tr("Speak","बोलें"),false,v->{if(a.capturingWake){a.stopWake();a.updateState(a.tr("Stopped","रोक दिया"));}else if(a.speech!=null){a.stopSpeech();a.updateState(a.tr("Stopped","रोक दिया"));}else a.requestSpeech(false);});
            controls.addView(a.mic,new LinearLayout.LayoutParams(0,-2,1));
            controls.addView(new View(a),new LinearLayout.LayoutParams(a.dp(8),1));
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
        composeRow.addView(controls,inline?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
        a.voiceStop=a.button(a.tr("Stop listening","सुनना रोकें"),true,v->{a.stopWake();a.stopSpeech();a.updateState(a.tr("Stopped","रोक दिया"));});
        a.voiceStop.setVisibility(View.GONE);composeRow.addView(a.voiceStop,inline?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
        a.root.addView(composer,new LinearLayout.LayoutParams(-1,-2));
        if(a.chatImeLayout!=null)a.chatImeLayout.bind(a.headerChrome,statusChrome,a.input);
        a.root.setFocusableInTouchMode(true);a.root.requestFocus();
        if(a.messages.length()>0||a.workflow!=null||a.teaching!=null){ScrollView target=a.scroll;target.post(()->target.fullScroll(View.FOCUS_DOWN));}
    }
    private HomeScreen(){}
}
