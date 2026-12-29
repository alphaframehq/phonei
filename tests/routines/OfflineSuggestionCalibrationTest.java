package com.phonei.app;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Narrow actual local-router regressions, no device, model inference or network.
 * Weighted suggestions abstain on unsupported words/intent rather than pretending
 * to recognize a general natural-language request. */
public final class OfflineSuggestionCalibrationTest {
    private static int checks,failures;
    private static final Map<String,String> EMPTY=Collections.emptyMap();
    private static void check(boolean yes,String message){
        checks++;if(!yes){failures++;System.out.println("FAIL: "+message);}
    }
    private static void abstain(String phrase){
        OfflineSkillRouter.Decision skill=OfflineSkillRouter.route(phrase,false);
        check(skill.kind==OfflineSkillRouter.Kind.NONE,"skill abstains: "+phrase+" ("+skill.kind+")");
        RequestRouter.Decision local=RequestRouter.plan(phrase,false,EMPTY,EMPTY,RequestRouter.CloudState.OFFLINE);
        check(local.route==RequestRouter.Route.OFFLINE_ONLY&&local.command==null&&local.steps.isEmpty(),
            "unsupported offline fallback no local action: "+phrase+" ("+local.route+")");
        RequestRouter.Decision cloud=RequestRouter.plan(phrase,false,EMPTY,EMPTY,RequestRouter.CloudState.READY_GATEWAY);
        check(cloud.route==RequestRouter.Route.CLOUD_REPLY&&cloud.command==null&&!cloud.directAction,
            "Smart Auto offers existing explicit cloud review only: "+phrase+" ("+cloud.route+")");
    }
    private static void suggest(String phrase,Command.Kind target){
        OfflineSkillRouter.Decision skill=OfflineSkillRouter.route(phrase,false);
        check(skill.kind==OfflineSkillRouter.Kind.SUGGESTION&&skill.suggestion!=null&&skill.suggestion.kind==target
            &&skill.suggestion.arg.isEmpty()&&skill.suggestion.body.isEmpty(),"known navigation suggestion preserved: "+phrase);
        RequestRouter.Decision plan=RequestRouter.plan(phrase,false,EMPTY,EMPTY,RequestRouter.CloudState.OFFLINE);
        check(plan.route==RequestRouter.Route.LOCAL_SKILL&&!plan.directAction&&plan.command!=null
            &&plan.command.kind==target&&!ActionApproval.canRemember(plan.command,plan.directAction,false),
            "fresh review only: "+phrase);
        check(OfflineSkillRouter.route(phrase,true).kind==OfflineSkillRouter.Kind.NONE,
            "shared phrase cannot propose action: "+phrase);
    }
    public static void main(String[] args){
        for(String phrase:new String[]{
            "how does wifi work",
            "how to use calculator",
            "show battery health",
            "how to improve wifi speed",
            "please find wifi driver",
            "wifi settings nicht öffnen",
            "ne change pas wifi settings",
            "wifi settings nhi kholo",
            "wifi settings jangan buka",
            "لا wifi settings",
            "n\u200bot show wifi settings",
            "find wifi\u0085open calendar",
            "find wifi；open calendar",
            "find wifi۔ open calendar",
            "find wifi\u2028open calendar",
            "how can I change wifi? open calculator later",
            "how can I change battery settings? open settings"
        })abstain(phrase);
        suggest("how can I change the brightness",Command.Kind.DISPLAY);
        suggest("how do I adjust screen brightness?",Command.Kind.DISPLAY);
        suggest("wifi kaise change kare",Command.Kind.WIFI);
        suggest("बैटरी सेटिंग्स कहाँ हैं",Command.Kind.BATTERY);
        suggest("वाई फाई सेटिंग्स कहाँ हैं?",Command.Kind.WIFI);
        suggest("find calculator",Command.Kind.CALCULATOR);
        suggest("show me the battery settings",Command.Kind.BATTERY);
        suggest("please open wifi settings on my phone",Command.Kind.WIFI);
        suggest("volume settings kaha hai",Command.Kind.SOUND);
        suggest("नोटिफिकेशन सेटिंग्स कैसे खोलें",Command.Kind.NOTIFICATIONS);
        check(OfflineSkillRouter.route("calculate 2+3*4",false).kind==OfflineSkillRouter.Kind.ANSWER,
            "arithmetic retained");
        check("5 km = 5000 m".equals(OfflineSkillRouter.route("convert 5 km to m",false).answer),"conversion retained");
        check(OfflineSkillRouter.route("what works offline",false).kind==OfflineSkillRouter.Kind.HELP,"explicit help retained");
        RequestRouter.Decision direct=RequestRouter.plan("open wifi settings",false,EMPTY,EMPTY,RequestRouter.CloudState.OFFLINE);
        check(direct.route==RequestRouter.Route.ACTION_REVIEW&&direct.directAction&&direct.command.kind==Command.Kind.WIFI,
            "exact direct command unchanged");
        Map<String,String> aliases=new HashMap<>();
        aliases.put("how does wifi work","Open settings; Open calculator");
        RequestRouter.Decision explicitAlias=RequestRouter.plan("how does wifi work",false,aliases,aliases,RequestRouter.CloudState.OFFLINE);
        check(explicitAlias.route==RequestRouter.Route.ROUTINE_REVIEW&&explicitAlias.steps.size()==2&&!explicitAlias.directAction,
            "explicit user-created alias precedence retained");
        System.out.println("OfflineSuggestionCalibrationTest checks="+checks+" failures="+failures);
        if(failures!=0)throw new AssertionError("calibration regression");
    }
}
