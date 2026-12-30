package com.phonei.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;
import java.util.Arrays;
import java.util.concurrent.*;

/** Explicitly user-armed, local microphone foreground service. Never launches an activity itself. */
public final class BackgroundWakeService extends Service {
    private static final String START="com.phonei.app.WAKE_START", STOP="com.phonei.app.WAKE_STOP";
    private static final String WATCH_CHANNEL="phonei_wake_active", EVENT_CHANNEL="phonei_wake_event";
    private static final int WATCH_ID=9161, EVENT_ID=9162;
    static final class Snapshot {
        final long generation,duration,lastMatch;
        final BackgroundWakePolicy.State state;
        final BackgroundWakePolicy.Reason reason;
        Snapshot(long g,long duration,BackgroundWakePolicy.State s,BackgroundWakePolicy.Reason r,long match){
            generation=g;this.duration=duration;state=s;reason=r;lastMatch=match;
        }
    }
    private static volatile Snapshot snapshot=new Snapshot(0,0,BackgroundWakePolicy.State.IDLE,BackgroundWakePolicy.Reason.NONE,-1);
    private static long sequence;
    // Deliberately process-local: service start is valid only for a fresh explicit visible-activity request.
    private static long pending=-1;
    static Snapshot status(){return snapshot;}
    static boolean active(){return BackgroundWakePolicy.active(snapshot.state);}
    private static synchronized void publish(long id,BackgroundWakePolicy.State state,BackgroundWakePolicy.Reason reason,long match){
        if(snapshot.generation==id){
            if(snapshot.state!=state||snapshot.reason!=reason)android.util.Log.i("PhoneiWake","state="+state.name()+" reason="+reason.name());
            snapshot=new Snapshot(id,snapshot.duration,state,reason,match);
        }
    }

    private static synchronized boolean markListening(long id,long match){
        if(snapshot.generation!=id||(snapshot.state!=BackgroundWakePolicy.State.STARTING&&snapshot.state!=BackgroundWakePolicy.State.LISTENING))return false;
        publish(id,BackgroundWakePolicy.State.LISTENING,BackgroundWakePolicy.Reason.NONE,match);return true;
    }

