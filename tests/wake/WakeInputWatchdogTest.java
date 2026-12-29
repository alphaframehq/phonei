package com.phonei.app;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

public final class WakeInputWatchdogTest {
    private static int count;
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);count++;}
    static final WakeInputWatchdog.Result ACTIVE=WakeInputWatchdog.Result.ACTIVE,EXPIRED=WakeInputWatchdog.Result.EXPIRED,
        FAILED=WakeInputWatchdog.Result.INPUT_FAILED,SILENCED=WakeInputWatchdog.Result.INPUT_SILENCED;
    public static void main(String[] args)throws Exception{
        short[] quiet=new short[WakeFeatures.FRAME],low=new short[WakeFeatures.FRAME];
        Arrays.fill(low,(short)1);
        WakeInputWatchdog stalled=new WakeInputWatchdog(100,true);
        check(stalled.afterRead(5099,quiet,0)==ACTIVE,"zero-count reads do not immediately fail");
        check(stalled.beforeRead(5100,false)==FAILED,"five seconds without input is terminal");
        check(stalled.afterRead(5101,low,low.length)==FAILED,"late audio cannot revive failed session");
        WakeInputWatchdog error=new WakeInputWatchdog(0,false);
        check(error.afterRead(1,quiet,-3)==FAILED,"Android read error is terminal");
        check(new WakeInputWatchdog(0,false).afterRead(1,quiet,quiet.length+1)==FAILED,"invalid length fails closed");
        check(new WakeInputWatchdog(0,false).beforeRead(1,true)==SILENCED,"Android client-silenced is terminal");
        check(new WakeInputWatchdog(50,false).beforeRead(49,false)==FAILED,"clock rollback fails closed");
        WakeInputWatchdog zeros=new WakeInputWatchdog(0,false);
        for(int frame=1;frame<150;frame++)check(zeros.afterRead(frame*20,quiet,quiet.length)==ACTIVE,"less than three seconds exact-zero");
        check(zeros.afterRead(3000,quiet,quiet.length-1)==ACTIVE,"partial reads below threshold");
        check(zeros.afterRead(3001,quiet,1)==SILENCED,"three seconds exact zero across partial reads");
        check(zeros.afterRead(3002,low,low.length)==SILENCED,"no automatic re-arm after privacy silencing");
        WakeInputWatchdog intermittent=new WakeInputWatchdog(0,false);
        for(int frame=1;frame<150;frame++)intermittent.afterRead(frame*20,quiet,quiet.length);
        check(intermittent.afterRead(3000,low,1)==ACTIVE,"nonzero sample resets exact-zero counter");
        for(int frame=151;frame<299;frame++)intermittent.afterRead(frame*20,quiet,quiet.length);
        check(intermittent.beforeRead(5990,false)==ACTIVE,"quiet after nonzero has its own threshold");
        short[] poisonedTail=new short[quiet.length];Arrays.fill(poisonedTail,(short)32767);poisonedTail[0]=0;
        WakeInputWatchdog partial=new WakeInputWatchdog(0,false);
        // Only the initialized part of the read can affect consecutive-zero accounting.
        for(int n=1;n<WakeInputWatchdog.ZERO_LIMIT;n++)partial.afterRead(1,poisonedTail,1);
        check(partial.afterRead(2,poisonedTail,1)==SILENCED,"unused PCM tail ignored");
        for(boolean enrollment:new boolean[]{true,false}){
            long max=enrollment?WakeInputWatchdog.ENROLL_MS:WakeInputWatchdog.LISTEN_MS;
            WakeInputWatchdog bounded=new WakeInputWatchdog(0,enrollment);
            for(long t=20;t<max;t+=20){
                if(bounded.afterRead(t,low,low.length)!=ACTIVE)throw new AssertionError("ordinary low-energy input rejected prematurely");
            }
            check(bounded.beforeRead(max-1,false)==ACTIVE,"active below original duration");
            check(bounded.afterRead(max,low,low.length)==EXPIRED,"no candidate on deadline");
            check(bounded.afterRead(max+1,low,low.length)==EXPIRED,"expiry cannot revive");
        }
        String personal=new String(Files.readAllBytes(Paths.get("src/com/phonei/app/PersonalWake.java")),StandardCharsets.UTF_8);
        check(personal.contains("AudioRecord.READ_NON_BLOCKING")&&personal.contains("watchdog.afterRead"),"real recorder uses bounded read and counts");
        check(personal.contains("getActiveRecordingConfiguration()")&&personal.contains("isClientSilenced()"),"public API29 silencing recheck");
        check(personal.indexOf("record.release()")<personal.indexOf("main.post(")&&personal.indexOf("Arrays.fill(chunk,(short)0)")<personal.indexOf("main.post("),"callback is after recorder and PCM cleanup");
        check(personal.contains("if(id==generation)callback.done")&&personal.contains("else if(features!=null)Arrays.fill(features,0)"),"stale enrollment result discarded and erased");
        check(personal.contains("if(!accepted||!enrollment)Arrays.fill(candidate,0)")&&personal.contains("found=enrollment?candidate:null"),"non-enrollment features don't persist");
        check(!personal.contains("FileOutputStream")&&!personal.contains("startForegroundService")&&!personal.contains("SpeechRecognizer"),"no raw persistence or new background capture");
        System.out.println(count+" foreground wake watchdog and boundary checks passed");
    }
}
