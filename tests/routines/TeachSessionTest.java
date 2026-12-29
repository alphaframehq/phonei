package com.phonei.app;
import java.util.*;

/** Pure teaching draft tests: no device intents are executed. */
public final class TeachSessionTest {
    private static int count;
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);count++;}
    public static void main(String[] args){
        TeachSession session=new TeachSession();
        Command settings=Command.parse("phone settings kholo"),camera=Command.parse("Open camera");
        check(session.phase()==TeachSession.Phase.RECORDING&&session.steps().isEmpty(),"fresh visible draft has no recorded steps");
        check(!session.confirmResult(true)&&!session.reportHandoff(true),"result cannot record without explicit reviewed handoff");
        for(String input:Arrays.asList("Call 1234567890","SMS 1234567890: private","Search for private info","Open https://example.com","Weather","Map Delhi","cancel","unknown")){
            check(TeachSession.canonical(Command.parse(input))==null&&!session.canAccept(Command.parse(input)),"nonlocal/unapproved action excluded");
        }
        check(TeachSession.canonical(new Command(Command.Kind.WIFI,0,"unexpected",""))==null,"no arbitrary action payload");
        check(session.beginHandoff(settings)&&session.phase()==TeachSession.Phase.HANDOFF_PENDING
            &&session.steps().isEmpty(),"approved handoff not result");
        check(!session.beginHandoff(camera)&&!session.confirmResult(true),"pending handoff cannot record or approve another");
        check(session.reportHandoff(false)&&session.count()==0&&session.phase()==TeachSession.Phase.RECORDING,"failed launch discarded");
        check(session.beginHandoff(settings)&&session.reportHandoff(true)&&session.count()==0
            &&session.phase()==TeachSession.Phase.AWAITING_RESULT,"opened handoff awaits user result");
        check(session.confirmResult(false)&&session.count()==0,"failed result does not record");
        check(session.beginHandoff(settings)&&session.reportHandoff(true)&&session.confirmResult(true)
            &&session.draft().equals("Open settings")&&!session.confirmResult(true),"success records canonical action once");
        check(session.beginHandoff(camera)&&session.reportHandoff(true),"second action opens");
        session.stop();
        check(session.phase()==TeachSession.Phase.REVIEW&&session.count()==1&&session.pending()==null
            &&!session.confirmResult(true),"stop discards unconfirmed result, preserves confirmed draft");
        check(session.resume(),"explicit resume");
        for(int i=1;i<5;i++)check(session.beginHandoff(camera)&&session.reportHandoff(true)&&session.confirmResult(true),"confirmed bounded step");
        check(session.count()==5&&session.phase()==TeachSession.Phase.REVIEW&&!session.canAccept(camera)&&!session.resume(),"five steps auto-review only");
        check(TeachSession.reviewedDraft("Open calculator; abre los ajustes").equals("Open calculator; Open settings"),
            "multilingual manually edited draft canonicalized");
        check(TeachSession.reviewedDraft("Open calculator; Weather")==null
            &&TeachSession.reviewedDraft("Open camera; Call 1234567890")==null
            &&TeachSession.reviewedDraft("")==null,"invalid/sensitive draft excluded");
        check(TeachSession.reviewedDraft(session.draft())!=null&&RouteBook.validAlias("qa focus routine",session.draft()),
            "confirmed draft fits existing route validation");
        check(session.markSaved()&&session.phase()==TeachSession.Phase.SAVED&&session.count()==0,"explicit save clears memory draft");
        TeachSession discard=new TeachSession();
        check(discard.beginHandoff(settings)&&discard.reportHandoff(true),"discard case pending");
        discard.discard();
        check(discard.phase()==TeachSession.Phase.DISCARDED&&discard.pending()==null&&discard.steps().isEmpty()
            &&!discard.confirmResult(true),"discard cannot recover/replay");
        check(TeachSession.canonical(Command.parse("Set a timer for 5 minutes")).equals("Set a timer for 5 minutes")
            &&TeachSession.canonical(Command.parse("Set an alarm for 7 AM")).equals("Set an alarm for 07:00"),"typed timing canonicalization only");
        check(TeachSession.canonical(new Command(Command.Kind.TIMER,181))==null
            &&TeachSession.canonical(new Command(Command.Kind.ALARM,1440))==null,"invalid duration and clock bounds");
        System.out.println(count+" teach-by-doing local draft checks passed (no native actions executed)");
    }
}
