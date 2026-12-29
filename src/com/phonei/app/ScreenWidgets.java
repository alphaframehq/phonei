package com.phonei.app;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.*;
import android.widget.*;
import java.util.*;

/** UI-only reusable card composition. Callbacks request navigation or draft review, not execution. */
final class ScreenWidgets {
    static final class Card {
        final String symbol,title,detail;
        final UiDesign.Tone tone;
        final Runnable click;
        Card(String symbol,String title,String detail,UiDesign.Tone tone,Runnable click){
            this.symbol=symbol;this.title=title;this.detail=detail;this.tone=tone;this.click=click;
        }
    }
    static GradientDrawable surface(MainActivity a,int color,int stroke,int radius){
        GradientDrawable d=a.round(color,radius);d.setStroke(a.dp(1),stroke);return d;
    }
    static TextView heading(MainActivity a,String title){
        TextView view=a.txt(title,20,a.fg);view.setTypeface(Typeface.DEFAULT_BOLD);
        if(Build.VERSION.SDK_INT>=28)view.setAccessibilityHeading(true);
        return view;
    }
    static View card(MainActivity a,Card c){return card(a,c,textFirst(a,1));}
    private static View card(MainActivity a,Card c,boolean textFirst){
        LinearLayout item=a.horizontal();item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(a.dp(14),a.dp(14),a.dp(12),a.dp(14));item.setMinimumHeight(a.dp(textFirst?64:84));
        GradientDrawable bg=surface(a,a.design.surface,a.design.border,20);
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x228888cc),bg,null));
        if(!textFirst){
            UiGlyph icon=new UiGlyph(a,c.symbol,a.design.tint(c.tone));
            icon.setBackground(a.round(a.design.wash(c.tone),15));
            item.addView(icon,new LinearLayout.LayoutParams(a.dp(46),a.dp(46)));
        }
        LinearLayout text=a.vertical();
        if(!textFirst)text.setPaddingRelative(a.dp(12),0,a.dp(8),0);
        TextView title=a.txt(c.title,16,a.fg);title.setTypeface(Typeface.DEFAULT_BOLD);text.addView(title);
        if(!c.detail.isEmpty()){a.gap(text,4);a.label(text,c.detail,13,a.muted);}
        item.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        if(!textFirst){
            TextView arrow=a.txt(a.root.getLayoutDirection()==View.LAYOUT_DIRECTION_RTL?"‹":"›",24,a.muted);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);item.addView(arrow,new LinearLayout.LayoutParams(a.dp(18),-2));
        }
        actionSemantics(item,c);
        return item;
    }
    static void cards(MainActivity a,LinearLayout parent,Card... cards){
        cardsWithColumns(a,parent,UiDesign.columns(a.availableWidth(),a.getResources().getConfiguration().fontScale),cards);
    }
    static void cardsWithColumns(MainActivity a,LinearLayout parent,int columns,Card... cards){
        int cols=Math.min(cards.length,columns);
        if(cols<=0)return;
        for(int i=0;i<cards.length;i+=cols){
            LinearLayout line=a.horizontal();line.setGravity(Gravity.TOP);
            int rowCount=Math.min(cols,cards.length-i);
            for(int j=0;j<rowCount;j++){
                if(j>0)line.addView(new View(a),new LinearLayout.LayoutParams(a.dp(10),1));
                View view=card(a,cards[i+j],textFirst(a,rowCount));
                line.addView(view,new LinearLayout.LayoutParams(0,-2,1));
            }
            parent.addView(line,new LinearLayout.LayoutParams(-1,-2));a.gap(parent,10);
        }
    }
    static View tile(MainActivity a,Card c){return tile(a,c,textFirst(a,1));}
    private static View tile(MainActivity a,Card c,boolean textFirst){
        LinearLayout item=a.vertical();item.setPadding(a.dp(13),a.dp(13),a.dp(13),a.dp(13));item.setMinimumHeight(a.dp(textFirst?64:112));
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x228888cc),surface(a,a.design.surface,a.design.border,19),null));
        if(!textFirst){
            UiGlyph icon=new UiGlyph(a,c.symbol,a.design.tint(c.tone));icon.setBackground(a.round(a.design.wash(c.tone),12));
            item.addView(icon,new LinearLayout.LayoutParams(a.dp(40),a.dp(40)));a.gap(item,8);
        }
        TextView title=a.txt(c.title,15,a.fg);title.setTypeface(Typeface.DEFAULT_BOLD);item.addView(title);a.gap(item,3);
        a.label(item,c.detail,12,a.muted);
        actionSemantics(item,c);
        return item;
    }
    static void tiles(MainActivity a,LinearLayout parent,Card... cards){
        int cols=UiDesign.tileColumns(a.availableWidth(),a.getResources().getConfiguration().fontScale);
        for(int i=0;i<cards.length;i+=cols){
            LinearLayout row=a.horizontal();row.setGravity(Gravity.TOP);
            int rowCount=Math.min(cols,cards.length-i);
            for(int j=0;j<rowCount;j++){
                if(j>0)row.addView(new View(a),new LinearLayout.LayoutParams(a.dp(10),1));
                row.addView(tile(a,cards[i+j],textFirst(a,rowCount)),new LinearLayout.LayoutParams(0,-2,1));
            }
            parent.addView(row,new LinearLayout.LayoutParams(-1,-2));a.gap(parent,10);
        }
    }
    private static boolean textFirst(MainActivity a,int rowCount){
        int cell=UiDesign.cardCellDp(a.availableWidth(),a.page.equals("home")?720:1000,rowCount);
        return UiDesign.textFirstCard(cell,a.getResources().getConfiguration().fontScale);
    }
    private static void actionSemantics(View item,Card action){
        item.setContentDescription(action.title+(action.detail.isEmpty()?"":", "+action.detail));
        item.setFocusable(true);item.setClickable(true);item.setOnClickListener(v->action.click.run());
        if(Build.VERSION.SDK_INT>=28)item.setScreenReaderFocusable(true);
        item.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(Button.class.getName());
            }
        });
    }
    static void group(MainActivity a,LinearLayout parent,String title){
        parent.addView(heading(a,title));a.gap(parent,10);
    }
    private ScreenWidgets(){}
}
