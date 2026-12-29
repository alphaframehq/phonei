package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Deterministic role UI and exported-intent entry boundary checks; no emulator dependency. */
public final class AssistantEntryTest{
    static int reached;
    static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);reached++;}
    static String source(String path)throws Exception{return new String(Files.readAllBytes(Paths.get(path)),StandardCharsets.UTF_8);}
    public static void main(String[] args)throws Exception{
        check(AssistantEntryPolicy.isAssist("android.intent.action.ASSIST"),"activity-only assist");
        check(!AssistantEntryPolicy.isAssist("android.intent.action.VOICE_ASSIST"),"not privileged voice assist");
        check(!AssistantEntryPolicy.isAssist("android.intent.action.SEND"),"share remains distinct");
        check(!AssistantEntryPolicy.isAssist("android.intent.action.MAIN"),"normal launch");
        check(!AssistantEntryPolicy.isAssist(null),"null action");
        check(!AssistantEntryPolicy.isAssist("android.intent.action.assist"),"exact action");
        check(AssistantEntryPolicy.status(26,true,true)==AssistantEntryPolicy.Status.UNKNOWN,"legacy unknown");
        check(AssistantEntryPolicy.status(28,false,false)==AssistantEntryPolicy.Status.UNKNOWN,"legacy no role API");
        check(AssistantEntryPolicy.status(29,false,true)==AssistantEntryPolicy.Status.UNAVAILABLE,"unavailable before held");
        check(AssistantEntryPolicy.status(36,null,true)==AssistantEntryPolicy.Status.UNKNOWN,"service unavailable");
        check(AssistantEntryPolicy.status(36,true,null)==AssistantEntryPolicy.Status.UNKNOWN,"held not verifiable");
        check(AssistantEntryPolicy.status(36,true,true)==AssistantEntryPolicy.Status.SELECTED,"role held");
        check(AssistantEntryPolicy.status(36,true,false)==AssistantEntryPolicy.Status.NOT_SELECTED,"role not held");
        check(AssistantEntryPolicy.offerSettings(AssistantEntryPolicy.Status.SELECTED),"change selected role in Settings");
        check(AssistantEntryPolicy.offerSettings(AssistantEntryPolicy.Status.NOT_SELECTED),"setup only in Settings");
        check(AssistantEntryPolicy.offerSettings(AssistantEntryPolicy.Status.UNKNOWN),"legacy/user-settings fallback");
        check(!AssistantEntryPolicy.offerSettings(AssistantEntryPolicy.Status.UNAVAILABLE),"unavailable clear fallback");
        String manifest=source("AndroidManifest.xml");
        check(manifest.contains("<action android:name=\"android.intent.action.ASSIST\"/>\n                <category android:name=\"android.intent.category.DEFAULT\"/>"),"official qualifying manifest filter");
        check(!manifest.contains("<uses-permission android:name=\"android.permission.BIND_VOICE_INTERACTION\""),"no requested system bind permission");
        check(manifest.contains("android:name=\"com.phonei.app.PhoneiVoiceService\" android:enabled=\"@bool/phonei_voice_session_supported\" android:exported=\"true\" android:permission=\"android.permission.BIND_VOICE_INTERACTION\""),"only system may bind public voice service");
        check(!manifest.contains("READ_SMS")&&!manifest.contains("READ_CALL_LOG")&&!manifest.contains("SYSTEM_ALERT_WINDOW"),"no expanded manifest permission");
        String activity=source("src/com/phonei/app/MainActivity.java");
        check(activity.contains("if(stateBundle==null)readEntryIntent(getIntent());"),"cold launch dispatch");
        check(activity.contains("setIntent(incoming);readEntryIntent(incoming);"),"warm launch dispatch");
        check(activity.contains("else if(AssistantEntry.isAssist(getIntent()))setIntent(new Intent(Intent.ACTION_MAIN));"),"recreation discards restored action");
        int from=activity.indexOf("private void readEntryIntent("),to=activity.indexOf("void readShare(",from);
        check(from>=0&&to>from,"entry boundary");
        String body=activity.substring(from,to);
        check(body.contains("if(!AssistantEntry.isAssist(incoming)){readShare(incoming);return;}"),"shares preserve previous analysis boundary");
        check(body.contains("setIntent(new Intent(Intent.ACTION_MAIN));"),"replace untrusted intent");
        check(body.contains("draft=input.getText().toString();"),"preserve current draft");
        check(body.contains("activeDialog.dismiss()")&&body.contains("menuDrawer.dismiss()"),"dismiss stale approval/menu");
        check(body.contains("go(\"home\")"),"visible composer");
        for(String forbidden:new String[]{"incoming.getExtra","incoming.getData","incoming.getClipData","incoming.getParcelable","incoming.getStringExtra","incoming.getCharSequenceExtra","requestSpeech(","startPersonalWake(","requestPermissions(","send(","execute(","runRoutine(","startActivity(","cloud."})
            check(!body.contains(forbidden),"no untrusted or automatic capability: "+forbidden);
        String adapter=source("src/com/phonei/app/AssistantEntry.java");
        check(adapter.contains("incoming.getAction()")&&!adapter.contains("incoming.getExtras")&&!adapter.contains("incoming.getData"),"read only action");
        check(adapter.contains("manager.isRoleAvailable(")&&adapter.contains("available?manager.isRoleHeld("),"availability guard");
        check(adapter.contains("Settings.ACTION_VOICE_INPUT_SETTINGS")&&adapter.contains("Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS"),"official fallback settings");
        check(adapter.contains("PackageManager.MATCH_SYSTEM_ONLY")&&adapter.contains("setComponent("),"system-only Settings handoff");
        check(!adapter.contains(".createRequestRoleIntent(")&&!adapter.contains("Settings.Secure.")&&!adapter.contains("requestPermissions("),"no role or permission changes");
        System.out.println(reached+" assistant entry checks passed");
    }
}
