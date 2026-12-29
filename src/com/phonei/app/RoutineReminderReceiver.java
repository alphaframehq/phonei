package com.phonei.app;

import android.content.*;
import android.net.Uri;
import java.util.*;

/** Non-exported, notification-only sink. No UI, model, native handoff or command execution. */
public final class RoutineReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent){
        if(intent==null||!AndroidRoutineReminder.ACTION.equals(intent.getAction()))return;
        Uri data=intent.getData();
        if(data==null||!"phonei-reminder".equals(data.getScheme())||!"local".equals(data.getAuthority())
                ||data.getPathSegments().size()!=2)return;
        UUID id,generation;
        try{id=UUID.fromString(data.getPathSegments().get(0));generation=UUID.fromString(data.getPathSegments().get(1));}
        catch(IllegalArgumentException invalid){return;}
        LocalStore store=new LocalStore(context);
        LocalStore.SavedReminder saved=store.savedReminder();
        if(saved==null)return;
        RoutineReminder previous=saved.reminder;
        RoutineReminder next=previous.claim(id,generation,previous.routeId,previous.routeRevision,
            System.currentTimeMillis(),AndroidRoutineReminder.available(context));
        if(next==previous||!store.replaceReminder(previous,next))return;
        if(next.state!=RoutineReminder.State.CLAIMED)return;
        // The fresh live claim is the only post permit; re-read durable identity before posting.
        LocalStore.SavedReminder current=store.savedReminder();
        boolean canPost=current!=null&&current.reminder.encode().equals(next.encode())
            &&next.canPost(generation,current.reminder.routeId,current.reminder.routeRevision,
                System.currentTimeMillis(),AndroidRoutineReminder.available(context));
        boolean submitted=canPost&&AndroidRoutineReminder.post(context,next);
        store.replaceReminder(next,next.recordPost(generation,submitted));
    }
}
