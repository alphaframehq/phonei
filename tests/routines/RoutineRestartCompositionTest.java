package com.phonei.app;

import java.util.*;

/** Synthetic composition of the exact 73012249 pure policies; no native or alarm calls.
 * The local strings represent committed snapshots, not an Android storage simulation. */
public final class RoutineRestartCompositionTest {
    private static int checks;
    private static final UUID RUN=new UUID(5,1), ROUTE=new UUID(5,2), REMINDER=new UUID(5,3), GEN=new UUID(5,4), NEXT=new UUID(5,5);
    private static final long NOW=2_000_000, DUE=NOW+RoutineReminder.WINDOW_MS;
    private static void check(boolean yes,String description){
        if(!yes)throw new AssertionError(description);checks++;
    }
    private static WorkflowSession.Checkpoint restore(String wire,long rev){
        return WorkflowSession.Checkpoint.restore(wire,ROUTE,rev,2);
    }
    private static WorkflowSession fresh(String wire,List<Command> steps){
        return WorkflowSession.recover("morning routine",steps,restore(wire,1));
    }
    private static RoutineReminderLedger roundTrip(RoutineReminderLedger.State state){
        check(state!=null,"transaction commits only matched snapshot");
        RoutineReminderLedger ledger=RoutineReminderLedger.restore(state.wire,state.routes);
        check(ledger!=null&&ledger.encode().equals(state.wire),"canonical restart");
        return ledger;
    }
    private static RoutineReminderLedger apply(RoutineReminderLedger ledger,Map<UUID,Long> routes,RoutineReminderBook.Plan plan,long now,boolean allowed){
        RoutineReminderLedger.Change change=RoutineReminderLedger.preparePlan(ledger.encode(),ledger.encode(),routes,plan,now,allowed,true);
        check(change!=null,"explicit synthetic plan");
        return roundTrip(change.commit(ledger.encode(),routes));
    }
    private static void reviewAndRecovery(){
        Map<String,String> routes=new LinkedHashMap<>();
        check(RouteBook.write(routes,"morning routine",null,"Open settings; Open calculator")==RouteBook.WriteResult.SAVED,"valid learned route");
        for(RequestRouter.CloudState cloud:RequestRouter.CloudState.values()){
            RequestRouter.Decision typed=RequestRouter.plan("morning routine",false,routes,routes,cloud);
            check(typed.route==RequestRouter.Route.ROUTINE_REVIEW&&typed.steps.size()==2&&!typed.directAction,"learned route always review");
            check(!ActionApproval.canRemember(typed.steps.get(0),false,true),"no durable routine approval");
            RequestRouter.Decision external=RequestRouter.plan("morning routine",true,routes,routes,cloud);
            check(external.command==null&&external.steps.isEmpty()&&!external.directAction&&external.localSkill==null,"shared routine name never runnable");
            check(RequestRouter.plan("open settings",true,routes,routes,cloud).command==null,"shared direct command never runnable");
            check(RequestRouter.plan("cancel",true,routes,routes,cloud).route!=RequestRouter.Route.CANCEL,"shared stop text cannot interrupt active local run");
            check(RequestRouter.plan("cancel",false,routes,routes,cloud).route==RequestRouter.Route.CANCEL,"typed stop route");
        }
        List<Command> steps=RouteBook.learned("morning routine",routes);
        WorkflowSession.Checkpoint review=WorkflowSession.Checkpoint.awaitingReview(RUN,ROUTE,1,1);
        check(WorkflowSession.Checkpoint.validReplacement(null,review),"fresh marker");
        String wire=review.encode();
        WorkflowSession reopened=fresh(wire,steps);
        Command approved=reopened.next();
        check(approved!=null&&!reopened.awaiting()&&!reopened.confirmResult(true),"review marker cannot invent result");
        check(!reopened.markUncertain(Command.parse("Open settings")),"equal-looking stale command identity rejected");
        WorkflowSession.Checkpoint unknown=review.outcomeUnknown();
        check(WorkflowSession.Checkpoint.validReplacement(review,unknown)&&reopened.markUncertain(approved),"persist unknown before local handoff");
        check(reopened.next()==null&&!reopened.markUncertain(approved)&&!reopened.recordHandoff(approved,DeviceHandoff.Outcome.OPENED),"same step cannot launch twice");
        WorkflowSession crash=fresh(unknown.encode(),RouteBook.learned("morning routine",routes));
        check(crash.awaiting()&&crash.next()==null&&!crash.complete(),"restart after handoff remains result-only");
        check(!crash.recordHandoff(approved,DeviceHandoff.Outcome.OPENED),"old-instance step cannot post again");
        check(restore(unknown.encode(),2)==null&&restore(unknown.encode()+"|extra",1)==null,"stale revision and corrupt marker rejected");
        WorkflowSession.Checkpoint next=unknown.afterConfirmedResult(2);
        check(WorkflowSession.Checkpoint.validReplacement(unknown,next)&&crash.confirmResult(true),"explicit observed outcome advances only one step");
        check(crash.ordinal()==2&&!crash.awaiting()&&!crash.confirmResult(true)&&crash.next().kind==Command.Kind.CALCULATOR,"second review separate from previous confirmation");
        WorkflowSession reopenedNext=fresh(next.encode(),RouteBook.learned("morning routine",routes));
        check(reopenedNext.ordinal()==2&&!reopenedNext.awaiting()&&reopenedNext.next().kind==Command.Kind.CALCULATOR,"reopen second review without replaying first");
        reopenedNext.cancel();
        check(reopenedNext.done()&&!reopenedNext.complete()&&reopenedNext.next()==null&&!reopenedNext.markUncertain(approved)&&!reopenedNext.confirmResult(true),"cancel disables late approval and result");
        check(WorkflowSession.Checkpoint.validReplacement(next,null)&&restore(null,1)==null,"cleared marker has no restore");
    }
    private static void reminderRestart(){
        Map<UUID,Long> routes=Collections.singletonMap(ROUTE,1L);
        RoutineReminderLedger empty=RoutineReminderLedger.empty();
        RoutineReminderBook.Plan plan=RoutineReminderBook.schedule(empty.records,ROUTE,1,REMINDER,GEN,DUE,NOW,true);
        check(RoutineReminderLedger.preparePlan(empty.encode(),empty.encode(),routes,plan,NOW,false,true)==null,"revoked permission prevents arm");
        check(RoutineReminderLedger.preparePlan(empty.encode(),empty.encode(),routes,plan,NOW,true,false)==null,"no explicit schedule confirmation");
        RoutineReminderLedger armed=apply(empty,routes,plan,NOW,true);
        RoutineReminder event=armed.records.get(0);
        check(event.claim(REMINDER,GEN,ROUTE,1,DUE-1,true)==event,"premature delivery inert");
        check(event.claim(REMINDER,NEXT,ROUTE,1,DUE,true)==event,"forged generation inert");
        RoutineReminder claim=event.claim(REMINDER,GEN,ROUTE,1,DUE,true);
        RoutineReminderLedger.Change reservation=RoutineReminderLedger.prepareDelivery(armed.encode(),armed.encode(),routes,event,claim);
        check(reservation!=null&&claim.canPost(GEN,ROUTE,1,DUE,true),"live claim is provisional until adapter commits reserve");
        check(!claim.canPost(GEN,ROUTE,1,DUE,false)&&!claim.canPost(GEN,ROUTE,2,DUE,true),"permission and route checked again before post");
        RoutineReminderLedger lost=roundTrip(reservation.commit(armed.encode(),routes));
        RoutineReminder uncertain=lost.records.get(0);
        check(uncertain.state==RoutineReminder.State.CLAIMED&&!uncertain.canPost(GEN,ROUTE,1,DUE,true),"process loss strips live notification permit");
        check(uncertain.claim(REMINDER,GEN,ROUTE,1,DUE,true)==uncertain&&uncertain.recordPost(GEN,true)==uncertain,"restored duplicate callback cannot post");
        check(reservation.commit(lost.encode(),routes)==null,"repeat transaction rejected");
        RoutineReminderBook.Plan cancel=RoutineReminderBook.cancel(lost.records,ROUTE,1,REMINDER,GEN);
        RoutineReminderLedger cancelled=apply(lost,routes,cancel,DUE,false);
        RoutineReminder cancelledRecord=cancelled.records.get(0);
        check(cancelledRecord.state==RoutineReminder.State.CANCELLED&&cancelledRecord.claim(REMINDER,GEN,ROUTE,1,DUE,true)==cancelledRecord,"late cancellation callback inert");
        check(RoutineReminderLedger.prepareDelivery(armed.encode(),cancelled.encode(),routes,event,claim)==null,"stale prior claim cannot mutate cancel");
        RoutineReminderBook.Plan replacement=RoutineReminderBook.schedule(cancelled.records,ROUTE,1,REMINDER,NEXT,DUE+RoutineReminder.WINDOW_MS,DUE,true);
        RoutineReminderLedger renewed=apply(cancelled,routes,replacement,DUE,true);
        RoutineReminder newEvent=renewed.records.get(0);
        check(newEvent.generation.equals(NEXT)&&newEvent.claim(REMINDER,GEN,ROUTE,1,newEvent.dueMs,true)==newEvent,"new schedule cannot revive old callback");
        check(RoutineReminderLedger.restore(renewed.encode(),Collections.singletonMap(ROUTE,2L))==null,"edited route rejects old persisted alarm identity");
    }
    private static void captureBoundary(){
        SpeechSession speech=new SpeechSession();long first=speech.begin();
        check(speech.current(first),"capture token current");
        long reserved=speech.reserveFollowup(first);
        check(speech.pending(reserved)&&!speech.current(first)&&speech.reserveFollowup(first)==-1,"duplicate wake callback cannot start second capture");
        speech.invalidate();
        check(!speech.pending(reserved)&&speech.idle(),"stop invalidates delayed followup");
        long second=speech.begin();
        check(speech.current(second)&&!speech.current(first),"new capture cannot accept old final");
        speech.invalidate();check(!speech.current(second),"final handling invalidates generation before draft update");
        check(!SpeechSession.ready(true,true,true,true,true)&&!SpeechSession.ready(false,true,true,true,false),"shared draft and locked background block capture");
    }
    public static void main(String[] args){
        reviewAndRecovery();reminderRestart();captureBoundary();
        System.out.println("RoutineRestartCompositionTest: "+checks+" checks passed");
    }
}
