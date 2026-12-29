package com.phonei.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import java.util.Locale;

/** Narrow adapter: schedule a generic notification, never a routine or device action. */
final class AndroidRoutineReminder {
    static final String ACTION="com.phonei.app.ROUTINE_REMINDER";
    static final String CHANNEL="routine_reminders";
    private static final String SCHEME="phonei-reminder";
    private static final int NOTIFICATION_ID=1;
    private AndroidRoutineReminder(){}

    static void ensureChannel(Context context){
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        if(manager==null)return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Routine reminders",NotificationManager.IMPORTANCE_DEFAULT));
    }

    static boolean permissionGranted(Context context){
        return Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED;
    }

    static boolean available(Context context){
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        if(manager==null||!permissionGranted(context)||!manager.areNotificationsEnabled())return false;
        NotificationChannel channel=manager.getNotificationChannel(CHANNEL);
        return channel!=null&&channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }

    private static Intent delivery(Context context,RoutineReminder reminder){
        Uri identity=new Uri.Builder().scheme(SCHEME).authority("local")
            .appendPath(reminder.reminderId.toString()).appendPath(reminder.generation.toString()).build();
        return new Intent(context,RoutineReminderReceiver.class).setAction(ACTION).setData(identity);
    }
    private static String tag(RoutineReminder r){return "routine-reminder:"+r.reminderId+":"+r.generation;}

    static boolean schedule(Context context,RoutineReminder reminder){
        if(reminder==null||reminder.state!=RoutineReminder.State.ARMED||!available(context)
                ||reminder.dueMs<=System.currentTimeMillis())return false;
        AlarmManager alarms=context.getSystemService(AlarmManager.class);
        if(alarms==null)return false;
        PendingIntent pending=null;
        try{
            pending=PendingIntent.getBroadcast(context,0,delivery(context,reminder),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            alarms.setWindow(AlarmManager.RTC_WAKEUP,reminder.dueMs,RoutineReminder.WINDOW_MS,pending);
            return true;
        }catch(RuntimeException unavailable){
            if(pending!=null)pending.cancel();
            return false;
        }
    }

    static void cancel(Context context,RoutineReminder reminder){
        if(reminder==null)return;
        try{
            PendingIntent pending=PendingIntent.getBroadcast(context,0,delivery(context,reminder),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_NO_CREATE);
            if(pending!=null){
                AlarmManager alarms=context.getSystemService(AlarmManager.class);
                if(alarms!=null)alarms.cancel(pending);
                pending.cancel();
            }
            NotificationManager manager=context.getSystemService(NotificationManager.class);
            if(manager!=null)manager.cancel(tag(reminder),NOTIFICATION_ID);
        }catch(RuntimeException ignored){/* Durable generation invalidation is the authority. */}
    }

    static boolean post(Context context,RoutineReminder reminder){
        if(!available(context))return false;
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        if(manager==null)return false;
        try{
            // No phrase, route, deep-link action or private content leaves the local store.
            Intent open=new Intent(context,MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent tap=PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            boolean hindi=Locale.getDefault().getLanguage().equals("hi");
            Notification note=new Notification.Builder(context,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(hindi?"Phonei रिमाइंडर":"Phonei reminder")
                .setContentText(hindi?"रूटीन देखने के लिए Phonei खोलें।":"Open Phonei to review a routine.")
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setAutoCancel(true).setContentIntent(tap).build();
            manager.notify(tag(reminder),NOTIFICATION_ID,note);
            return true;
        }catch(RuntimeException denied){return false;}
    }
}
