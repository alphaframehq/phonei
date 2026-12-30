package com.phonei.emulator;

/** Exact localized Oreo Switch accessibility title + state. Never arbitrary prefixes. */
final class LegacySwitchLabel {
    static boolean matches(String title,String nativeState,CharSequence actual){
        return title!=null&&!title.isEmpty()&&nativeState!=null&&!nativeState.isEmpty()
            &&actual!=null&&(title+" "+nativeState).contentEquals(actual);
    }
    private LegacySwitchLabel(){}
}
