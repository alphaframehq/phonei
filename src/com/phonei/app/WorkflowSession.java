package com.phonei.app;
import java.util.*;
/** A session is intentionally memory-only. Device handoff is never evidence of success. */
final class WorkflowSession {
    final List<Command> steps;
    final String title;
    private int index=0;
    private boolean waiting=false,cancelled=false;
    WorkflowSession(String name,List<Command> commands){
        if(commands.size()<2||commands.size()>5)throw new IllegalArgumentException("Invalid routine");
        for(Command c:commands)if(!Command.reusable(c))throw new IllegalArgumentException("Unsafe routine action");
        title=name;steps=new ArrayList<>(commands);
    }
    Command next(){return done()||waiting?null:steps.get(index);}
    int ordinal(){return index+1;}
    int count(){return steps.size();}
    boolean awaiting(){return !done()&&waiting;}
    boolean done(){return cancelled||index>=steps.size();}
    boolean complete(){return !cancelled&&index>=steps.size();}
    boolean recordHandoff(Command reviewedStep, DeviceHandoff.Outcome outcome) {
        if (reviewedStep == null || next() != reviewedStep || outcome != DeviceHandoff.Outcome.OPENED) return false;
        waiting = true;
        return true;
    }
    boolean confirmResult(boolean ok){
        if(!awaiting())return false;
        if(!ok){cancel();return false;}
        waiting=false;index++;return true;
    }
    void cancel(){cancelled=true;waiting=false;}
}
