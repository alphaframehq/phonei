package com.phonei.app;

import java.util.Objects;

/** Time and repeat limits for optional local alerts. */
final class AppNotificationPolicy {
    static final long EVENT_INTERVAL_MS = 10 * 60 * 1000L;
    static final long SUGGESTION_INTERVAL_MS = 7 * 24 * 60 * 60 * 1000L;

    static boolean due(long now, long last, long interval) {
        return now > 0 && (last == 0 || last > 0 && now >= last && now - last >= interval);
    }

    static boolean newVersion(long current, long last) {
        return current > 0 && last >= 0 && current > last;
    }

    static boolean newSuggestion(String previous, String current) {
        return current != null && !current.isEmpty() && !Objects.equals(previous, current);
    }

    private AppNotificationPolicy() {}
}