    static boolean micAllowed(Context context){return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;}
    static boolean notificationAllowed(Context context){
        try{
            NotificationManager manager=context.getSystemService(NotificationManager.class);
            if(manager==null||!manager.areNotificationsEnabled())return false;
            if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return false;
            NotificationChannel active=manager.getNotificationChannel(WATCH_CHANNEL),event=manager.getNotificationChannel(EVENT_CHANNEL);
            return active!=null&&event!=null&&active.getImportance()!=NotificationManager.IMPORTANCE_NONE
                &&event.getImportance()!=NotificationManager.IMPORTANCE_NONE;
        }catch(RuntimeException denied){return false;}
    }
    static void prepareChannels(Context context){
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        if(manager==null)return;
        manager.createNotificationChannel(new NotificationChannel(WATCH_CHANNEL,"Phonei wake listener",NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(EVENT_CHANNEL,"Phonei wake detected",NotificationManager.IMPORTANCE_DEFAULT));
    }
    static synchronized void noteRejected(BackgroundWakePolicy.Reason reason){
        if(active())return;
        pending=-1;snapshot=new Snapshot(++sequence,0,BackgroundWakePolicy.State.IDLE,reason,-1);
        android.util.Log.i("PhoneiWake","preflight rejected="+reason.name());
    }
    private static BackgroundWakePolicy.Reason reject(BackgroundWakePolicy.Reason reason){noteRejected(reason);return reason;}
    static synchronized BackgroundWakePolicy.Reason start(Activity activity,boolean visible,long duration){
        if(active())return BackgroundWakePolicy.Reason.SYSTEM_REJECTED;
        KeyguardManager keyguard=activity.getSystemService(KeyguardManager.class);
        PowerManager power=activity.getSystemService(PowerManager.class);
        boolean unlocked=keyguard!=null&&!keyguard.isDeviceLocked()&&!keyguard.isKeyguardLocked();
        try{prepareChannels(activity);}catch(RuntimeException rejected){return reject(BackgroundWakePolicy.Reason.NOTIFICATIONS);}
        boolean shown=visible&&power!=null&&power.isInteractive()&&!activity.isFinishing()&&!activity.isDestroyed()
            &&activity.getWindow().getDecorView().isAttachedToWindow()&&activity.getWindow().getDecorView().isShown();
        boolean mic=micAllowed(activity),notifications=notificationAllowed(activity),trained=BackgroundWakePolicy.trained(PersonalWake.load(new LocalStore(activity)));
        android.util.Log.i("PhoneiWake","preflight visible="+shown+" unlocked="+unlocked+" mic="+mic+" notifications="+notifications+" trained="+trained);
        BackgroundWakePolicy.Reason block=BackgroundWakePolicy.startBlock(shown,unlocked,mic,notifications,trained,duration);
        if(block!=BackgroundWakePolicy.Reason.NONE)return reject(block);
        long id=++sequence;pending=id;
        snapshot=new Snapshot(id,duration,BackgroundWakePolicy.State.STARTING,BackgroundWakePolicy.Reason.NONE,-1);
        android.util.Log.i("PhoneiWake","state=STARTING reason=NONE");
        Context app=activity.getApplicationContext();
        try{
            Intent request=new Intent(activity,BackgroundWakeService.class).setAction(START).putExtra("generation",id);
            // O/O MR1 crashes the process if an fg-required service is cancelled before
            // promotion. This entry is exclusively a visible, unlocked Activity request,
            // so ordinary service start is permitted on Oreo. Still promote before PCM;
            // if Android rejects a visibility race, report SYSTEM_REJECTED. No retry/fallback.
            if(BackgroundWakePolicy.legacyVisibleServiceStart(Build.VERSION.SDK_INT)){
                if(activity.startService(request)==null)throw new IllegalStateException("Service unavailable");
            }else activity.startForegroundService(request);
            // A lost service start must never leave the app reporting it is armed.
            new Handler(Looper.getMainLooper()).postDelayed(()->{
                if(snapshot.generation==id&&snapshot.state==BackgroundWakePolicy.State.STARTING)
                    stopRequest(app,BackgroundWakePolicy.Reason.SYSTEM_REJECTED);
            },10_000);
            return BackgroundWakePolicy.Reason.NONE;
        }catch(RuntimeException rejected){
            pending=-1;publish(id,BackgroundWakePolicy.State.IDLE,BackgroundWakePolicy.Reason.SYSTEM_REJECTED,-1);
            return BackgroundWakePolicy.Reason.SYSTEM_REJECTED;
        }
    }
    static void stop(Context context){PhoneiVoiceService.cancelPendingWake();stopRequest(context,BackgroundWakePolicy.Reason.USER_STOPPED);}
    private static synchronized void stopRequest(Context context,BackgroundWakePolicy.Reason reason){
        Snapshot current=snapshot;
        if(!active())return;
        if(current.state==BackgroundWakePolicy.State.STOPPING){
            // User stop during a wake-to-session handoff cancels that pending session too.
            if(current.reason==BackgroundWakePolicy.Reason.WAKE_HANDOFF&&reason==BackgroundWakePolicy.Reason.USER_STOPPED)
                publish(current.generation,BackgroundWakePolicy.State.STOPPING,reason,current.lastMatch);
            return;
        }
        boolean unconsumed=pending==current.generation;
        pending=-1;publish(current.generation,BackgroundWakePolicy.State.STOPPING,reason,current.lastMatch);
        try{
            context.stopService(new Intent(context,BackgroundWakeService.class));
        }catch(RuntimeException rejected){
            // Do not imply the microphone is released if Android failed to stop the service.
            // The running service sees STOPPING and exits its non-blocking read loop.
        }finally{
            // An unconsumed token had no recorder. Otherwise retain STOPPING until the actual
            // service worker releases its AudioRecord, even if Android reports it already stopped.
            if(unconsumed)publish(current.generation,BackgroundWakePolicy.State.IDLE,reason,current.lastMatch);
        }
    }

    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile AudioRecord recorder;
    private volatile boolean closing,silenced,workerStarted;
    private long generation=-1,duration,startTime;
    private boolean destroyed,workerDone,handoffSent;
    private volatile BackgroundWakePolicy.Reason terminal=BackgroundWakePolicy.Reason.USER_STOPPED;

    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&STOP.equals(intent.getAction())){
            PhoneiVoiceService.cancelPendingWake();
            finishOnMain(BackgroundWakePolicy.Reason.USER_STOPPED);return START_NOT_STICKY;
        }
        if(intent==null||!START.equals(intent.getAction())||workerStarted){if(!workerStarted)stopSelf();return START_NOT_STICKY;}
        synchronized(BackgroundWakeService.class){
            long id=intent.getLongExtra("generation",-1);
            if(id<0||id!=pending||snapshot.generation!=id||snapshot.state!=BackgroundWakePolicy.State.STARTING){android.util.Log.i("PhoneiWake","service start rejected: stale token");stopSelf();return START_NOT_STICKY;}
            pending=-1;generation=id;duration=snapshot.duration;
        }
        try{
            if(!micAllowed(this)){finishOnMain(BackgroundWakePolicy.Reason.MIC_PERMISSION);return START_NOT_STICKY;}
            if(!notificationAllowed(this)){finishOnMain(BackgroundWakePolicy.Reason.NOTIFICATIONS);return START_NOT_STICKY;}
            // Promote before opening AudioRecord; Android enforces microphone while-in-use rules.
            Notification initial=watchNotification(false);
            if(Build.VERSION.SDK_INT>=30)startForeground(WATCH_ID,initial,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(WATCH_ID,initial);
            startTime=SystemClock.elapsedRealtime();
            workerStarted=true;
            worker.execute(this::listen);
        }catch(RuntimeException denied){workerStarted=false;finishOnMain(BackgroundWakePolicy.Reason.SYSTEM_REJECTED);}
        return START_NOT_STICKY;
    }

