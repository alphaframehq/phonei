package com.phonei.emulator;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.app.UiAutomation;
import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

/** API26 instrumentation only. Never change the app view, search behind another
 * foreground window, write a password, or equate an accepted action with readback. */
final class VerifiedEditor26 {
    static void enable(UiAutomation ui) {
        AccessibilityServiceInfo info=ui.getServiceInfo();
        info.flags|=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);
    }
    private static boolean owner(AccessibilityNodeInfo n,String app) {
        return n!=null && n.getPackageName()!=null && app.contentEquals(n.getPackageName());
    }
    static AccessibilityNodeInfo targetRoot(UiAutomation ui,String app) {
        AccessibilityNodeInfo active=ui.getRootInActiveWindow();
        try {
            if(active!=null && !owner(active,app)) return null;
            // Do not fall through a system dialog, permission prompt, IME or a
            // different app. A focused app underneath an active modal is not valid.
            java.util.List<AccessibilityWindowInfo> windows=ui.getWindows();
            try {
                for(AccessibilityWindowInfo w:windows) if(w.isActive()) {
                    if(!w.isFocused() || w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION ||
                       (active!=null && active.getWindowId()!=w.getId())) return null;
                    AccessibilityNodeInfo current=w.getRoot();
                    if(owner(current,app) && current.refresh() && owner(current,app)) return current;
                    if(current!=null) current.recycle();
                    return null;
                }
            } finally {for(AccessibilityWindowInfo w:windows)w.recycle();}
            return null;
        } finally {if(active!=null)active.recycle();}
    }
    private static AccessibilityNodeInfo field(AccessibilityNodeInfo n,String app,int[] skip) {
        if(!owner(n,app))return null;
        if(n.isEditable() && n.isVisibleToUser() && n.isEnabled()) {
            Rect bounds=new Rect();n.getBoundsInScreen(bounds);
            if(!bounds.isEmpty() && skip[0]--==0)return AccessibilityNodeInfo.obtain(n);
        }
        for(int i=0;i<n.getChildCount();i++){
            AccessibilityNodeInfo child=n.getChild(i);
            if(child==null)continue;
            try {AccessibilityNodeInfo found=field(child,app,skip);if(found!=null)return found;}
            finally {child.recycle();}
        }
        return null;
    }
    static void set(UiAutomation ui,Context context,int index,String value,long timeout) {
        final String app=context.getPackageName();
        final long deadline=SystemClock.uptimeMillis()+timeout;
        String point="owner-window";
        AccessibilityNodeInfo acted=null;
        try {
            while(SystemClock.uptimeMillis()<deadline) {
                AccessibilityNodeInfo root=targetRoot(ui,app),n=null;
                try {
                    if(root!=null) n=field(root,app,new int[]{index});
                    if(n==null) point=root==null?"owner-window":"visible-editor";
                    else if(!n.refresh()||!owner(n,app)||!n.isVisibleToUser()||!n.isEnabled()||!n.isEditable()) point="editor-replaced";
                    else if(n.isPassword()) throw new Failure("protected-field");
                    else if(!n.isFocused()) {
                        point="native-focus";
                        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    }else if(acted!=null && acted.equals(n)){
                        // Oreo TextView returns the actual native placeholder from
                        // getTextForAccessibility when its editable text is empty.
                        // The same node must explicitly report showing that hint;
                        // an accepted clearing action alone is never enough.
                        if(LegacyEditorReadback.matches(value,n.getText(),n.getHintText(),n.isShowingHintText()))return;
                        point="exact-readback";
                    }else{
                        Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
                        point="native-set";
                        if(n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)){
                            if(acted!=null)acted.recycle();
                            acted=AccessibilityNodeInfo.obtain(n);
                            point="exact-readback";
                        }
                    }
                } finally {if(n!=null)n.recycle();if(root!=null)root.recycle();}
                SystemClock.sleep(120);
            }
        } finally {if(acted!=null)acted.recycle();}
        PowerManager pm=(PowerManager)context.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km=(KeyguardManager)context.getSystemService(Context.KEYGUARD_SERVICE);
        throw new Failure(point+" field="+index+" interactive="+(pm!=null&&pm.isInteractive())
            +" keyguard="+(km!=null&&km.isKeyguardLocked()));
    }
    static final class Failure extends AssertionError {Failure(String state){super(state);}}
    private VerifiedEditor26(){}
}
