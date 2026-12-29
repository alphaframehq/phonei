package com.phonei.app;

/** Geometry in screen pixels; applied after Android measures the actual app host. */
final class ImeViewportPolicy {
    static int leading(int hostStart,int safeStart,int hostSize){
        return Math.max(0,Math.min(Math.max(0,hostSize),safeStart-hostStart));
    }
    static int trailing(int hostEnd,int safeEnd,int hostSize){
        return Math.max(0,Math.min(Math.max(0,hostSize),hostEnd-safeEnd));
    }
    static boolean compactEditing(boolean reportedIme,boolean editorFocused,int fullSafeHeight,int actualSafeHeight,
                                  int keyboardThreshold,int compactThreshold){
        if(actualSafeHeight<=0)return false;
        // Some resize/compat paths consume IME insets before app dispatch.
        boolean shrunk=editorFocused&&fullSafeHeight-actualSafeHeight>=keyboardThreshold;
        return (reportedIme||shrunk)&&actualSafeHeight<compactThreshold;
    }
    private ImeViewportPolicy(){}
}

