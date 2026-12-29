package com.phonei.app;

import java.util.Collections;
import java.util.Map;

/** Regression for real Hindi/Hinglish night half-day reversal and Unicode NEL compound commands.
 * Tests actual routing, not Android action invocation or a real alarm. */
public final class CommandPeriodBoundaryTest {
    private static int total, failed;
    private static void check(boolean yes,String label) {
        total++;if(!yes){failed++;System.out.println("FAIL: "+label);}
    }
    private static void alarm(String phrase,int expected){
        Command command=Command.parse(phrase);
        check(command.kind==Command.Kind.ALARM&&command.value==expected,
            "time "+phrase+" expected "+expected+" got "+command.kind+":"+command.value);
        Map<String,String> empty=Collections.emptyMap();
        RequestRouter.Decision local=RequestRouter.plan(phrase,false,empty,empty,RequestRouter.CloudState.OFFLINE);
        check(local.route==RequestRouter.Route.ACTION_REVIEW&&local.command!=null&&local.command.kind==Command.Kind.ALARM
                &&local.command.value==expected&&!ActionApproval.canRemember(local.command,local.directAction,false),
            "fresh action review only: "+phrase);
        RequestRouter.Decision shared=RequestRouter.plan(phrase,true,empty,empty,RequestRouter.CloudState.READY_GATEWAY);
        check(shared.route==RequestRouter.Route.CLOUD_ANALYSIS&&shared.command==null&&shared.steps.isEmpty(),
            "shared phrase cannot open alarm: "+phrase);
    }
    private static void unknown(String phrase){
        Command c=Command.parse(phrase);
        check(c.kind==Command.Kind.UNKNOWN,"ambiguous phrase abstains: "+phrase+" got "+c.kind+":"+c.value);
        Map<String,String> empty=Collections.emptyMap();
        RequestRouter.Decision plan=RequestRouter.plan(phrase,false,empty,empty,RequestRouter.CloudState.OFFLINE);
        check(plan.route==RequestRouter.Route.OFFLINE_ONLY&&plan.command==null&&plan.steps.isEmpty(),
            "offline fallback, no handoff: "+phrase+" got "+plan.route);
    }
    public static void main(String[] args){
        alarm("raat 1 baje ka alarm lagao",60);
        alarm("रात १ बजे का अलार्म लगाओ",60);
        alarm("raat 2:15 alarm",135);
        alarm("रात ३:३० बजे का अलार्म",210);
        alarm("raat ٤ baje alarm",240);
        alarm("रात ८ बजे का अलार्म",1200);
        alarm("raat 9:45 alarm",1305);
        alarm("रात ११:५९ बजे का अलार्म",1439);
        alarm("subah 7 baje ka alarm",420);
        alarm("shaam 7 baje ka alarm",1140);
        alarm("alarm 05:00",300);
        alarm("alarm 12 am",0);
        alarm("alarm 12 pm",720);
        unknown("raat 5 baje alarm");
        unknown("रात ६ बजे का अलार्म");
        unknown("raat 7 alarm");
        unknown("रात १२ बजे का अलार्म");
        unknown("raat 1 pm alarm");
        unknown("रात १३ बजे का अलार्म");
        unknown("raat 1 baje alarm; open camera");
        unknown("search weather\u0085open camera");
        unknown("map City\u0085５分のタイマー");
        unknown("search weather\u2028open camera"); // existing line separator behavior
        Command query=Command.parse("search weather\u0085forecast");
        check(query.kind==Command.Kind.SEARCH&&"weather\u0085forecast".equals(query.arg),"literal newline payload preserved where no second intent exists");
        Command sms=Command.parse("sms 1234567: weather\u0085open camera");
        check(sms.kind==Command.Kind.SMS&&"weather\u0085open camera".equals(sms.body),"explicit SMS body preserved, no second action");
        System.out.println("CommandPeriodBoundaryTest checks="+total+" failed="+failed);
        if(failed!=0)throw new AssertionError("Focused parser regression");
    }
}
