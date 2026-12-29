package com.phonei.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.Objects;

/** Optional local notifications. Payloads contain fixed UI text only. */
final class AppNotifications {
    enum Category {
        EVENTS("appEventsEnabled", "phonei_app_events", 21),
        UPDATES("appUpdatesEnabled", "phonei_app_updates", 22),
        SUGGESTIONS("appSuggestionsEnabled", "phonei_app_suggestions", 23);

        final String preference, channel;
        final int id;

        Category(String preference, String channel, int id) {
            this.preference = preference;
            this.channel = channel;
            this.id = id;
        }
    }

    private static final String LAST_EVENT = "appNotificationLastEvent";
    private static final String LAST_UPDATE = "appNotificationLastVersion";
    private static final String LAST_SUGGESTION = "appNotificationLastSuggestion";
    private final Context context;
    private final LocalStore store;
    private UiPack labels;

    AppNotifications(Context context, LocalStore store, UiPack labels) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.labels = labels;
    }

    boolean enabled(Category category) {
        try {
            return store.prefs.getBoolean(category.preference, false);
        } catch (ClassCastException malformed) {
            return false;
        }
    }

    void setEnabled(Category category, boolean enabled) {
        store.prefs.edit().putBoolean(category.preference, enabled).apply();
        if (enabled) prepareChannel(category);
        else cancel(category);
    }

    boolean androidEnabled() {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager != null && AndroidRoutineReminder.permissionGranted(context)
            && manager.areNotificationsEnabled();
    }

    void routineFinished() {
        if (enabled(Category.EVENTS)) event(tr("Routine complete", "रूटीन पूरी हुई"),
            tr("Open Phonei to review the result.", "नतीजा देखने के लिए Phonei खोलें।"));
    }

    void languagePackSaved() {
        if (enabled(Category.EVENTS)) event(tr("Language pack ready", "भाषा पैक तैयार है"),
            tr("Your downloaded language pack is available offline.", "डाउनलोड किया भाषा पैक ऑफ़लाइन उपलब्ध है।"));
    }

    private void event(String title, String message) {
        long now = System.currentTimeMillis();
        if (AppNotificationPolicy.due(now, last(LAST_EVENT), AppNotificationPolicy.EVENT_INTERVAL_MS)) {
            post(Category.EVENTS, LAST_EVENT, now, title, message);
        }
    }

    void packageReplaced() {
        if (!enabled(Category.UPDATES)) return;
        long version;
        try {
            PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            version = Build.VERSION.SDK_INT >= 28 ? installed.getLongVersionCode() : installed.versionCode;
        } catch (PackageManager.NameNotFoundException unavailable) {
            return;
        }
        if (AppNotificationPolicy.newVersion(version, last(LAST_UPDATE))) {
            post(Category.UPDATES, LAST_UPDATE, version, tr("Phonei updated", "Phonei अपडेट हुआ"),
                tr("The installed update is ready to use.", "इंस्टॉल किया अपडेट उपयोग के लिए तैयार है।"));
        }
    }

    void observeAction(Command.Kind kind) {
        boolean suggest = enabled(Category.SUGGESTIONS) && store.bool("personalize", true);
        String previous = suggest ? store.preferredShortcutKind() : null;
        store.observeAction(kind);
        if (!suggest) return;
        String current = store.preferredShortcutKind();
        if (Objects.equals(previous, current)) return;
        cancel(Category.SUGGESTIONS);
        long now = System.currentTimeMillis();
        if (AppNotificationPolicy.newSuggestion(previous, current)
                && AppNotificationPolicy.due(now, last(LAST_SUGGESTION), AppNotificationPolicy.SUGGESTION_INTERVAL_MS)) {
            String title=shortcutLabel(current);
            if(title!=null)post(Category.SUGGESTIONS, LAST_SUGGESTION, now,
                tr("Your frequent shortcut", "आपका पसंदीदा शॉर्टकट"),
                title + " · " + tr("Review in Memory & learning", "मेमोरी और सीखना में देखें"));
        }
    }

    String shortcutLabel(String kind) {
        switch (kind) {
            case "WIFI": return tr("Open Wi-Fi settings", "वाई-फ़ाई सेटिंग्स खोलें");
            case "BLUETOOTH": return tr("Open Bluetooth settings", "ब्लूटूथ सेटिंग्स खोलें");
            case "SETTINGS": return tr("Open settings", "सेटिंग्स खोलें");
            case "CAMERA": return tr("Open camera", "कैमरा खोलें");
            case "DISPLAY": return tr("Open display settings", "डिस्प्ले सेटिंग्स खोलें");
            case "SOUND": return tr("Open sound settings", "आवाज़ सेटिंग्स खोलें");
            case "BATTERY": return tr("Open battery settings", "बैटरी सेटिंग्स खोलें");
            case "STORAGE": return tr("Open storage settings", "स्टोरेज सेटिंग्स खोलें");
            case "CALCULATOR": return tr("Open calculator", "कैलकुलेटर खोलें");
            case "WEATHER": return tr("Weather", "मौसम");
            default: return null;
        }
    }

    void clearSuggestion() {
        cancel(Category.SUGGESTIONS);
    }

    private long last(String key) {
        try {
            return store.prefs.getLong(key, 0);
        } catch (ClassCastException malformed) {
            return Long.MAX_VALUE;
        }
    }

    private String tr(String english, String hindi) {
        if (labels == null) labels = new UiPack(context, store);
        return labels.text(UiPack.language(store, labels), english, hindi);
    }

    private String channelName(Category category) {
        switch (category) {
            case EVENTS: return tr("App events", "ऐप गतिविधियाँ");
            case UPDATES: return tr("App updates", "ऐप अपडेट");
            default: return tr("Smart suggestions", "स्मार्ट सुझाव");
        }
    }

    private NotificationManager prepareChannel(Category category) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) {
            try {
                manager.createNotificationChannel(new NotificationChannel(category.channel,
                    channelName(category), NotificationManager.IMPORTANCE_LOW));
            } catch (RuntimeException unavailable) {
                return null;
            }
        }
        return manager;
    }

    private void post(Category category, String key, long stamp, String title, String message) {
        if (!enabled(category) || !androidEnabled()) return;
        NotificationManager manager = prepareChannel(category);
        if (manager == null) return;
        try {
            NotificationChannel channel = manager.getNotificationChannel(category.channel);
            if (channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return;
            Intent open = new Intent(context, MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent tap = PendingIntent.getActivity(context, category.id, open, PendingIntent.FLAG_IMMUTABLE);
            Notification note = new Notification.Builder(context, category.channel)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(message)
                .setVisibility(Notification.VISIBILITY_SECRET).setLocalOnly(true)
                .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(tap).build();
            // Activity and package receiver share the app's main thread.
            if (store.prefs.edit().putLong(key, stamp).commit()) manager.notify(category.id, note);
        } catch (RuntimeException unavailable) {
            // A denied alert never changes the app event or starts an operation.
        }
    }

    private void cancel(Category category) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) {
            try {
                manager.cancel(category.id);
            } catch (RuntimeException unavailable) {
                // Posting remains disabled even if Android cannot remove an old card.
            }
        }
    }
}
