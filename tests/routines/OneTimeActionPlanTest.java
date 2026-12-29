package com.phonei.app;
import java.util.*;

/** Pure validation/one-time review state fixtures, no Android handoff is executed. */
public final class OneTimeActionPlanTest {
    private static int count;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);count++;}
    private static OneTimeActionPlan.Validation plan(String... fields){return OneTimeActionPlan.validate(Arrays.asList(fields));}
    public static void main(String[] args){
        OneTimeActionPlan.Validation one=plan("phone settings kholo","");
        check(one.issue==OneTimeActionPlan.Issue.NONE&&one.plan.steps.equals(Collections.singletonList("Open settings")),
            "one exact local action permitted, trailing blank ignored");
        OneTimeActionPlan.Validation multi=plan("abre los ajustes","Open calculator","");
        check(multi.plan!=null&&multi.plan.steps.equals(Arrays.asList("Open settings","Open calculator")),"ordered canonical steps");
        check(plan("","Open calculator").issue==OneTimeActionPlan.Issue.GAP&&plan("Open settings","","Open camera").field==2,
            "blank gap cannot silently change action order");
        check(plan("","").issue==OneTimeActionPlan.Issue.EMPTY&&OneTimeActionPlan.validate(null).plan==null,"empty plan refused");
        check(plan("Open settings","Open calculator","Open camera","Open settings","Open Wi-Fi settings","Open Bluetooth settings").issue==OneTimeActionPlan.Issue.TOO_MANY,
            "over five separately entered fields refused");
        for(String invalid:Arrays.asList("Open settings; Open calculator","Open settings\nOpen calculator",
                "Open settings and open calculator","Search for private query","Open https://example.com",
                "Weather","Map Delhi","Call 1234567890","SMS 1234567890: hi","cancel","qa learned phrase"))
            check(plan(invalid).issue==OneTimeActionPlan.Issue.UNSAFE,"unsafe or compound field refused");
        boolean immutable=false;try{multi.plan.steps.add("Open camera");}catch(UnsupportedOperationException expected){immutable=true;}
        check(immutable,"preview is immutable");
        WorkflowSession run=WorkflowSession.oneTime("One-time plan",multi.plan);
        check(run.oneTime&&!run.awaiting()&&run.ordinal()==1&&run.next().kind==Command.Kind.SETTINGS&&!run.confirmResult(true),
            "start exposes first review only");
        Command first=run.next();
        check(run.markUncertain(first)&&run.next()==null&&!run.markUncertain(first),"fresh handoff cannot repeat while awaiting result");
        check(run.retryKnownFailure(first)&&run.next()==first&&run.ordinal()==1,"known failed launch returns to fresh review");
        check(run.markUncertain(first)&&run.confirmResult(true)&&run.ordinal()==2
            &&run.next().kind==Command.Kind.CALCULATOR,"explicit result only advances");
        run.cancel();
        check(run.done()&&run.next()==null&&!run.confirmResult(true),"cancel prevents further action");
        WorkflowSession single=WorkflowSession.oneTime("Single",one.plan);
        check(single.count()==1&&single.markUncertain(single.next())&&single.confirmResult(true)&&single.complete(),
            "one-time single step completes only with explicit result");
        boolean savedRejectsSingle=false;try{new WorkflowSession("Saved",one.plan.commands);}catch(IllegalArgumentException expected){savedRejectsSingle=true;}
        check(savedRejectsSingle,"saved multi-step checkpoint session still requires at least two steps");
        check(RouteBook.validAlias("qa reviewed plan",multi.plan.draft()),"explicit save can use existing route validation");
        System.out.println(count+" one-time plan validation/review checks passed (no native actions executed)");
    }
}
