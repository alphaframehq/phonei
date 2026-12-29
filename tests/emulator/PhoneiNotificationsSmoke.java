package com.phonei.emulator;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Verifies notification consent, content and delivery on the disposable emulator. */
public final class PhoneiNotificationsSmoke extends Instrumentation {
    private static final String APP = "com.phonei.app.dev";
    private static final String PACKAGE = "com.phonei.app.";
    private Context context;
    private UiAutomation ui;
    private String phase = "startup";

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            context = getTargetContext();
            ui = getUiAutomation();
            require(APP.equals(context.getPackageName()));
            SharedPreferences prefs = context.getSharedPreferences("phonei_private", Context.MODE_PRIVATE);
            Object localStore = construct("LocalStore",new Class<?>[]{Context.class},context);
            Object notifications = construct("AppNotifications",new Class<?>[]{
                Context.class,appClass("LocalStore"),appClass("UiPack")},context,localStore,null);
            require(!prefs.getBoolean("appEventsEnabled",false) && !prefs.getBoolean("appUpdatesEnabled",false)
                    && !prefs.getBoolean("appSuggestionsEnabled",false));

            phase = "default_events_off";
            invokeOnMain(notifications,"routineFinished",new Class<?>[0]);
            require(findNotification("phonei_app_events") == null);

            phase = "app_notification_settings";
            context.startActivity(new Intent(Intent.ACTION_MAIN).setClassName(APP,PACKAGE+"MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            tap("Menu");
            tap("Settings");
            tap("Notifications");
            tap("App events");
            tap("App updates");
            tap("Smart suggestions");
            require(prefs.getBoolean("appEventsEnabled",false) && prefs.getBoolean("appUpdatesEnabled",false)
                    && prefs.getBoolean("appSuggestionsEnabled",false));

            phase = "event_redaction_and_limit";
            invokeOnMain(notifications,"routineFinished",new Class<?>[0]);
            requirePrivate(awaitNotification("phonei_app_events"),"Routine complete");
            long event = prefs.getLong("appNotificationLastEvent",0);
            require(event > 0);
            invokeOnMain(notifications,"languagePackSaved",new Class<?>[0]);
            require(prefs.getLong("appNotificationLastEvent",0) == event);
            requirePrivate(awaitNotification("phonei_app_events"),"Routine complete");

            phase = "local_suggestion_threshold";
            Class<?> kind = appClass("Command$Kind");
            java.lang.reflect.Field settingsField = kind.getDeclaredField("SETTINGS");
            settingsField.setAccessible(true);
            Object settings = settingsField.get(null);
            for (int i=0;i<2;i++) invokeOnMain(notifications,"observeAction",new Class<?>[]{kind},settings);
            require(findNotification("phonei_app_suggestions") == null);
            invokeOnMain(notifications,"observeAction",new Class<?>[]{kind},settings);
            Notification suggestion=awaitNotification("phonei_app_suggestions");
            requirePrivate(suggestion,"Your frequent shortcut");
            require("Open settings · Review in Memory & learning".contentEquals(suggestion.extras.getCharSequence(Notification.EXTRA_TEXT)));

            phase = "disable_suggestions";
            tap("Smart suggestions");
            require(!prefs.getBoolean("appSuggestionsEnabled",true));
            long limit = SystemClock.uptimeMillis()+3000;
            while (findNotification("phonei_app_suggestions") != null && SystemClock.uptimeMillis()<limit)
                SystemClock.sleep(100);
            require(findNotification("phonei_app_suggestions") == null);
            require(findNotification("phonei_app_updates") == null);
            result.putString("stream","\nPHONEI_LOCAL_NOTIFICATIONS_PASS consent=true event_limit=true suggestion=true private=true revoke=true\n");
            finish(Activity.RESULT_OK,result);
        } catch (Throwable failure) {
            result.putString("stream","\nPHONEI_LOCAL_NOTIFICATIONS_FAIL phase="+phase+" type="+failure.getClass().getSimpleName()+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }

    private Class<?> appClass(String name) throws Exception {
        return Class.forName(PACKAGE+name,true,context.getClassLoader());
    }

    private Object construct(String type,Class<?>[] parameters,Object... arguments) throws Exception {
        Constructor<?> constructor=appClass(type).getDeclaredConstructor(parameters);
        constructor.setAccessible(true);
        return constructor.newInstance(arguments);
    }

    private void invokeOnMain(Object object,String name,Class<?>[] parameters,Object... arguments) throws Exception {
        Method method=object.getClass().getDeclaredMethod(name,parameters);
        method.setAccessible(true);
        AtomicReference<Exception> failure=new AtomicReference<>();
        runOnMainSync(()->{
            try { method.invoke(object,arguments); }
            catch (Exception problem) { failure.set(problem); }
        });
        if (failure.get()!=null) throw failure.get();
    }

    private Notification findNotification(String channel) {
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        for (StatusBarNotification item:manager.getActiveNotifications())
            if (channel.equals(item.getNotification().getChannelId())) return item.getNotification();
        return null;
    }

    private Notification awaitNotification(String channel) {
        long deadline=SystemClock.uptimeMillis()+4000;
        do {
            Notification found=findNotification(channel);
            if (found!=null) return found;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis()<deadline);
        throw new AssertionError("Notification did not arrive");
    }

    private static void requirePrivate(Notification notification,String title) {
        require(title.contentEquals(notification.extras.getCharSequence(Notification.EXTRA_TITLE)));
        require(notification.visibility==Notification.VISIBILITY_SECRET);
        require((notification.flags&Notification.FLAG_LOCAL_ONLY)!=0);
        require(notification.contentIntent!=null);
    }

    private void tap(String label) {
        long deadline=SystemClock.uptimeMillis()+16000;
        while (SystemClock.uptimeMillis()<deadline) {
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if (root!=null && APP.equals(String.valueOf(root.getPackageName()))) {
                AccessibilityNodeInfo target=find(root,label);
                for (AccessibilityNodeInfo node=target;node!=null;node=node.getParent())
                    if (node.isVisibleToUser() && node.isEnabled() && node.isClickable()
                            && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                AccessibilityNodeInfo scroll=scrollable(root);
                if (target==null && scroll!=null) scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            }
            SystemClock.sleep(160);
        }
        throw new AssertionError("Native control not reachable");
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node,String label) {
        if (node==null) return null;
        if (node.isVisibleToUser() && (label.equals(String.valueOf(node.getText()))
                || matches(node.getContentDescription(),label)
                || node.isCheckable() && (label + (node.isChecked()?" ON":" OFF")).equals(String.valueOf(node.getText())))) return node;
        for (int i=0;i<node.getChildCount();i++) {
            AccessibilityNodeInfo child=find(node.getChild(i),label);
            if (child!=null) return child;
        }
        return null;
    }

    private static boolean matches(CharSequence value,String label) {
        if (value==null) return false;
        String text=value.toString();
        return text.equals(label) || text.startsWith(label+", ");
    }

    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo node) {
        if (node==null) return null;
        if (node.isVisibleToUser() && node.isScrollable()) return node;
        for (int i=0;i<node.getChildCount();i++) {
            AccessibilityNodeInfo child=scrollable(node.getChild(i));
            if (child!=null) return child;
        }
        return null;
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("Notification contract failed");
    }
}
