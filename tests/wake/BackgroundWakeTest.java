package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class BackgroundWakeTest{
    static int count;
    static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);count++;}
    static String read(String path)throws Exception{return new String(Files.readAllBytes(Paths.get(path)),StandardCharsets.UTF_8);}
    public static void main(String[] args)throws Exception{
        long min=BackgroundWakePolicy.FIFTEEN_MIN,hour=BackgroundWakePolicy.ONE_HOUR,continuous=BackgroundWakePolicy.UNTIL_STOPPED;
        check(BackgroundWakePolicy.durationAllowed(min)&&BackgroundWakePolicy.durationAllowed(hour)&&BackgroundWakePolicy.durationAllowed(continuous),"explicit duration modes");
        check(!BackgroundWakePolicy.durationAllowed(-1)&&!BackgroundWakePolicy.durationAllowed(60_000)&&!BackgroundWakePolicy.durationAllowed(Long.MAX_VALUE),"no forged durations");
        check(BackgroundWakePolicy.startBlock(false,true,true,true,true,min)==BackgroundWakePolicy.Reason.NOT_VISIBLE,"visible start");
        check(BackgroundWakePolicy.startBlock(true,false,true,true,true,min)==BackgroundWakePolicy.Reason.LOCKED,"cannot arm locked");
        check(BackgroundWakePolicy.startBlock(true,true,false,true,true,min)==BackgroundWakePolicy.Reason.MIC_PERMISSION,"mic grant");
        check(BackgroundWakePolicy.startBlock(true,true,true,false,true,min)==BackgroundWakePolicy.Reason.NOTIFICATIONS,"visible stop channel");
        check(BackgroundWakePolicy.startBlock(true,true,true,true,false,min)==BackgroundWakePolicy.Reason.TRAINING,"valid training");
        check(BackgroundWakePolicy.startBlock(true,true,true,true,true,7)==BackgroundWakePolicy.Reason.SYSTEM_REJECTED,"duration validation");
        check(BackgroundWakePolicy.startBlock(true,true,true,true,true,continuous)==BackgroundWakePolicy.Reason.NONE,"explicit until stopped");
        check(BackgroundWakePolicy.runtimeBlock(false,true,false,1,continuous)==BackgroundWakePolicy.Reason.MIC_PERMISSION,"stop on revoked mic");
        check(BackgroundWakePolicy.runtimeBlock(true,false,false,1,continuous)==BackgroundWakePolicy.Reason.NOTIFICATIONS,"stop on hidden notification");
        check(BackgroundWakePolicy.runtimeBlock(true,true,true,1,continuous)==BackgroundWakePolicy.Reason.INPUT_SILENCED,"stop on Android silencing");
        check(BackgroundWakePolicy.runtimeBlock(true,true,false,min,min)==BackgroundWakePolicy.Reason.EXPIRED,"stop finite session");
        check(BackgroundWakePolicy.runtimeBlock(true,true,false,min-1,min)==BackgroundWakePolicy.Reason.NONE,"finite valid");
        check(BackgroundWakePolicy.runtimeBlock(true,true,false,12*hour,continuous)==BackgroundWakePolicy.Reason.NONE,"until stopped remains armed");
        check(BackgroundWakePolicy.completionReason(7,7,BackgroundWakePolicy.State.STOPPING,BackgroundWakePolicy.Reason.USER_STOPPED,BackgroundWakePolicy.Reason.WAKE_HANDOFF)==BackgroundWakePolicy.Reason.USER_STOPPED,"user Stop overrides queued wake completion");
        check(BackgroundWakePolicy.completionReason(7,8,BackgroundWakePolicy.State.STOPPING,BackgroundWakePolicy.Reason.USER_STOPPED,BackgroundWakePolicy.Reason.WAKE_HANDOFF)==BackgroundWakePolicy.Reason.WAKE_HANDOFF,"different generation is not rewritten");
        check(BackgroundWakePolicy.completionReason(7,7,BackgroundWakePolicy.State.STOPPING,BackgroundWakePolicy.Reason.WAKE_HANDOFF,BackgroundWakePolicy.Reason.WAKE_HANDOFF)==BackgroundWakePolicy.Reason.WAKE_HANDOFF,"valid handoff remains possible");
        check(BackgroundWakePolicy.completionReason(7,7,BackgroundWakePolicy.State.STOPPING,BackgroundWakePolicy.Reason.USER_STOPPED,BackgroundWakePolicy.Reason.INPUT_SILENCED)==BackgroundWakePolicy.Reason.USER_STOPPED,"new Stop wins over queued input end");
        check(BackgroundWakePolicy.matchAllowed(0,-1)&&!BackgroundWakePolicy.matchAllowed(29_999,0)&&BackgroundWakePolicy.matchAllowed(30_000,0),"rate-limit generic wake event");
        check(!BackgroundWakePolicy.active(BackgroundWakePolicy.State.IDLE)&&BackgroundWakePolicy.active(BackgroundWakePolicy.State.STARTING)
            &&BackgroundWakePolicy.active(BackgroundWakePolicy.State.LISTENING)&&BackgroundWakePolicy.active(BackgroundWakePolicy.State.STOPPING),"mic ownership includes teardown");
        float[][] templates=new float[3][WakeFeatures.STEPS*WakeFeatures.BANDS+1];for(float[] f:templates)f[0]=1.0f;
        check(BackgroundWakePolicy.trained(templates),"valid consistent fixture");
        templates[0][1]=Float.NaN;check(!BackgroundWakePolicy.trained(templates),"reject nonfinite training");templates[0][1]=0;
        templates[0][0]=9;check(!BackgroundWakePolicy.trained(templates),"reject inconsistent training");
        check(!BackgroundWakePolicy.trained(new float[0][]),"no training");
        String manifest=read("AndroidManifest.xml");
        check(manifest.contains("android:name=\"com.phonei.app.BackgroundWakeService\" android:exported=\"false\" android:foregroundServiceType=\"microphone\" android:stopWithTask=\"true\""),"nonexported explicit microphone service");
        check(manifest.contains("android.permission.FOREGROUND_SERVICE_MICROPHONE")&&manifest.contains("android.permission.FOREGROUND_SERVICE")&&manifest.contains("android.permission.POST_NOTIFICATIONS"),"declared foreground and visible stop permissions");
        check(!manifest.contains("BOOT_COMPLETED")&&!manifest.contains("WAKE_LOCK")&&!manifest.contains("USE_FULL_SCREEN_INTENT"),"no boot/always-awake or forced lock UI");
        String service=read("src/com/phonei/app/BackgroundWakeService.java");
        for(int api=21;api<=40;api++)
            check(BackgroundWakePolicy.legacyVisibleServiceStart(api)==(api==26||api==27),"only Oreo legacy launch "+api);
        check(service.indexOf("if(block!=BackgroundWakePolicy.Reason.NONE)return reject(block)")<service.indexOf("activity.startService(request)"),
            "ordinary launch strictly follows visible/unlocked/permission/training/duration preflight");
        check(service.contains("if(activity.startService(request)==null)throw new IllegalStateException")
            && service.contains("}else activity.startForegroundService(request);"),"no modern route change and no silent missing legacy service");
        check(service.indexOf("id!=pending")<service.indexOf("startForeground(WATCH_ID")
            && service.indexOf("!micAllowed(this)")<service.indexOf("startForeground(WATCH_ID")
            && service.indexOf("!notificationAllowed(this)")<service.indexOf("startForeground(WATCH_ID"),
            "stale and revoked launch fail before mic or promotion");
        check(service.indexOf("startForeground(WATCH_ID")<service.indexOf("worker.execute(this::listen)"),
            "legacy launch never opens audio before foreground notification");
        check(service.contains("startForegroundService(")&&service.contains("startForeground(WATCH_ID")&&service.indexOf("startForeground(WATCH_ID")<service.indexOf("local.startRecording()"),"promote before recording");
        check(service.contains("pending=id")&&service.contains("id!=pending")&&service.contains("pending=-1"),"fresh process token only");
        check(service.contains("START_NOT_STICKY")&&!service.contains("START_STICKY"),"no restart");
        check(service.contains("setOngoing(true)")&&service.contains("setDeleteIntent(stopIntent())")&&service.contains("Stop listening"),"persistent notification and Stop");
        check(service.contains("AudioRecord.READ_NON_BLOCKING")&&service.contains("local.release()")&&service.contains("Arrays.fill(chunk,(short)0)"),"bounded read/PCM cleanup");
        check(service.contains("registerAudioRecordingCallback")&&service.contains("isClientSilenced()")&&service.contains("notificationAllowed(this)"),"live permission/input checks");
        check(!service.contains(".startActivity(")&&!service.contains("SpeechRecognizer")&&!service.contains("CloudClient")&&!service.contains("FileOutputStream"),"no auto action, STT, audio storage, cloud");
        check(service.contains("current.state==BackgroundWakePolicy.State.STOPPING")&&service.contains("if(unconsumed)publish"),"pending cancel cannot leave stale state or release live ownership early");
        check(service.contains("markListening(generation")&&service.contains("snapshot.state!=BackgroundWakePolicy.State.STARTING&&snapshot.state!=BackgroundWakePolicy.State.LISTENING"),"stop race guard");
        String activity=read("src/com/phonei/app/MainActivity.java");
        check(activity.contains("if(id==38||id==39)")&&activity.contains("Only a new, explicit duration selection arms."),"no auto permission-grant start");
        check(activity.contains("if(backgroundMicBusy())return;")&&activity.contains("personalWake.busy()"),"exclusive microphone ownership");
        System.out.println(count+" background wake policy and boundary checks passed");
    }
}
