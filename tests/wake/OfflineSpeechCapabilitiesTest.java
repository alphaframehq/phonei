package com.phonei.app;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static com.phonei.app.OfflineSpeechCapabilities.State.*;
import static com.phonei.app.OfflineSpeechCapabilities.Action.*;
import static com.phonei.app.OfflineSpeechCapabilities.SwitchStatus.*;
import static com.phonei.app.OfflineSpeechCapabilities.SwitchObservation.*;

public final class OfflineSpeechCapabilitiesTest {
    private static int checks;
    private static List<String> list(String... x){return Arrays.asList(x);}
    private static void same(Object actual,Object expected,String label){
        if(!actual.equals(expected))throw new AssertionError(label+": "+actual+" != "+expected);
        checks++;
    }
    private static void yes(boolean result,String label){
        if(!result)throw new AssertionError(label);checks++;
    }
    public static void main(String[] args){
        OfflineSpeechCapabilities pre=OfflineSpeechCapabilities.unknown(30,true);
        same(pre.status("hi-IN"),OfflineSpeechCapabilities.State.SERVICE_UNAVAILABLE,"API30 no local recognizer");
        OfflineSpeechCapabilities api31=OfflineSpeechCapabilities.unknown(31,true);
        same(api31.status("hi-IN"),OfflineSpeechCapabilities.State.SUPPORT_UNKNOWN,"API31 service yes, language unknown");
        same(api31.action("hi-IN"),TRY_LOCAL_ON_EXPLICIT_TAP,"unknown explicit local attempt only");
        same(api31.autoSwitch(true,list("hi-IN","en-IN")).status,API_UNAVAILABLE,"no switching API31");
        same(OfflineSpeechCapabilities.unknown(36,false).action("en-US"),TYPE_OR_SELECT_INSTALLED_LANGUAGE,"no service typing fallback");
        same(OfflineSpeechCapabilities.unknown(33,true).status("hi-IN"),OfflineSpeechCapabilities.State.SUPPORT_UNKNOWN,"service query failure not unsupported");
        same(OfflineSpeechCapabilities.reported(33,true,null,list(),list(),list()).status("hi-IN"),
            OfflineSpeechCapabilities.State.SUPPORT_UNKNOWN,"malformed list unknown");
        same(OfflineSpeechCapabilities.reported(32,true,list("en-IN"),list(),list(),list()).status("en-IN"),
            OfflineSpeechCapabilities.State.SUPPORT_UNKNOWN,"pre33 cannot establish support from lists");

        List<String> mutable=new ArrayList<>(list("en-IN","HI-in","ja-JP","zh-Hant-TW","bad_tag"));
        OfflineSpeechCapabilities cap=OfflineSpeechCapabilities.reported(34,true,mutable,
            list("es-ES","hi-IN"),list("es-ES","fr-FR","en-IN","de-DE"),list("ar-EG","de-DE","en-IN"));
        mutable.clear();
        same(cap.status(" hi-in "),INSTALLED,"canonical case; snapshot defensive");
        same(cap.status("en-IN"),INSTALLED,"installed beats pending/downloadable/online");
        same(cap.status("es-ES"),DOWNLOAD_PENDING,"pending beats downloadable");
        same(cap.status("fr-FR"),DOWNLOADABLE,"available for explicit download");
        same(cap.status("de-DE"),DOWNLOADABLE,"local download beats online availability");
        same(cap.status("ar-EG"),ONLINE_ONLY,"online reporting never selected for local");
        same(cap.status("en-US"),OfflineSpeechCapabilities.State.NOT_REPORTED,"same base, different region unverified");
        same(cap.status("en"),OfflineSpeechCapabilities.State.NOT_REPORTED,"no base alias guess");
        same(cap.status("zh-Hant-TW"),INSTALLED,"script/region preserved");
        same(cap.status("zh-Hans-TW"),OfflineSpeechCapabilities.State.NOT_REPORTED,"different script unverified");
        same(cap.status("Auto"),INVALID_LANGUAGE,"Auto not a language tag");
        same(cap.status("bad_tag"),INVALID_LANGUAGE,"strict BCP47, not underscores");
        same(cap.status(""),INVALID_LANGUAGE,"empty rejected");
        same(cap.status(null),INVALID_LANGUAGE,"null rejected");
        same(cap.status("und"),INVALID_LANGUAGE,"undetermined rejected");
        same(cap.action("hi-IN"),USE_LOCAL_ON_EXPLICIT_TAP,"installed requires tap");
        same(cap.action("es-ES"),WAIT_OR_TYPE,"pending cannot be silently requested again");
        same(cap.action("fr-FR"),OFFER_EXPLICIT_DOWNLOAD_OR_TYPE,"download is offer only");
        same(cap.action("ar-EG"),TYPE_OR_SELECT_INSTALLED_LANGUAGE,"online excluded");
        same(cap.action("en-US"),TYPE_OR_SELECT_INSTALLED_LANGUAGE,"unknown reported locale excluded");

        OfflineSpeechCapabilities.SwitchPlan plan=cap.autoSwitch(true,list("hi-in","en-IN","es-ES","ar-EG","HI-IN","ja-JP","bad_tag"));
        same(plan.status,MAY_REQUEST,"at least two installed Auto candidates");
        same(plan.installedAllowlist,list("hi-IN","en-IN","ja-JP"),"only exact installed candidates and deduplicated");
        yes(plan.mayRequest(),"request is not an observed success");
        try{plan.installedAllowlist.add("es-ES");throw new AssertionError("modifiable allowlist");}
        catch(UnsupportedOperationException expected){checks++;}
        same(cap.autoSwitch(false,list("hi-IN","en-IN")).status,EXPLICIT_LANGUAGE,"explicit language no switching");
        same(cap.autoSwitch(true,list("hi-IN","es-ES")).status,NEEDS_MULTIPLE_INSTALLED_MODELS,"one installed, pending excluded");
        same(cap.autoSwitch(true,null).status,NEEDS_MULTIPLE_INSTALLED_MODELS,"no allowlist no auto switch");
        same(OfflineSpeechCapabilities.reported(33,true,list("hi-IN","en-IN"),list(),list(),list())
            .autoSwitch(true,list("hi-IN","en-IN")).status,API_UNAVAILABLE,"API33 models without switch API");
        same(OfflineSpeechCapabilities.unknown(34,true).autoSwitch(true,list("hi-IN","en-IN")).status,
            OfflineSpeechCapabilities.SwitchStatus.SUPPORT_UNKNOWN,"unknown installed tags not assumed");

        same(OfflineSpeechCapabilities.observedSwitch(33,1),OfflineSpeechCapabilities.SwitchObservation.NOT_REPORTED,"pre34 ignores result");
        same(OfflineSpeechCapabilities.observedSwitch(34,null),OfflineSpeechCapabilities.SwitchObservation.NOT_REPORTED,"no callback is not proof");
        same(OfflineSpeechCapabilities.observedSwitch(34,0),NOT_ATTEMPTED,"not attempted");
        same(OfflineSpeechCapabilities.observedSwitch(34,1),SUCCEEDED_THIS_CHUNK,"observed success limited to this chunk");
        same(OfflineSpeechCapabilities.observedSwitch(34,2),FAILED,"failed");
        same(OfflineSpeechCapabilities.observedSwitch(34,3),SKIPPED_NO_MODEL_OR_NOT_ALLOWED,"missing or not allowlisted");
        same(OfflineSpeechCapabilities.observedSwitch(34,99),OfflineSpeechCapabilities.SwitchObservation.NOT_REPORTED,"unknown code");
        System.out.println(checks+" offline speech capability checks passed");
    }
}
