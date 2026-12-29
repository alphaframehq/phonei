package com.phonei.release;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/** Installed checks for a disposable Direct update rehearsal. */
public final class InstalledReleaseSmoke extends Instrumentation {
    private static final String APPLICATION_ID = "com.phonei.app.direct";
    private static final String PREFERENCES = "phonei_ci_update_probe";
    private static final String SEED_KEY = "rehearsal_marker";
    private static final String SEED_VALUE = "synthetic Android update fixture";
    private static final long TIMEOUT_MS = 18000;

    private Bundle arguments;
    private UiAutomation ui;
    private String checkpoint = "fixture";

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        this.arguments = arguments;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int resultCode = Activity.RESULT_CANCELED;
        try {
            String phase = arguments.getString("phase");
            String version = arguments.getString("expected_version");
            boolean seed = "seed".equals(phase);
            require(seed || "check".equals(phase));
            require("4".equals(version) || "5".equals(version));
            require(!seed || "4".equals(version));
            ui = getUiAutomation();
            require(Build.VERSION.SDK_INT == 36 && (emulatorProperty("ro.kernel.qemu")
                || emulatorProperty("ro.boot.qemu")));

            checkpoint = "installed_package";
            Context context = getTargetContext();
            ApplicationInfo app = context.getApplicationInfo();
            require(APPLICATION_ID.equals(context.getPackageName()));
            require(APPLICATION_ID.equals(app.packageName));
            require((app.flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0);
            require(app.minSdkVersion == 26 && app.targetSdkVersion == 36);
            PackageInfo installed = context.getPackageManager().getPackageInfo(APPLICATION_ID, 0);
            require(installed.getLongVersionCode() == Integer.parseInt(version));

            checkpoint = "private_data";
            SharedPreferences data = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
            if (seed) {
                require(!data.contains(SEED_KEY));
                require(data.edit().putString(SEED_KEY, SEED_VALUE).commit());
            }
            require(SEED_VALUE.equals(data.getString(SEED_KEY, null)));

            checkpoint = "home";
            context.startActivity(new Intent(Intent.ACTION_MAIN)
                .setClassName(APPLICATION_ID, "com.phonei.app.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            await("Send ↑");

            checkpoint = "gateway_entry";
            tap("Connect AI");
            await("AI & offline");
            await("Connect Phonei server");
            require(find(root(), "Choose AI provider", false) == null);
            require(find(root(), "Development API tester", false) == null);

            checkpoint = "gateway_form";
            tap("Connect Phonei server");
            await("Development server");
            await("Save");
            tap("Cancel");
            await("Connect Phonei server");

            result.putString("stream", "\nPHONEI_RELEASE_UPDATE_PROBE_PASS phase=" + phase
                + " version=" + version + "\n");
            resultCode = Activity.RESULT_OK;
        } catch (Throwable error) {
            result.putString("stream", "\nPHONEI_RELEASE_UPDATE_PROBE_FAIL checkpoint=" + checkpoint + "\n");
        }
        finish(resultCode, result);
    }

    private boolean emulatorProperty(String property) throws IOException {
        try (InputStream value = new ParcelFileDescriptor.AutoCloseInputStream(
                ui.executeShellCommand("getprop " + property))) {
            return value.read() == '1' && value.read() == '\n' && value.read() == -1;
        }
    }

    private AccessibilityNodeInfo root() {
        AccessibilityNodeInfo node = ui.getRootInActiveWindow();
        return node != null && APPLICATION_ID.equals(String.valueOf(node.getPackageName())) ? node : null;
    }

    private void tap(String label) {
        long until = SystemClock.uptimeMillis() + TIMEOUT_MS;
        do {
            for (AccessibilityNodeInfo node = find(root(), label, true); node != null; node = node.getParent()) {
                if (node.isVisibleToUser() && node.isEnabled() && node.isClickable()
                        && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            }
            SystemClock.sleep(150);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("Native click was not observed");
    }

    private void await(String label) {
        long until = SystemClock.uptimeMillis() + TIMEOUT_MS;
        do {
            if (find(root(), label, true) != null) return;
            SystemClock.sleep(150);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("Native control was not observed");
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String label, boolean visibleOnly) {
        if (node == null) return null;
        if ((!visibleOnly || node.isVisibleToUser())
                && (matches(node.getText(), label) || matches(node.getContentDescription(), label))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = find(node.getChild(i), label, visibleOnly);
            if (child != null) return child;
        }
        return null;
    }

    private static boolean matches(CharSequence actual, String label) {
        if (actual == null) return false;
        String value = actual.toString().toLowerCase(Locale.ROOT);
        String expected = label.toLowerCase(Locale.ROOT);
        return value.equals(expected) || value.startsWith(expected + ", ");
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("Update rehearsal assertion failed");
    }
}
