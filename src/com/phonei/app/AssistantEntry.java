package com.phonei.app;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;

/** Activity-only Android assistant entry. Never receives context as command or starts capture. */
final class AssistantEntry {
    static boolean isAssist(Intent incoming){
        return incoming!=null&&AssistantEntryPolicy.isAssist(incoming.getAction());
    }
    static AssistantEntryPolicy.Status status(Activity activity){
        if(Build.VERSION.SDK_INT<29)return AssistantEntryPolicy.Status.UNKNOWN;
        try{
            RoleManager manager=activity.getSystemService(RoleManager.class);
            if(manager==null)return AssistantEntryPolicy.Status.UNKNOWN;
            boolean available=manager.isRoleAvailable(RoleManager.ROLE_ASSISTANT);
            return AssistantEntryPolicy.status(Build.VERSION.SDK_INT,available,
                available?manager.isRoleHeld(RoleManager.ROLE_ASSISTANT):null);
        }catch(RuntimeException unavailable){return AssistantEntryPolicy.Status.UNKNOWN;}
    }
    static boolean openSettings(Activity activity){
        // The assistant role is not necessarily requestable. Android Settings is the user
        // consent surface; do not use createRequestRoleIntent or secure-setting writes.
        return openSystemSettings(activity,Settings.ACTION_VOICE_INPUT_SETTINGS)
            ||openSystemSettings(activity,Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
    }
    private static boolean openSystemSettings(Activity activity,String action){
        // No extras/queries or sensitive data are passed to Settings. Restrict to matching
        // system activities; if an OEM does not expose one, honestly report unavailable.
        try{
            PackageManager manager=activity.getPackageManager();
            Intent intent=new Intent(action);
            for(ResolveInfo info:manager.queryIntentActivities(intent,
                PackageManager.MATCH_DEFAULT_ONLY|PackageManager.MATCH_SYSTEM_ONLY)){
                if(info.activityInfo==null||!info.activityInfo.exported)continue;
                try{
                    activity.startActivity(new Intent(action).setComponent(
                        new ComponentName(info.activityInfo.packageName,info.activityInfo.name)));
                    return true;
                }catch(RuntimeException notOpened){}
            }
        }catch(RuntimeException unavailable){}
        return false;
    }
    private AssistantEntry(){}
}
