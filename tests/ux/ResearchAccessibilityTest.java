package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Targeted regression for the actual API36 dark/200% screenshot review. */
public final class ResearchAccessibilityTest {
    private static int checks;
    private static void check(boolean result,String label){
        if(!result)throw new AssertionError(label);
        checks++;
    }
    public static void main(String[] args) throws Exception{
        check(!InputPresentationPolicy.darkSystemIcons(true),"dark background requests light system icons");
        check(InputPresentationPolicy.darkSystemIcons(false),"light background requests dark system icons");
        check(!InputPresentationPolicy.persistentResearchPrompt(360,1.0f),"standard compact hint unchanged");
        check(InputPresentationPolicy.persistentResearchPrompt(360,2.0f),"actual CI 200% profile gets persistent label");
        check(InputPresentationPolicy.persistentResearchPrompt(320,1.0f),"narrow display gets persistent label");
        check(InputPresentationPolicy.persistentResearchPrompt(900,1.5f),"large font labels available on expanded display");

        check(InputPresentationPolicy.paletteScrollThumb(29,true),"API29 dark palette thumb");
        check(InputPresentationPolicy.paletteScrollThumb(36,true),"API36 dark palette thumb");
        check(!InputPresentationPolicy.paletteScrollThumb(28,true),"pre29 guarded custom drawable");
        check(!InputPresentationPolicy.paletteScrollThumb(36,false),"light mode untouched");
        check(InputPresentationPolicy.legacyDarkScrollTheme(26,true),"API26 dark theme fallback");
        check(InputPresentationPolicy.legacyDarkScrollTheme(28,true),"API28 dark theme fallback");
        check(!InputPresentationPolicy.legacyDarkScrollTheme(29,true),"modern dark uses palette");
        check(!InputPresentationPolicy.legacyDarkScrollTheme(26,false),"legacy light unchanged");
        check(InputPresentationPolicy.persistentScrollThumb(2.0f),"200% overflow affordance persists");
        check(!InputPresentationPolicy.persistentScrollThumb(1.0f),"ordinary thumb fade unchanged");
        for(boolean dark:new boolean[]{true,false}){
            UiDesign design=new UiDesign(dark);
            int icon=InputPresentationPolicy.darkSystemIcons(dark)?0xff000000:0xffffffff;
            check(contrast(icon,design.background)>=4.5,"system icon contrast (nominal palette)");
            check(contrast(design.text,design.surface)>=4.5,"dialog entered URL text contrast");
            check(contrast(design.secondary,design.surface)>=4.5,"dialog label and input prompt contrast");
            check(contrast(design.secondary,design.surface)>=3.0,"dialog outline non-text contrast");
            check(contrast(design.secondary,design.background)>=4.5,"research persistent prompt contrast");
            if(dark){check(contrast(design.secondary,design.background)>=3.0,"scroll thumb contrast on background");
                check(contrast(design.secondary,design.surface)>=3.0,"scroll thumb contrast over cards");}
        }
        String activity=read("src/com/phonei/app/MainActivity.java");
        check(activity.contains("WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS")&&
            activity.contains("WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS")&&
            activity.contains("setSystemBarsAppearance(darkIcons?mask:0,mask)"),"modern masked icon appearance applied");
        int appearanceStart=activity.indexOf("private void applySystemBarAppearance()");
        int appearanceEnd=activity.indexOf("public void onWindowFocusChanged",appearanceStart);
        check(appearanceStart>=0&&appearanceEnd>appearanceStart,"appearance helper present");
        String appearance=activity.substring(appearanceStart,appearanceEnd);
        int decorInit=appearance.indexOf("View decor=getWindow().getDecorView()");
        int controllerLookup=appearance.indexOf("getWindow().getInsetsController()");
        check(decorInit>=0&&controllerLookup>decorInit,"first launch installs window decor before API30+ controller access");
        check(activity.contains("getSystemUiVisibility()&~mask"),"legacy fallback preserves unrelated flags");
        check(activity.contains("setContentView(shell);applySystemBarAppearance()")&&
            activity.contains("if(shell.isAttachedToWindow())applySystemBarAppearance()")&&
            activity.contains("if(hasFocus)applySystemBarAppearance()"),"first attach/focus restores appearance");
        check(activity.contains("legacyDarkScrollTheme(Build.VERSION.SDK_INT,design.dark)")&&activity.contains("paletteScrollThumb(Build.VERSION.SDK_INT,design.dark)")&&activity.contains("setVerticalScrollbarThumbDrawable(thumb)"),"SDK-specific scroll thumb wiring");
        check(activity.contains("persistentScrollThumb(getResources().getConfiguration().fontScale)")&&activity.contains("setScrollbarFadingEnabled(false)"),"large-font overflow thumb retained");
        String qa=read("tests/emulator/PhoneiUxSmoke.java");
        check(qa.contains("if(\"device-tools\".equals(name))requireReadableTarget(label)")&&qa.contains("bounds.bottom<=viewport.bottom-margin")&&qa.contains("bounds.top>=viewport.top+margin"),"actual device-tools checkpoint requires whole readable action bounds");
        check(qa.contains("ACTION_SHOW_ON_SCREEN")&&qa.contains("AccessibilityNodeInfo target=requireReadableTarget(label)")&&qa.contains("target.performAction(AccessibilityNodeInfo.ACTION_CLICK)"),"scrollable action revealed before fresh click");
        check(qa.contains("checkpoint(\"home-device-target\",\"Control my phone\",false)")&&qa.contains("openHomeWorkspace(\"Control my phone\");await(\"Quick controls\")")&&qa.contains("requireReadableTarget(\"Control my phone\")"),"actual Home target checkpoint and destination assertion retained");
        int shortcutStart=activity.indexOf("void reviewPhoneShortcut("),shortcutEnd=activity.indexOf("void review(Command command)",shortcutStart);
        check(shortcutStart>=0&&shortcutEnd>shortcutStart,"native Phone shortcut entry exists");
        String shortcut=activity.substring(shortcutStart,shortcutEnd);
        check(shortcut.contains("PhoneShortcutPolicy.command(kind)")&&shortcut.contains("DeviceActionFactory.create(command"),"typed fixed shortcut and existing native factory");
        check(shortcut.contains("if(activeDialog!=d||!phoneShortcutReady(owner))return;")&&shortcut.indexOf("activeDialog=null;")<shortcut.indexOf("launchDeviceIntent(action.intent)"),"one-use current view/dialog gate before native handoff");
        check(!shortcut.contains("prepareDraft(")&&!shortcut.contains("Command.parse(")&&!shortcut.contains("cloudPrompt(")&&!shortcut.contains("requestPermissions(")&&!shortcut.contains("allowAction(")&&!shortcut.contains("hasActionApproval(")&&!shortcut.contains("append("),"no fake chat, permission, saved scope or network detour");
        String workspace=read("src/com/phonei/app/WorkspaceScreen.java");
        check(workspace.contains("reviewPhoneShortcut(kind,owner)")&&workspace.contains("Command.Kind.CALCULATOR")&&workspace.contains("Command.Kind.CAMERA")&&workspace.contains("Set an alarm for 7 AM")&&workspace.contains("Set a timer for 5 minutes"),"real tiles use direct typed review while parameterized samples stay editable");
        check(workspace.contains("persistentResearchPrompt(a.availableWidth()")&&
            workspace.contains("promptLabel.setLabelFor(search.getId())"),"wrapped accessible prompt wired to research field");
        check(workspace.contains("new EditText(builder.getContext())")&&workspace.contains("field.setTextColor(a.fg)")&&
            workspace.contains("field.setHintTextColor(a.muted)"),"dialog field uses dialog theme and explicit colors");
        check(workspace.contains("surface(a,a.design.surface,a.design.secondary,12)")&&
            workspace.contains("fieldLabel.setLabelFor(field.getId())"),"visible outline and accessible persistent example");
        check(workspace.contains("search.setSingleLine()")&&workspace.contains("field.setSingleLine(true)")&&
            workspace.contains("!Command.safeWebUrl(value)"),"single-line input and URL validation retained");
        System.out.println(checks+" research accessibility checks passed");
    }
    private static String read(String path) throws Exception{
        return new String(Files.readAllBytes(Paths.get(path)),StandardCharsets.UTF_8);
    }
    private static double contrast(int a,int b){
        double x=luminance(a),y=luminance(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);
    }
    private static double luminance(int rgb){
        return .2126*linear((rgb>>16)&255)+.7152*linear((rgb>>8)&255)+.0722*linear(rgb&255);
    }
    private static double linear(int channel){
        double v=channel/255.0;return v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);
    }
}
