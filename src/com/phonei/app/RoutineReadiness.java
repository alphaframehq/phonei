package com.phonei.app;

import java.util.*;

/** Read-only plan inspection. An observation is never a permit, handoff or successful result. */
final class RoutineReadiness {
    enum Availability { VISIBLE_HANDLER, NO_VISIBLE_HANDLER, UNVERIFIED }
    enum Effect { DEVICE_SCREEN, TIMED_ACTION, CAMERA, WEB_LOOKUP }
    interface Probe { Availability inspect(Command command); }
    static final class Step {
        final Command command;
        final Availability availability;
        final Effect effect;
        final boolean repeatsEarlier;
        Step(Command command,Availability availability,Effect effect,boolean repeatsEarlier){
            this.command=command;this.availability=availability;this.effect=effect;this.repeatsEarlier=repeatsEarlier;
        }
    }
    static final class Report {
        final String name;
        final List<Step> steps;
        private final String target,revision;
        Report(String name,String target,String revision,List<Step> steps){
            this.name=name;this.target=target;this.revision=revision;
            this.steps=Collections.unmodifiableList(new ArrayList<>(steps));
        }
        boolean stillCurrent(String currentTarget,String currentRevision){
            return target.equals(currentTarget)&&revision.equals(currentRevision);
        }
    }
    static Report check(String name,String target,String revision,Probe probe){
        if(name==null||target==null||revision==null||revision.isEmpty()||!RouteBook.validAlias(name,target))return null;
        List<Command> commands=RouteBook.steps(target);
        // A future expansion of RouteBook must not silently widen this probe.
        for(Command command:commands)if(effect(command)==null)return null;
        List<Step> steps=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(Command command:commands){
            Availability status=Availability.UNVERIFIED;
            try{Availability current=probe==null?null:probe.inspect(command);if(current!=null)status=current;}
            catch(RuntimeException unavailable){/* Package visibility or OS failure; never assume ready. */}
            String identity=command.kind.name()+":"+command.value;
            steps.add(new Step(command,status,effect(command),!seen.add(identity)));
        }
        return new Report(name,target,revision,steps);
    }
    private static Effect effect(Command command){
        switch(command.kind){
            case ALARM:case TIMER:return Effect.TIMED_ACTION;
            case CAMERA:return Effect.CAMERA;
            case WEATHER:return Effect.WEB_LOOKUP;
            case WIFI:case BLUETOOTH:case CALCULATOR:case SETTINGS:case DISPLAY:case SOUND:
            case BATTERY:case NOTIFICATIONS:case STORAGE:case DATE_TIME:case DATA_USAGE:return Effect.DEVICE_SCREEN;
            default:return null;
        }
    }
    private RoutineReadiness(){}
}
