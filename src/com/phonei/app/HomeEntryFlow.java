package com.phonei.app;

/** The three real Phonei workspaces are presented once, either at welcome or in Actions.
 * No command preparation/execution, device permission, or network operation lives here. */
final class HomeEntryFlow {
    enum Entry {
        PHONE("device"), RESEARCH("research"), TASKS("automate");
        final String destination;
        Entry(String destination){this.destination=destination;}
    }
    static boolean welcome(int messages,boolean shared,boolean teaching,boolean routine){
        return messages==0&&!shared&&!teaching&&!routine;
    }
    static boolean actionMenu(int messages,boolean shared,boolean teaching,boolean routine){
        return !welcome(messages,shared,teaching,routine);
    }
    static int orbDp(int widthDp,int heightDp,float scale){
        if(!Float.isFinite(scale)||scale<=0)scale=2f;
        if(heightDp<420)return 48;
        return widthDp>=360&&heightDp>=640&&scale<=1.3f?104:64;
    }
    static int entryColumns(int widthDp,float scale){
        if(!Float.isFinite(scale)||scale<=0)return 1;
        int rail=Math.min(Math.max(0,widthDp),720);
        int available=rail-2*UiDesign.horizontalGutter(widthDp)-16;
        return scale<=1.2f&&available>=3*180*scale?3:1;
    }
    private HomeEntryFlow(){}
}
