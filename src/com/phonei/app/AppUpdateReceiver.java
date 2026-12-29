package com.phonei.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Receives Android's replacement broadcast for Phonei itself. */
public final class AppUpdateReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        LocalStore store = new LocalStore(context);
        new AppNotifications(context, store, null).packageReplaced();
    }
}
