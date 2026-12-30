package com.phonei.emulator;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import org.json.JSONArray;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Dedicated API26/27 development emulator. Actual Activity + Service, with
 * Arm/Stop (or its channel removal) in one main-looper operation so the queued
 * service callback cannot open a recorder. No microphone input or network.
 */
public final class LegacyWakeLifecycleSmoke extends Instrumentation {
    private static final String APP="com.phonei.app.dev",SERVICE="com.phonei.app.BackgroundWakeService";
    private static final String WATCH_CHANNEL="phonei_wake_active";
    private static final long DURATION=15*60_000L,FRAMEWORK_STOP_WINDOW=7000;
    private String stage="guard";
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            Context context=getTargetContext();
            UiAutomation ui=getUiAutomation();
            if(Build.VERSION.SDK_INT!=26&&Build.VERSION.SDK_INT!=27)throw new AssertionError("Requires Oreo");
            if(!APP.equals(context.getPackageName())||(context.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0
                ||!("1".equals(shell(ui,"getprop ro.kernel.qemu"))||"1".equals(shell(ui,"getprop ro.boot.qemu"))))
                throw new AssertionError("Disposable development emulator required");
            SharedPreferences prefs=context.getSharedPreferences("phonei_private",Context.MODE_PRIVATE);
            if(!prefs.getAll().isEmpty()||context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
                throw new AssertionError("Requires fresh ungranted fixture");
            JSONArray outer=new JSONArray();
            for(int n=0;n<3;n++){
                JSONArray row=new JSONArray();row.put(1);
                for(int i=0;i<240;i++)row.put(i%10==0?.9:-.1);
                outer.put(row);
            }
            if(!prefs.edit().putString("language","English").putString("theme","System").putString("wakeTemplates",outer.toString()).commit())
                throw new AssertionError("Fixture");
            Class<?> service=Class.forName(SERVICE,true,context.getClassLoader());
            Method arm=method(service,"start",Activity.class,boolean.class,long.class);
            Method stop=method(service,"stop",Context.class);
            Method status=method(service,"status");
            stage="actual foreground activity";
            Activity activity=startActivitySync(new Intent(Intent.ACTION_MAIN)
                .setClassName(APP,"com.phonei.app.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Method go=method(activity.getClass(),"go",String.class);
            Field page=field(activity.getClass(),"page"),foreground=field(activity.getClass(),"foreground");
            main(()->go.invoke(activity,"voice")); // real settings screen; not a fake Activity
            waitForIdleSync();
            main(()->{
                if(!activity.getWindow().getDecorView().isShown()||!activity.getWindow().getDecorView().isAttachedToWindow()
                    ||!foreground.getBoolean(activity)||!"voice".equals(page.get(activity)))throw new AssertionError("No visible voice settings");
            });
            stage="foreground denied without permission";
            main(()->require("MIC_PERMISSION",arm.invoke(null,activity,foreground.getBoolean(activity)&&"voice".equals(page.get(activity)),DURATION)));
            assertIdle(status,"MIC_PERMISSION");
            stage="fixture mic grant and blocked hidden start";
            // The public UiAutomation grantRuntimePermission API starts at 28.
            // The scoped Android package-manager fixture below is available on Oreo;
            // the actual grant is checked before invoking the service.
            shell(ui,"pm grant com.phonei.app.dev android.permission.RECORD_AUDIO");
            if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                throw new AssertionError("Emulator permission grant failed");
            main(()->require("NOT_VISIBLE",arm.invoke(null,activity,false,DURATION)));
            assertIdle(status,"NOT_VISIBLE");
            stage="arm and stop in same looper";
            main(()->{
                Object start=arm.invoke(null,activity,foreground.getBoolean(activity)&&"voice".equals(page.get(activity)),DURATION);
                try{require("NONE",start);require("STARTING",state(status));}
                finally{stop.invoke(null,activity);}
                assertIdle(status,"USER_STOPPED");
            });
            waitForNoRecorder(context,status,"USER_STOPPED");
            stage="arm and remove notification channel before service callback";
            NotificationManager manager=context.getSystemService(NotificationManager.class);
            main(()->{
                boolean removed=false;
                try{
                    require("NONE",arm.invoke(null,activity,foreground.getBoolean(activity)&&"voice".equals(page.get(activity)),DURATION));
                    require("STARTING",state(status));
                    manager.deleteNotificationChannel(WATCH_CHANNEL);
                    removed=manager.getNotificationChannel(WATCH_CHANNEL)==null;
                    if(!removed)throw new AssertionError("Notification channel removal failed");
                }finally{if(!removed)stop.invoke(null,activity);}
            });
            waitForNoRecorder(context,status,"NOTIFICATIONS");
            stage="still responsive activity";
            main(()->{
                if(activity.isDestroyed()||!foreground.getBoolean(activity)||!"voice".equals(page.get(activity)))
                    throw new AssertionError("Activity not preserved");
            });
            result.putString("stream","PHONEI_LEGACY_WAKE_PASS immediate_stop=true disappeared_channel=true foreground_alive=true\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            result.putString("stream","PHONEI_LEGACY_WAKE_FAIL stage="+stage+" type="+failure.getClass().getSimpleName()+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
    private void waitForNoRecorder(Context context,Method status,String reason)throws Exception{
        final long end=SystemClock.uptimeMillis()+FRAMEWORK_STOP_WINDOW;
        do{
            if("LISTENING".equals(state(status)))throw new AssertionError("Cancelled request became listening");
            ActivityManager am=context.getSystemService(ActivityManager.class);
            if(am==null)throw new AssertionError("No service observer");
            for(ActivityManager.RunningServiceInfo r:am.getRunningServices(Integer.MAX_VALUE))
                if(r.service!=null&&SERVICE.equals(r.service.getClassName())&&r.foreground)
                    throw new AssertionError("Rejected operation became foreground");
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<end);
        assertIdle(status,reason);
        for(ActivityManager.RunningServiceInfo r:context.getSystemService(ActivityManager.class).getRunningServices(Integer.MAX_VALUE))
            if(r.service!=null&&SERVICE.equals(r.service.getClassName()))throw new AssertionError("Stale service remains");
    }
    private static Method method(Class<?> c,String name,Class<?>... types)throws Exception{
        Method m=c.getDeclaredMethod(name,types);m.setAccessible(true);return m;
    }
    private static Field field(Class<?> c,String name)throws Exception{
        Field f=c.getDeclaredField(name);f.setAccessible(true);return f;
    }
    private static Object prop(Method status,String name)throws Exception{
        Object snapshot=status.invoke(null);return field(snapshot.getClass(),name).get(snapshot);
    }
    private static String state(Method status)throws Exception{return String.valueOf(prop(status,"state"));}
    private static void require(String expected,Object actual){
        if(!expected.equals(String.valueOf(actual)))throw new AssertionError("Lifecycle mismatch");
    }
    private static void assertIdle(Method status,String reason)throws Exception{
        require("IDLE",state(status));require(reason,prop(status,"reason"));
    }
    interface Step{void run()throws Exception;}
    private void main(Step step)throws Exception{
        AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(()->{try{step.run();}catch(Throwable e){error.set(e);}});
        if(error.get()!=null)throw new AssertionError("Main-looper fixture failed",error.get());
    }
    private static String shell(UiAutomation ui,String command)throws Exception{
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command));
            ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] bytes=new byte[1024];int count;
            while((count=in.read(bytes))!=-1)out.write(bytes,0,count);
            return out.toString("UTF-8").trim();
        }
    }
}
