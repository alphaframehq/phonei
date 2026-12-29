package com.phonei.app;

/** Foreground wake routing. A selected attempt must still pass the runtime gates at handoff. */
final class WakeLaunchPolicy {
    enum Entry { UNAVAILABLE, SYSTEM_TEST, TRAINED }

    static Entry entry(boolean localRecognition,boolean trained){
        if(!localRecognition)return Entry.UNAVAILABLE;
        return trained?Entry.TRAINED:Entry.SYSTEM_TEST;
    }

    static boolean visible(boolean resumed,boolean home,boolean interactive,boolean unlocked){
        return resumed&&home&&interactive&&unlocked;
    }

    static boolean transcribe(boolean visible,boolean microphone,boolean localRecognition,boolean matched){
        return visible&&microphone&&localRecognition&&matched;
    }
}