    private PendingIntent stopIntent(){
        return PendingIntent.getService(this,41,new Intent(this,BackgroundWakeService.class).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private PendingIntent openIntent(){
        Intent intent=new Intent(this,MainActivity.class).setAction(Intent.ACTION_ASSIST)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this,42,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification watchNotification(boolean listening){
        return new Notification.Builder(this,WATCH_CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(listening?"Phonei wake listener is active":"Phonei is starting the wake listener")
            .setContentText("Local phrase detection · Stop at any time")
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openIntent()).setDeleteIntent(stopIntent())
            .addAction(new Notification.Action.Builder(0,"Stop listening",stopIntent()).build()).build();
    }
    private void notifyMatch(){
        if(closing||!notificationAllowed(this)||snapshot.generation!=generation||snapshot.state!=BackgroundWakePolicy.State.LISTENING)return;
        try{
            Notification event=new Notification.Builder(this,EVENT_CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Phonei wake phrase detected").setContentText("Open Phonei when ready. No command was run.")
                .setVisibility(Notification.VISIBILITY_PUBLIC).setAutoCancel(true).setContentIntent(openIntent())
                .addAction(new Notification.Action.Builder(0,"Stop listening",stopIntent()).build()).build();
            getSystemService(NotificationManager.class).notify(EVENT_ID,event);
            // Only the selected, opted-in public assistant, and only while unlocked, may
            // attempt the OS-managed session. Release the FGS recorder before any STT.
            if(PhoneiVoiceService.canOfferWake(this))finishOnMain(BackgroundWakePolicy.Reason.WAKE_HANDOFF);
        }catch(RuntimeException unavailable){finishOnMain(BackgroundWakePolicy.Reason.NOTIFICATIONS);}
    }
    private void listen(){
        AudioRecord local=null;AudioManager.AudioRecordingCallback callback=null;
        float[][] templates=PersonalWake.load(new LocalStore(this));
        short[] chunk=new short[WakeFeatures.FRAME];
        BackgroundWakePolicy.Reason reason=BackgroundWakePolicy.Reason.INPUT_FAILED;
        long last=-1;
        try(WakeFeatures.Stream stream=new WakeFeatures.Stream()){
            if(!BackgroundWakePolicy.trained(templates)){reason=BackgroundWakePolicy.Reason.TRAINING;return;}
            if(closing)return;
            int min=AudioRecord.getMinBufferSize(WakeFeatures.RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(min<=0)return;
            local=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,WakeFeatures.RATE,AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,Math.max(min,WakeFeatures.FRAME*8));
            recorder=local;
            if(closing||local.getState()!=AudioRecord.STATE_INITIALIZED)return;
            if(Build.VERSION.SDK_INT>=29){
                final AudioRecord observed=local;
                callback=new AudioManager.AudioRecordingCallback(){
                    @Override public void onRecordingConfigChanged(java.util.List<AudioRecordingConfiguration> configs){
                        try{
                            AudioRecordingConfiguration config=observed.getActiveRecordingConfiguration();
                            if(config!=null&&config.isClientSilenced())silenced=true;
                        }catch(RuntimeException unavailable){silenced=true;}
                    }
                };
                local.registerAudioRecordingCallback(getMainExecutor(),callback);
            }
            local.startRecording();
            if(closing||local.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)return;
            if(Build.VERSION.SDK_INT>=29){
                AudioRecordingConfiguration config=local.getActiveRecordingConfiguration();
                if(config!=null&&config.isClientSilenced()){reason=BackgroundWakePolicy.Reason.INPUT_SILENCED;return;}
            }
            if(!notificationAllowed(this)){reason=BackgroundWakePolicy.Reason.NOTIFICATIONS;return;}
            if(!markListening(generation,-1))return;
            main.post(()->{
                if(!closing&&snapshot.generation==generation&&snapshot.state==BackgroundWakePolicy.State.LISTENING)
                    try{getSystemService(NotificationManager.class).notify(WATCH_ID,watchNotification(true));}
                    catch(RuntimeException unavailable){finishOnMain(BackgroundWakePolicy.Reason.NOTIFICATIONS);}
            });
            long nextCheck=0,lastSample=SystemClock.elapsedRealtime();int zeroSamples=0;
            while(!closing&&!Thread.currentThread().isInterrupted()&&snapshot.generation==generation&&snapshot.state==BackgroundWakePolicy.State.LISTENING){
                long now=SystemClock.elapsedRealtime();
                if(now>=nextCheck||silenced){
                    reason=BackgroundWakePolicy.runtimeBlock(micAllowed(this),notificationAllowed(this),silenced,now-startTime,duration);
                    if(reason!=BackgroundWakePolicy.Reason.NONE)break;
                    nextCheck=now+1000;
                }
                int count=local.read(chunk,0,chunk.length,AudioRecord.READ_NON_BLOCKING);
                if(count<0){reason=BackgroundWakePolicy.Reason.INPUT_FAILED;break;}
                if(count==0){if(now-lastSample>=5000){reason=BackgroundWakePolicy.Reason.INPUT_FAILED;break;}SystemClock.sleep(10);continue;}
                lastSample=now;
                // Privacy toggles can deliver all-zero PCM. Fail closed on sustained exact zeros;
                // ordinary quiet rooms are not treated as a permission decision.
                for(int i=0;i<count;i++)zeroSamples=chunk[i]==0?zeroSamples+1:0;
                if(zeroSamples>=WakeFeatures.RATE*3){reason=BackgroundWakePolicy.Reason.INPUT_SILENCED;break;}
                if(closing||snapshot.state!=BackgroundWakePolicy.State.LISTENING)break;
                float[] candidate=stream.accept(chunk,count);Arrays.fill(chunk,(short)0);
                if(candidate!=null){
                    boolean match=WakeFeatures.matches(candidate,templates);
                    Arrays.fill(candidate,0);
                    if(match&&BackgroundWakePolicy.matchAllowed(now,last)){
                        last=now;if(markListening(generation,last))main.post(this::notifyMatch);
                    }
                }
            }
            if(reason==BackgroundWakePolicy.Reason.NONE)reason=terminal;
        }catch(RuntimeException failed){reason=micAllowed(this)?BackgroundWakePolicy.Reason.INPUT_FAILED:BackgroundWakePolicy.Reason.MIC_PERMISSION;}
        finally{
            Arrays.fill(chunk,(short)0);
            if(templates!=null)for(float[] row:templates)if(row!=null)Arrays.fill(row,0);
            if(local!=null){
                if(Build.VERSION.SDK_INT>=29&&callback!=null)try{local.unregisterAudioRecordingCallback(callback);}catch(RuntimeException ignored){}
                try{local.stop();}catch(RuntimeException ignored){}
                try{local.release();}catch(RuntimeException ignored){}
            }
            recorder=null;
            BackgroundWakePolicy.Reason end=closing?terminal:reason;
            // If UI requested stop, preserve its reason; don't publish "listening" from a stale worker.
            if(snapshot.generation==generation&&snapshot.state==BackgroundWakePolicy.State.STOPPING)end=snapshot.reason;
            final BackgroundWakePolicy.Reason finished=end;
            main.post(()->complete(finished));
        }
    }
    private void finishOnMain(BackgroundWakePolicy.Reason reason){
        closing=true;terminal=reason;
        if(generation>=0)publish(generation,BackgroundWakePolicy.State.STOPPING,reason,snapshot.lastMatch);
        AudioRecord r=recorder;if(r!=null)try{r.stop();}catch(RuntimeException ignored){}
        if(!workerStarted)complete(reason);
    }
    private void complete(BackgroundWakePolicy.Reason reason){
        Snapshot current=snapshot;
        // Worker completion is queued. A newer explicit Stop must win before publishing.
        reason=BackgroundWakePolicy.completionReason(generation,current.generation,current.state,current.reason,reason);
        closing=true;workerDone=true;terminal=reason;
        if(generation>=0)publish(generation,BackgroundWakePolicy.State.STOPPING,reason,snapshot.lastMatch);
        try{stopForeground(STOP_FOREGROUND_REMOVE);}catch(RuntimeException ignored){}
        if(destroyed)released(reason);else stopSelf();
    }
    private void released(BackgroundWakePolicy.Reason reason){
        Snapshot current=snapshot;if(current.generation!=generation)return;
        reason=BackgroundWakePolicy.completionReason(generation,current.generation,current.state,current.reason,reason);
        terminal=reason; // onDestroy must also dismiss stale wake event after explicit Stop.
        publish(generation,BackgroundWakePolicy.State.IDLE,reason,current.lastMatch);
        if(reason==BackgroundWakePolicy.Reason.WAKE_HANDOFF&&!handoffSent){handoffSent=true;PhoneiVoiceService.offerWake(this);}
    }
    @Override public void onDestroy(){
        destroyed=true;
        BackgroundWakePolicy.Reason reason=snapshot.generation==generation&&snapshot.state==BackgroundWakePolicy.State.STOPPING
            ?snapshot.reason:BackgroundWakePolicy.Reason.USER_STOPPED;
        if(snapshot.generation==generation&&snapshot.state!=BackgroundWakePolicy.State.IDLE&&!workerDone)finishOnMain(reason);
        if(workerDone)released(terminal);
        closing=true;worker.shutdown();
        try{
            stopForeground(STOP_FOREGROUND_REMOVE);
            if(terminal!=BackgroundWakePolicy.Reason.WAKE_HANDOFF)getSystemService(NotificationManager.class).cancel(EVENT_ID);
        }catch(RuntimeException ignored){}
        super.onDestroy();
    }
}
