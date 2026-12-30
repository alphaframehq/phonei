package com.phonei.app;

import android.graphics.Typeface;
import android.os.Build;
import java.util.function.Consumer;
import android.text.InputType;
import android.view.*;
import android.widget.*;

/** Minimal voice-first chat: one composer and the three real contextual workspaces. */
final class HomeScreen {
    static void render(MainActivity a){
        a.base("Phonei",true);
        int width=a.availableWidth(),height=a.getResources().getConfiguration().screenHeightDp;
        float scale=a.getResources().getConfiguration().fontScale;
        boolean compact=HomeEntryFlow.compactLandscape(width,height,scale);
        boolean scrollStatus=HomeEntryFlow.scrollStatus(width,height,scale,a.sharedDraft);
        a.transcript=a.content;
        if(scrollStatus){
            // Ordinary status/Connect AI shares the native scroller in a
            // constrained landscape. It is BEFORE (not below) the transcript,
            // so appending/scrolling to the latest reply never hides that reply.
            // Shared-analysis safety status stays fixed outside the scroller.
            a.transcript=a.vertical();
            a.content.addView(a.transcript,new LinearLayout.LayoutParams(-1,-2));
        }
        final LinearLayout chatBody=a.transcript;
        if(a.teaching!=null||a.workflow!=null){a.renderMessages();}
        else if(a.messages.length()==0&&a.sharedDraft){
            ScreenWidgets.group(a,chatBody,a.tr("Review shared text","साझा टेक्स्ट की समीक्षा"));
            a.label(chatBody,a.tr("This content is analysis only. Review it before choosing whether to send it to AI.","यह सामग्री केवल विश्लेषण के लिए है। AI को भेजने से पहले इसकी समीक्षा करें।"),15,a.muted);
        }else if(HomeEntryFlow.welcome(a.messages.length(),a.sharedDraft,a.teaching!=null,a.workflow!=null)){
            // A tall screen centers the small welcome surface; a short/large-font screen scrolls
            // naturally. Composer/status stay in the same existing ChatImeLayout.
            chatBody.setGravity(Gravity.CENTER_VERTICAL);
            int orbDp=HomeEntryFlow.orbDp(a.availableWidth(),a.getResources().getConfiguration().screenHeightDp,
                a.getResources().getConfiguration().fontScale);
            GlowOrb orb=new GlowOrb(a);
            LinearLayout.LayoutParams mark=new LinearLayout.LayoutParams(a.dp(orbDp),a.dp(orbDp));
            mark.gravity=Gravity.CENTER_HORIZONTAL;chatBody.addView(orb,mark);
            a.gap(chatBody,8);
            TextView title=a.txt(a.tr("Hey, how can I help?","नमस्ते, कैसे मदद करूँ?"),24,a.fg);
            title.setTypeface(Typeface.DEFAULT_BOLD);title.setGravity(Gravity.CENTER);
            if(Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
            chatBody.addView(title,new LinearLayout.LayoutParams(-1,-2));
            a.gap(chatBody,4);
            TextView subtitle=a.txt(a.tr("Your personal AI agent","आपका निजी AI एजेंट"),15,a.muted);
            subtitle.setGravity(Gravity.CENTER);chatBody.addView(subtitle,new LinearLayout.LayoutParams(-1,-2));
            a.gap(chatBody,18);
            final View owner=a.root;
            entries(a,chatBody,HomeEntryFlow.entryColumns(a.availableWidth(),a.getResources().getConfiguration().fontScale),entry->{
                if(a.foreground&&a.root==owner&&a.page.equals("home"))
                    a.navigateDestination(entry.destination);
            });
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
        if(scrollStatus)a.content.addView(statusChrome,0,new LinearLayout.LayoutParams(-1,-2));
        else a.root.addView(statusChrome,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout composer=a.vertical();
        boolean inline=UiDesign.inlineChatChrome(a.availableWidth(),a.getResources().getConfiguration().screenHeightDp);
        LinearLayout composeRow=inline?a.horizontal():composer;
        if(inline)composer.addView(composeRow,new LinearLayout.LayoutParams(-1,-2));
        composer.setBackground(ScreenWidgets.surface(a,a.design.surface,a.design.border,20));
        composer.setPadding(a.dp(10),a.dp(compact?2:4),a.dp(10),a.dp(compact?2:6));
        a.input=new EditText(a);a.input.setTextColor(a.fg);a.input.setHintTextColor(a.muted);a.input.setTextSize(16);
        a.input.setBackgroundColor(android.graphics.Color.TRANSPARENT);a.input.setHint(a.tr("Ask Phonei anything…","Phonei से कुछ भी पूछें…"));
        a.input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);a.input.setMinHeight(a.dp(48));
        a.input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI|android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        // An expanding editor may scroll internally rather than cover Send/Stop above the IME.
        // Compact landscape uses one visible line with the same multiline
        // input, text scale, draft and selection (editor scrolls internally).
        a.input.setMaxLines(HomeEntryFlow.editorLines(width,height,scale));
        a.input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});
        a.input.setText(a.draft);a.restoreComposerSelection();a.draft="";composeRow.addView(a.input,inline?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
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
        if(a.chatImeLayout!=null)a.chatImeLayout.bind(a.headerChrome,statusChrome,a.input,a.sharedDraft);
        a.root.setFocusableInTouchMode(true);a.root.requestFocus();
        if(a.messages.length()>0||a.workflow!=null||a.teaching!=null)a.followChatTail();
    }
    private static String title(MainActivity a,HomeEntryFlow.Entry entry){
        switch(entry){
            case PHONE:return a.tr("Control my phone","मेरा फ़ोन नियंत्रित करें");
            case RESEARCH:return a.tr("Research anything","कुछ भी खोजें");
            default:return a.tr("Automate my tasks","मेरे काम ऑटोमेट करें");
        }
    }
    static void entries(MainActivity a,LinearLayout parent,int columns,Consumer<HomeEntryFlow.Entry> click){
        LinearLayout row=null;
        HomeEntryFlow.Entry[] entries=HomeEntryFlow.Entry.values();
        for(int i=0;i<entries.length;i++){
            HomeEntryFlow.Entry entry=entries[i];
            if(i%columns==0){row=a.horizontal();row.setGravity(Gravity.TOP);
                parent.addView(row,new LinearLayout.LayoutParams(-1,-2));}
            else row.addView(new View(a),new LinearLayout.LayoutParams(a.dp(8),1));
            Button control=a.button(title(a,entry),false,v->click.accept(entry));
            control.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x228888cc),ScreenWidgets.surface(a,a.design.surface,a.design.border,16),null));
            row.addView(control,new LinearLayout.LayoutParams(0,-2,1));
            if((i+1)%columns==0||i==entries.length-1)a.gap(parent,8);
        }
    }
    private HomeScreen(){}
}
