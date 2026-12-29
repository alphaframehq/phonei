package com.phonei.app;

public final class AppNotificationPolicyTest {
    public static void main(String[] args) {
        long interval = AppNotificationPolicy.SUGGESTION_INTERVAL_MS;
        check(AppNotificationPolicy.due(10, 0, interval), "first alert");
        check(!AppNotificationPolicy.due(10 + interval - 1, 10, interval), "weekly limit");
        check(AppNotificationPolicy.due(10 + interval, 10, interval), "weekly boundary");
        check(!AppNotificationPolicy.due(9, 10, interval), "backdated clock");
        check(!AppNotificationPolicy.due(10, -1, interval), "invalid saved time");
        check(AppNotificationPolicy.newVersion(3, 0), "first observed upgrade");
        check(!AppNotificationPolicy.newVersion(3, 3), "duplicate upgrade");
        check(!AppNotificationPolicy.newVersion(2, 3), "downgrade");
        check(!AppNotificationPolicy.newVersion(3, Long.MAX_VALUE), "invalid saved version");
        check(AppNotificationPolicy.newSuggestion(null, "Open settings"), "new confident action");
        check(!AppNotificationPolicy.newSuggestion("Open settings", "Open settings"), "repeated action");
        check(!AppNotificationPolicy.newSuggestion("Open settings", null), "withdrawn recommendation");
        check(!AppNotificationPolicy.newSuggestion("SETTINGS", ""), "no confident action");
        System.out.println("App notification policy checks passed.");
    }

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
    }
}
