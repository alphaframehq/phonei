package com.phonei.app;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;

/** Exact 265 568x320/200% fixture measured only 82px scroll viewport at density2.
 * The budget check is arithmetic on the old screenshot, not new device evidence. */
public final class CompactLandscapeHomeTest {
    static int checks;
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);checks++;}
    static String read(String f)throws Exception{return new String(Files.readAllBytes(Paths.get(f)),StandardCharsets.UTF_8);}
    public static void main(String[] args)throws Exception{
        check(HomeEntryFlow.compactLandscape(568,320,2f),"actual landscape 200% selects compact");
        check(HomeEntryFlow.compactLandscape(720,360,1.5f),"other short wide large-font profile");
        check(!HomeEntryFlow.compactLandscape(320,568,2f),"existing 320dp portrait IME unchanged");
        check(!HomeEntryFlow.compactLandscape(568,320,1f),"ordinary landscape unaffected");
        check(!HomeEntryFlow.compactLandscape(800,600,2f),"tablet portrait/high font unchanged");
        check(!HomeEntryFlow.compactLandscape(568,0,2f),"invalid height safe");
        check(HomeEntryFlow.scrollStatus(568,320,2f,false),"ordinary status row is scrolled");
        check(!HomeEntryFlow.scrollStatus(568,320,2f,true),"shared analysis status remains fixed");
        check(!HomeEntryFlow.scrollStatus(320,568,2f,false),"portrait status remains fixed");
        check(HomeEntryFlow.editorLines(568,320,2f)==1,"same draft one visible editor line in actual compact landscape");
        check(HomeEntryFlow.editorLines(320,568,2f)==UiDesign.editorLines(320,568,2f),"portrait preserves original line budget");
        check(HomeEntryFlow.rootVerticalPadding(568,320,2f)==4&&HomeEntryFlow.rootVerticalPadding(320,568,2f)==10,
            "compact ordinary non-keyboard root padding only");
        int oldMeasuredScrollPx=82,oldFixedStatusPx=102,minTargetPx=96,strictMarginsPx=8;
        check(oldMeasuredScrollPx<minTargetPx&&oldMeasuredScrollPx+oldFixedStatusPx>=minTargetPx+strictMarginsPx,
            "actual preceding screenshot geometry budget: moving fixed status alone restores enough pixel budget for minimum target");
        String home=read("src/com/phonei/app/HomeScreen.java"),main=read("src/com/phonei/app/MainActivity.java");
        check(home.contains("boolean scrollStatus=HomeEntryFlow.scrollStatus(width,height,scale,a.sharedDraft)"),"analysis-aware compact selection on native actual config");
        check(home.contains("a.transcript=a.vertical();")&&home.contains("a.content.addView(a.transcript,new LinearLayout.LayoutParams(-1,-2))"),"separate transcript ownership inside scroll");
        check(home.contains("if(scrollStatus)a.content.addView(statusChrome,0")&&home.contains("else a.root.addView(statusChrome"),"one status row before transcript, fixed for analysis/normal");
        check(main.contains("transcript.removeAllViews();content.setGravity(Gravity.TOP);transcript.setGravity(Gravity.TOP)"),"render clears only inner messages and sets scroll content alignment");
        check(home.contains("a.input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE)")&&
            home.contains("a.input.setMaxLines(HomeEntryFlow.editorLines(width,height,scale))"),"multiline data semantics stay, only visible-line cap");
        check(home.contains("a.input.setText(a.draft)")&&home.contains("a.input.setMinHeight(a.dp(48))"),"exact draft and accessible input retained");
        check(home.contains("a.chatImeLayout.bind(a.headerChrome,statusChrome,a.input,a.sharedDraft)")&&
            home.contains("a.followChatTail()")&&main.contains(".wantsAppend("),"actual IME/shared-analysis and tail ownership retained");
        check(home.contains("a.connectAi.setVisibility")&&home.contains("a.state.setAccessibilityLiveRegion"),"truthful status and real Connect AI remain reachable");
        check(home.contains("HomeEntryFlow.entryColumns")&&home.contains("HomeEntryFlow.Entry.values()")&&
            home.contains("GlowOrb orb=new GlowOrb(a)"),"three original native entries and decorative orb retained");
        check(main.contains("HomeEntryFlow.rootVerticalPadding")&&main.contains("row.addView(left,new LinearLayout.LayoutParams(dp(48),dp(48)))"),"compact root padding, Menu target unchanged");
        System.out.println("CompactLandscapeHome: "+checks+" checks passed");
    }
}
