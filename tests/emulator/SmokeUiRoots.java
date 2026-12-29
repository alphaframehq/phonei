package com.phonei.emulator;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

/** Old emulators can briefly lose the active root when system and chat windows exchange focus. */
final class SmokeUiRoots {
    private SmokeUiRoots() {}

    static void enableLegacyWindowLookup(UiAutomation ui) {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.O_MR1) return;
        AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);
    }

    static AccessibilityNodeInfo interactiveRoot(UiAutomation ui, String packageName) {
        AccessibilityNodeInfo active = ui.getRootInActiveWindow();
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.O_MR1) return active;
        if (active != null) {
            AccessibilityWindowInfo activeWindow = active.getWindow();
            if ((activeWindow == null || activeWindow.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD)
                    && active.getChildCount() > 0) return active;
        }
        // Only use the focused application window exposed as interactive.
        // Settings, permission dialogs and other focused packages remain separate.
        for (AccessibilityWindowInfo window : ui.getWindows()) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isFocused()) continue;
            AccessibilityNodeInfo focused = window.getRoot();
            if (focused != null && focused.getPackageName() != null
                    && packageName.contentEquals(focused.getPackageName())) return focused;
        }
        return active;
    }
}
