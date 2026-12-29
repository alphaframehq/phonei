package com.phonei.app;

/** Dependency-free design tokens and layout policy, shared by the presentation layer. */
final class UiDesign {
    enum Tone { PRIMARY, DEVICE, RESEARCH, AUTOMATION, VOICE, NEUTRAL }
    enum Width { COMPACT, MEDIUM, EXPANDED }
    final boolean dark;
    final int background, surface, elevated, border, text, secondary, primary, onPrimary, success;
    UiDesign(boolean dark) {
        this.dark=dark;
        background=dark?0xff0d1020:0xfff7f8fc;
        surface=dark?0xff171c30:0xffffffff;
        elevated=dark?0xff20273e:0xffeef1fa;
        border=dark?0xff303953:0xffdce2ef;
        text=dark?0xfff2f4ff:0xff182039;
        secondary=dark?0xffb4bfd7:0xff4d5b77;
        primary=dark?0xffb5b4ff:0xff4248ba;
        onPrimary=dark?0xff171b3a:0xffffffff;
        success=dark?0xff9cebc9:0xff17694d;
    }
    int tint(Tone tone){
        switch(tone){
            case DEVICE:return dark?0xffafc7ff:0xff305bb5;
            case RESEARCH:return dark?0xffa5eadf:0xff176c68;
            case AUTOMATION:return dark?0xffdcc1ff:0xff7950a8;
            case VOICE:return dark?0xffffccaa:0xff955022;
            case NEUTRAL:return secondary;
            default:return primary;
        }
    }
    int wash(Tone tone){
        switch(tone){
            case DEVICE:return dark?0xff233451:0xffeaf1ff;
            case RESEARCH:return dark?0xff193b3b:0xffe5f5f0;
            case AUTOMATION:return dark?0xff36294d:0xfff2ebfb;
            case VOICE:return dark?0xff3c2b2c:0xffffeee5;
            default:return elevated;
        }
    }
    static Width width(int availableDp){
        return availableDp<600?Width.COMPACT:availableDp<840?Width.MEDIUM:Width.EXPANDED;
    }
    static int columns(int availableDp,float fontScale){
        return width(availableDp)==Width.COMPACT||fontScale>1.3f?1:2;
    }
    static int tileColumns(int availableDp,float fontScale){return availableDp>=350&&fontScale<=1.2f?2:1;}
    static boolean stackComposer(int availableDp,float fontScale){
        return availableDp<400||fontScale>1.15f;
    }
    static boolean inlineChatChrome(int width,int height){return width>=480&&height<420;}
    static int navColumns(int availableDp,float fontScale){
        return availableDp<470&&fontScale>1.35f?2:4;
    }
    static boolean showWelcomeMark(int width,int height,float fontScale){
        return width>=340&&height>=640&&fontScale<=1.3f;
    }
    static int editorLines(int width,int height,float fontScale){
        return height<540||width<370||fontScale>1.3f?2:4;
    }
    static int horizontalGutter(int availableDp){return availableDp<360?14:availableDp<600?18:24;}
    /** Width of the actual allocated card cell, not the screen. Last single
     * card receives the whole row; the chat and workspace rails have max widths. */
    static int cardCellDp(int availableDp,int railMaxDp,int rowCount){
        int columns=Math.max(1,rowCount);
        int rail=Math.min(Math.max(0,availableDp),Math.max(0,railMaxDp));
        int inner=Math.max(0,rail-2*horizontalGutter(availableDp));
        return Math.max(0,inner-10*(columns-1))/columns;
    }
    /** Decorative 46dp mark + 18dp arrow, gaps and padding consume about 110dp.
     * Keep a meaningful label/detail column scaled for the reader; do not hide
     * actual titles, descriptions, or actions to fit the icons. */
    static boolean textFirstCard(int cellDp,float fontScale){
        float scale=Float.isFinite(fontScale)?Math.max(1f,fontScale):2f;
        return cellDp-110<160*scale;
    }
}
