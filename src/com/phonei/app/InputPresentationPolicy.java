package com.phonei.app;

/** Tiny presentation rules for system and research input affordances. */
final class InputPresentationPolicy {
    private InputPresentationPolicy(){}
    // Android's LIGHT system-bar appearance means dark icons on a light surface.
    static boolean darkSystemIcons(boolean darkSurface){return !darkSurface;}
    // Keep prompts visible and wrapped when font/viewport scaling squeezes a single-line hint.
    static boolean persistentResearchPrompt(int widthDp,float fontScale){
        return widthDp<360||fontScale>1.2f;
    }
}
