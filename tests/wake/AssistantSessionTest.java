package com.phonei.app;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class AssistantSessionTest {
    static int count;
    static void ck(boolean b,String name){if(!b)throw new AssertionError(name);count++;}
    static String text(String p)throws Exception{return new String(Files.readAllBytes(Paths.get(p)),StandardCharsets.UTF_8);}
    public static void main(String[] args)throws Exception{
        AssistantSessionGate g=new AssistantSessionGate();
        ck(!AssistantSessionGate.permitted(true,false,true,true,true),"explicit opt-in");
        ck(!AssistantSessionGate.permitted(false,true,true,true,true),"selected role");
        ck(!AssistantSessionGate.permitted(true,true,false,true,true),"locked gate");
        ck(!AssistantSessionGate.permitted(true,true,true,false,true),"mic grant");
        ck(!AssistantSessionGate.permitted(true,true,true,true,false),"on-device only");
        ck(AssistantSessionGate.permitted(true,true,true,true,true),"eligible opt-in");
        ck(!AssistantSessionGate.captureAllowed(true,false,true,true,true,false),"visible window");
        ck(!AssistantSessionGate.captureAllowed(true,true,false,true,true,false),"no locked STT");
        ck(!AssistantSessionGate.captureAllowed(true,true,true,true,true,true),"exclusive mic");
        ck(AssistantSessionGate.captureAllowed(true,true,true,true,true,false),"manual permission path");
        String w=g.offerWake(10);
        ck(!g.takeWake("forged",11),"ignore forged wake");
        ck(g.takeWake(w,11),"consume real wake");
        ck(!g.takeWake(w,12),"single-use wake");
        w=g.offerWake(0);ck(!g.takeWake(w,AssistantSessionGate.WAKE_TTL+1),"expired wake");
        w=g.offerWake(1);g.clearWake();ck(!g.takeWake(w,2),"revoked wake");
        String draft=g.offerDraft("Open calculator",2);
        ck(g.takeDraft("forged",3)==null,"ignore forged draft token");
        ck("Open calculator".equals(g.takeDraft(draft,4)),"existing user reviewed speech");
        ck(g.takeDraft(draft,5)==null,"single use draft");
        draft=g.offerDraft("text",0);ck(g.takeDraft(draft,AssistantSessionGate.DRAFT_TTL+1)==null,"expired draft");
        ck(g.offerDraft(" ",0)==null,"empty draft not handed off");
        draft=g.offerDraft("private",0);g.clearDraft(draft);ck(g.takeDraft(draft,1)==null,"expired/dismissed payload removed");
        String manifest=text("AndroidManifest.xml");
        ck(manifest.contains("PhoneiVoiceService\" android:enabled=\"@bool/phonei_voice_session_supported\" android:exported=\"true\" android:permission=\"android.permission.BIND_VOICE_INTERACTION\""),"selected protected service");
        ck(manifest.contains("PhoneiVoiceSessionService\" android:enabled=\"@bool/phonei_voice_session_supported\" android:exported=\"true\" android:permission=\"android.permission.BIND_VOICE_INTERACTION\""),"protected session binding");
        ck(manifest.contains("PhoneiRecognitionCompatibilityService\" android:enabled=\"false\" android:exported=\"false\""),"no public/default recognition provider");
        ck(!manifest.contains("<uses-permission android:name=\"android.permission.BIND_VOICE_INTERACTION\""),"not privileged permission request");
        ck(text("res/values/assistant.xml").contains(">false</bool>")&&text("res/values-v31/assistant.xml").contains(">true</bool>"),"API31 enable, old Activity only");
        String metadata=text("res/xml/phonei_voice_interaction.xml");
        ck(metadata.contains("android:sessionService=\"com.phonei.app.PhoneiVoiceSessionService\"")&&metadata.contains("android:recognitionService=\"com.phonei.app.PhoneiRecognitionCompatibilityService\""),"metadata required fields");
        ck(metadata.contains("android:supportsLaunchVoiceAssistFromKeyguard=\"false\"")&&!metadata.contains("hotwordDetectionService"),"no keyguard/hidden DSP");
        String service=text("src/com/phonei/app/PhoneiVoiceService.java"),session=text("src/com/phonei/app/PhoneiVoiceSession.java"),fgs=text("src/com/phonei/app/BackgroundWakeService.java"),activity=text("src/com/phonei/app/MainActivity.java");
        ck(service.contains("VoiceInteractionService.isActiveService")&&service.contains("service.showSession(args,0)"),"system-selected public session");
        ck(service.contains("setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST|VoiceInteractionSession.SHOW_WITH_SCREENSHOT)")&&!service.contains("createHotwordDetector"),"no context/hidden DSP");
        ck(service.contains("BackgroundWakeService.active()||activityMicBusy()")&&session.contains("BackgroundWakeService.active()||PhoneiVoiceService.activityMicBusy()"),"exclusive microphone");
        ck(fgs.contains("finishOnMain(BackgroundWakePolicy.Reason.WAKE_HANDOFF)")&&fgs.contains("if(reason==BackgroundWakePolicy.Reason.WAKE_HANDOFF&&!handoffSent)"),"after release handoff");
        ck(fgs.indexOf("local.release()")<fgs.indexOf("PhoneiVoiceService.offerWake(this)"),"release recorder first");
        ck(session.contains("createOnDeviceSpeechRecognizer(context)")&&!session.contains("createSpeechRecognizer(")&&session.contains("AssistantSessionGate.MAX_RECOGNITION"),"bounded local STT");
        ck(session.contains("onHide(){showing=false;stopRecognition();clear()")&&session.contains("onDestroy(){showing=false;stopRecognition();clear()"),"lifecycle stop and discard");
        ck(session.contains("startAssistantActivity(new Intent(context,MainActivity.class)")&&session.contains(".putExtra(AssistantSessionGate.DRAFT_KEY,token)"),"OS-managed explicit review handoff");
        int start=activity.indexOf("private void readAssistantDraft("),end=activity.indexOf("@Override protected void onSaveInstanceState",start);
        String handoff=activity.substring(start,end);
        int validated=handoff.indexOf("if(review!=null&&PhoneiVoiceService.selected(this)&&PhoneiVoiceService.unlocked(this))");
        ck(handoff.contains("PhoneiVoiceService.GATE.takeDraft(token,SystemClock.elapsedRealtime())")&&validated>=0&&validated<handoff.indexOf("prepareDraft(review)"),"trusted process-local draft only");
        ck(validated<handoff.indexOf("activeDialog.dismiss()")&&validated<handoff.indexOf("menuDrawer.dismiss()")&&validated<handoff.indexOf("closeDevProviderDialog()")&&handoff.indexOf("closeDevProviderDialog()")<handoff.indexOf("prepareDraft(review)"),"only valid reviewed handoff dismisses stale approval/menu/provider config");
        int complete=fgs.indexOf("private void complete("),released=fgs.indexOf("private void released(",complete);
        ck(complete>=0&&released>complete&&fgs.substring(complete,released).indexOf("completionReason(")<fgs.substring(complete,released).indexOf("terminal=reason")&&fgs.substring(complete,released).contains("completionReason("),"queued completion honors newer Stop before terminal publish");
        ck(fgs.substring(released).contains("completionReason(")&&fgs.substring(released).indexOf("terminal=reason")<fgs.substring(released).indexOf("PhoneiVoiceService.offerWake(this)"),"release cancels stale event and handoff when stopped");
        ck(!session.contains(".send(")&&!session.contains("executeCommand")&&!session.contains("CloudClient")&&!session.contains("FLAG_SHOW_WHEN_LOCKED")&&!session.contains("requestDismissKeyguard"),"no action/network/lock bypass");
        System.out.println(count+" public assistant session checks passed");
    }
}
