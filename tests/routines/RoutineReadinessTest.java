package com.phonei.app;

import java.util.*;

final class RoutineReadinessTest {
    private static int checks;
    private static void check(boolean result,String why){checks++;if(!result)throw new AssertionError(why);}
    public static void main(String[] args){
        String target="Open settings; abre los ajustes; Set a timer for 5 minutes; Open camera; Weather";
        List<Command.Kind> probed=new ArrayList<>();
        RoutineReadiness.Report report=RoutineReadiness.check("qa sample",target,"id:1",command->{
            probed.add(command.kind);
            if(command.kind==Command.Kind.SETTINGS)return RoutineReadiness.Availability.VISIBLE_HANDLER;
            if(command.kind==Command.Kind.TIMER)return RoutineReadiness.Availability.NO_VISIBLE_HANDLER;
            if(command.kind==Command.Kind.CAMERA)throw new SecurityException("synthetic");
            return null;
        });
        check(report!=null&&report.steps.size()==5,"bounded valid plan");
        check(probed.equals(Arrays.asList(Command.Kind.SETTINGS,Command.Kind.SETTINGS,Command.Kind.TIMER,Command.Kind.CAMERA,Command.Kind.WEATHER)),"ordered typed probes");
        check(report.steps.get(0).availability==RoutineReadiness.Availability.VISIBLE_HANDLER,"visible is only observation");
        check(!report.steps.get(0).repeatsEarlier&&report.steps.get(1).repeatsEarlier,"duplicate canonical action across languages");
        check(report.steps.get(2).availability==RoutineReadiness.Availability.NO_VISIBLE_HANDLER,"missing visibility is not denial");
        check(report.steps.get(2).effect==RoutineReadiness.Effect.TIMED_ACTION,"timer warning");
        check(report.steps.get(3).effect==RoutineReadiness.Effect.CAMERA&&report.steps.get(3).availability==RoutineReadiness.Availability.UNVERIFIED,"probe denial not a result");
        check(report.steps.get(4).effect==RoutineReadiness.Effect.WEB_LOOKUP&&report.steps.get(4).availability==RoutineReadiness.Availability.UNVERIFIED,"weather warning and no fabricated observation");
        check(report.stillCurrent(target,"id:1"),"exact snapshot");
        check(!report.stillCurrent(target,"id:2"),"revised snapshot invalid");
        check(!report.stillCurrent("Open settings","id:1"),"changed target invalid");
        check(!report.stillCurrent(null,null),"deleted route invalid");
        try{report.steps.clear();throw new AssertionError("mutable report");}catch(UnsupportedOperationException expected){checks++;}
        int[] invalidProbes={0};RoutineReadiness.Probe probe=command->{invalidProbes[0]++;return RoutineReadiness.Availability.VISIBLE_HANDLER;};
        check(RoutineReadiness.check("qa sample","Open settings; Call 1234567890","id:1",probe)==null,"private step rejected");
        check(RoutineReadiness.check("qa sample","Open settings; Search for x","id:1",probe)==null,"general search rejected");
        check(RoutineReadiness.check("qa sample","Open settings;","id:1",probe)==null,"empty step rejected");
        check(RoutineReadiness.check("qa sample","Open settings; Open settings; Open settings; Open settings; Open settings; Open settings","id:1",probe)==null,"six rejected");
        check(RoutineReadiness.check("Open settings","Open settings","id:1",probe)==null,"built-in alias rejected");
        check(RoutineReadiness.check("qa sample","Open settings",null,probe)==null,"no identity rejected");
        check(RoutineReadiness.check(null,"Open settings","id:1",probe)==null,"null phrase rejected");
        check(invalidProbes[0]==0,"invalid plans never probe");
        RoutineReadiness.Report timers=RoutineReadiness.check("qa timers","Set a timer for 5 minutes; Set a timer for 6 minutes; Set a timer for 5 minutes; Set an alarm for 7 AM","legacy",null);
        check(timers!=null&&timers.steps.size()==4,"valid legacy snapshot read without metadata creation");
        check(!timers.steps.get(1).repeatsEarlier&&timers.steps.get(2).repeatsEarlier,"duration-sensitive duplicate warning");
        check(timers.steps.get(3).effect==RoutineReadiness.Effect.TIMED_ACTION,"alarm warning");
        check(timers.steps.get(0).availability==RoutineReadiness.Availability.UNVERIFIED,"null probe is conservative");
        System.out.println(checks+" routine readiness checks passed");
    }
}
