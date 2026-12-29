package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class AdaptiveCardPolicyTest {
    static int count;
    static void check(boolean result,String label){count++;if(!result)throw new AssertionError(label);}
    static int cell(int availableDp,int rail,int n){return UiDesign.cardCellDp(availableDp,rail,n);}
    public static void main(String[] args)throws Exception{
        check(cell(320,1000,1)==292,"320dp uses actual padded rail");
        check(UiDesign.textFirstCard(cell(320,1000,1),2f),"320dp 200% text-first");
        check(!UiDesign.textFirstCard(cell(320,1000,1),1f),"same handset normal size preserves decorative chrome");
        check(!UiDesign.textFirstCard(cell(360,720,1),1f),"normal chat card");
        check(UiDesign.textFirstCard(cell(360,720,1),1.75f),"enlarged handset");
        check(cell(600,1000,2)==271,"tablet weighted two-cell width");
        check(!UiDesign.textFirstCard(cell(600,1000,2),1f),"normal tablet cell keeps mark");
        check(UiDesign.textFirstCard(cell(600,1000,2),1.3f),"tablet narrow cell at larger type");
        check(!UiDesign.textFirstCard(cell(600,1000,1),1.3f),"last single row uses actual full cell");
        check(cell(1200,720,2)==331,"chat max-width rail clamps wide tablet");
        check(cell(1200,1000,2)==471,"workspace max-width rail clamps wide tablet");
        check(!UiDesign.textFirstCard(cell(1200,1000,2),2f),"wide enough cell at 200%");
        check(UiDesign.textFirstCard(cell(1200,720,2),2f),"narrow chat two-cell at 200%");
        check(UiDesign.textFirstCard(0,Float.NaN),"invalid small cell defensive");
        check(cell(12,720,1)==0,"no negative available width");
        check(cell(320,1000,0)==292,"invalid row count safe fallback");

        String source=new String(Files.readAllBytes(Paths.get("src/com/phonei/app/ScreenWidgets.java")),StandardCharsets.UTF_8);
        check(source.contains("card(a,cards[i+j],textFirst(a,rowCount))")&&source.contains("tile(a,cards[i+j],textFirst(a,rowCount))"),"actual grid uses allocated cell");
        check(source.contains("setMinimumHeight(a.dp(textFirst?64:84))")&&source.contains("setMinimumHeight(a.dp(textFirst?64:112))"),"all card targets at least 64dp");
        check(source.contains("if(Build.VERSION.SDK_INT>=28)view.setAccessibilityHeading(true)"),"native headings when supported");
        check(source.contains("item.setContentDescription(action.title+(action.detail.isEmpty()?\"\":\", \"+action.detail))"),"complete original accessible title and detail");
        check(source.contains("item.setOnClickListener(v->action.click.run())")&&source.contains("info.setClassName(Button.class.getName())"),"same action with native button semantics");
        check(source.contains("if(Build.VERSION.SDK_INT>=28)item.setScreenReaderFocusable(true)"),"screen-reader action group");
        System.out.println("AdaptiveCardPolicy: "+count+" checks passed");
    }
}
