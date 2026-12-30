package com.phonei.app;

/** Exercises the actual one-use config handoff, not a parallel mock of its state machine. */
public final class CoreSessionStateTest {
    private static int checked;
    static void ck(boolean ok,String why){checked++;if(!ok)throw new AssertionError(why);}
    static final Object ERA=new Object();
    private static final class Rows implements CoreSessionState.Rows {
        String role="assistant",text="completed reply";int reads;
        public String role(int i){reads++;return i==0?"user":role;}
        public String text(int i){reads++;return i==0?"नमस्ते 🙂":text;}
    }
    static CoreSessionState capture(boolean enabled,int count,int prefix,Rows rows){
        return CoreSessionState.capture(true,true,ERA,enabled,count,prefix,rows,7,100);
    }
    public static void main(String[] ignored)throws Exception{
        Rows rows=new Rows();
        CoreSessionState h=capture(true,2,1,rows);
        rows.role="other";rows.text="changed source"; // No old UI/source reference.
        CoreSessionState.Transcript t=h.take(true,ERA,true,7,101);
        ck(t!=null&&t.size()==2&&t.privatePrefix==1,"on + preconsent cutoff");
        ck("नमस्ते 🙂".equals(t.text(0))&&"completed reply".equals(t.text(1)),"ordered completed text only");
        ck("user".equals(t.role(0))&&"assistant".equals(t.role(1)),"ordered roles");
        ck(h.take(true,ERA,true,7,101)==null,"successful read burns token");
        for(boolean enabled:new boolean[]{false,true}){
            for(int n:new int[]{1,2,79,80})for(int cut=0;cut<=n;cut++){
                CoreSessionState.Transcript view=capture(enabled,n,cut,new Rows()).take(true,ERA,enabled,7,101);
                ck(view!=null&&view.size()==n&&view.privatePrefix==(enabled?cut:n),"never broaden consent");
                HistoryBoundary storage=new HistoryBoundary();storage.beginAfter(view.privatePrefix);
                ck(storage.startIndex(n)==(enabled?cut:n),"real durable-history cutoff");
            }
            CoreSessionState mismatch=capture(enabled,2,1,new Rows());
            ck(mismatch.take(true,ERA,!enabled,7,101)==null&&mismatch.take(true,ERA,enabled,7,101)==null,"consent flip burns retention");
            CoreSessionState reset=capture(enabled,2,1,new Rows());
            ck(reset.take(true,new Object(),enabled,7,101)==null&&reset.take(true,ERA,enabled,7,101)==null,"reset and off-on invalidate old epoch");
            CoreSessionState locked=capture(enabled,2,1,new Rows());
            ck(locked.take(false,ERA,enabled,7,101)==null&&locked.take(true,ERA,enabled,7,101)==null,"lock burns retention");
        }
        for(long when:new long[]{99,100L+CoreSessionState.MAX_AGE_MS+1,Long.MAX_VALUE}){
            CoreSessionState expired=capture(true,2,0,new Rows());
            ck(expired.take(true,ERA,true,7,when)==null&&expired.take(true,ERA,true,7,101)==null,"expired/reversed clock rejects and burns");
        }
        ck(capture(true,2,0,new Rows()).take(true,ERA,true,7,100+CoreSessionState.MAX_AGE_MS)!=null,"last valid tick");
        ck(capture(true,2,0,new Rows()).take(true,ERA,true,8,101)==null,"not another task");
        Rows unopened=new Rows();
        ck(CoreSessionState.capture(false,true,ERA,false,2,0,unopened,7,100)==null,"no handoff background/finish");
        ck(CoreSessionState.capture(true,false,ERA,true,2,0,unopened,7,100)==null,"no handoff on locked configuration");
        ck(CoreSessionState.capture(true,true,null,true,2,0,unopened,7,100)==null,"missing ownership");
        ck(capture(true,0,0,unopened)==null&&capture(true,81,0,unopened)==null,"exact count bound");
        ck(capture(true,2,-1,unopened)==null&&capture(true,2,3,unopened)==null,"bad cutoff fails closed");
        ck(unopened.reads==0,"ineligible transfer never reads transcript");
        Rows bad=new Rows();bad.role="system";ck(capture(true,2,0,bad)==null,"no operational roles");
        bad.role="assistant";bad.text=null;ck(capture(true,2,0,bad)==null,"invalid text");
        bad.text=new String(new char[CoreSessionState.MAX_MESSAGE_CHARS+1]);ck(capture(true,2,0,bad)==null,"no oversized message");
        CoreSessionState.CredentialBoundary credentials=new CoreSessionState.CredentialBoundary();
        String[] ordinaryBeforeEnrollment={"ordinary content","TEST-FIXTURE-credential"};
        credentials.inspect(2,i->ordinaryBeforeEnrollment[i],v->false);
        ck(credentials.permitsHandoff(),"unknown string remains ordinary");
        credentials.inspect(2,i->ordinaryBeforeEnrollment[i],v->v.contains("TEST-FIXTURE-credential"));
        ck(!credentials.permitsHandoff(),"previous chat becomes known credential");
        credentials.inspect(0,i->{throw new AssertionError("read after block");},v->false);
        ck(!credentials.permitsHandoff(),"key invalidation cannot revive unsafe handoff");
        CoreSessionState.CredentialBoundary oversized=new CoreSessionState.CredentialBoundary();
        oversized.inspect(81,i->{throw new AssertionError("unbounded read");},v->false);
        ck(!oversized.permitsHandoff(),"unbounded visible data cannot transfer");
        // Source integration checks complement the real helper tests: neither
        // complete-reply terminal may publish after a lock/power transition.
        String activity=new String(java.nio.file.Files.readAllBytes(
            java.nio.file.Paths.get("src/com/phonei/app/MainActivity.java")),java.nio.charset.StandardCharsets.UTF_8);
        for(String callback:new String[]{"(pageResult,answer,error)->{","(answer,ok,httpStatus)->{"}){
            int start=activity.indexOf(callback);
            ck(start>=0,"actual callback");
            int end=activity.indexOf("});",start);
            String body=activity.substring(start,end);
            int gate=body.indexOf("if(!streamScreenInteractive()||!routineForeground()){cancelCloud();return;}");
            ck(body.indexOf("if(!activeCloud")>=0&&gate>body.indexOf("if(!activeCloud")
                &&gate<body.indexOf("activeCloud=false;")&&gate<body.indexOf("append("),"terminal checked before completion");
        }
        // Display retention cannot substitute for the user-facing recovery warning.
        // Installed PhoneiSmoke also requires this label after Android recreates
        // the Activity while an uncertain Settings handoff awaits confirmation.
        String warning="Recovered routine. Check previous result.";
        ck(CoreSessionState.needsRecoveryNotice(null,null,warning),"empty cold chat needs recovery warning");
        ck(CoreSessionState.needsRecoveryNotice("assistant","Request handed to Android.",warning),"retained conversation alone cannot suppress recovery warning");
        ck(!CoreSessionState.needsRecoveryNotice("assistant",warning,warning),"unchanged re-entry will not stack identical notices");
        ck(CoreSessionState.needsRecoveryNotice("user",warning,warning),"a user's text is not system recovery notice");
        ck(CoreSessionState.needsRecoveryNotice("assistant","रूटीन फिर मिली।",warning),"new locale has its visible warning");
        int recovery=activity.indexOf("if(recovered!=null){",activity.indexOf("if(stateBundle==null)readEntryIntent"));
        int teaching=activity.indexOf("if(stateBundle!=null&&stateBundle.getBoolean(\"teachingStopped",recovery);
        ck(recovery>0&&teaching>recovery,"recovery warning branch");
        String body=activity.substring(recovery,teaching);
        ck(body.contains("CoreSessionState.needsRecoveryNotice")&&body.contains("Recovered routine.")
            &&body.contains("append(\"assistant\",notice)")&&!body.contains("!retained"),"conditional notice is not suppressed by retained display");

        for(int flags=0;flags<16;flags++)
            ck(CoreSessionState.foregroundOwner((flags&1)!=0,(flags&2)!=0,(flags&4)!=0,(flags&8)!=0)
                ==(flags==15),"actual owner needs foreground, page, screen and unlock");
        int offStart=activity.indexOf("if(!Intent.ACTION_SCREEN_OFF.equals(intent.getAction()))");
        String off=activity.substring(offStart,activity.indexOf("int bg,panel,line",offStart));
        for(String stop:new String[]{"cancelReader();","cancelPack();","cancelCloud();","cancelGatewayStatus();",
                "stopSpeech();","stopReading();","stopWake();","cancelSpeechCapabilityCheck();","closeDevProviderDialog();",
                "devProviderSession.disable();","activeDialog.dismiss();"})
            ck(off.contains(stop),"screen off cancels foreground-owned work: "+stop);
        ck(off.indexOf("redactDevCredentialDraft();")>=0&&off.indexOf("redactDevCredentialDraft();")<off.indexOf("devProviderSession.disable();"),
            "screen off redacts before destroying known-key matcher");
        int readerStart=activity.indexOf("reader.read(url,(result, failure)->{");
        String reader=activity.substring(readerStart,activity.indexOf("});",readerStart));
        ck(reader.indexOf("visibleForegroundPage(\"home\")")>=0&&reader.indexOf("visibleForegroundPage(\"home\")")<reader.indexOf("ResearchPreview.show"),"reader cannot publish after lost foreground");
        int packStart=activity.indexOf("void downloadPart(");
        String pack=activity.substring(packStart,activity.indexOf("void cancelPack()",packStart));
        int packGate=pack.lastIndexOf("if(!visibleForegroundPage(\"appearance\")){cancelPack();return;}");
        ck(packGate>=0&&packGate<pack.indexOf("uiPack.merge")&&packGate<pack.indexOf("downloadPart(code,server,index+1,result)"),"pack cannot chain next request after lost foreground");
        for(String callback:new String[]{"gatewayStatusClient.check(origin,gatewaySession,(status,error)->{","gatewayStatusClient.activate(origin,gatewaySession,reviewed,(credential,error)->{"}){
            int gatewayStart=activity.indexOf(callback);
            ck(gatewayStart>=0,"actual gateway callback");
            String gateway=activity.substring(gatewayStart,activity.indexOf("});",gatewayStart));
            ck(gateway.contains("!manualGatewayDialogAllowed()"),"gateway terminal rechecks native foreground lock/power");
        }
        ck(activity.contains("return visibleForegroundPage(\"ai\");"),"gateway uses shared page gate");
        String providerDialog=new String(java.nio.file.Files.readAllBytes(
            java.nio.file.Paths.get("src/com/phonei/app/DevProviderDialog.java")),java.nio.charset.StandardCharsets.UTF_8);
        ck(providerDialog.contains("return allowed(activity)&&activity.visibleForegroundPage(\"ai\");"),"provider dialog uses same page gate");
        int redact=activity.indexOf("void redactDevCredentialDraft(){");
        ck(activity.indexOf("observeKnownChatCredentials();",redact)<activity.indexOf("if(gatewaySession.containsActiveBearer(draft))",redact),"observe before clearing active draft");
        ck(activity.contains("&&configCredentials.permitsHandoff()&&store.historyEra()==historyEra"),"real non-config transfer is denied after credential observation");
        String s="A🙂B";
        ck(CoreSessionState.caret(s,2)==1&&CoreSessionState.caret(s,3)==3,"no split UTF-16");
        ck(CoreSessionState.caret(s,Integer.MIN_VALUE)==0&&CoreSessionState.caret(s,Integer.MAX_VALUE)==4,"clamp bad caret offsets");
        System.out.println("Core session lifecycle: "+checked+" checks passed.");
    }
}
