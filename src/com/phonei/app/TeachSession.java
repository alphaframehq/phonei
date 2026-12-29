package com.phonei.app;

import java.util.*;

/** Visible, memory-only teaching draft. No raw input, app monitoring, permissions, or execution. */
final class TeachSession {
    enum Phase { RECORDING, HANDOFF_PENDING, AWAITING_RESULT, REVIEW, DISCARDED, SAVED }
    private final List<String> confirmed=new ArrayList<>();
    private String pending;
    private Phase phase=Phase.RECORDING;
    private long version;

    Phase phase(){return phase;}
    long version(){return version;}
    int count(){return confirmed.size();}
    List<String> steps(){return Collections.unmodifiableList(new ArrayList<>(confirmed));}
    String draft(){return String.join("; ",confirmed);}
    String pending(){return pending;}

    boolean canAccept(Command command){return phase==Phase.RECORDING&&count()<5&&canonical(command)!=null;}

    /** Call only after the visible Allow once review. */
    boolean beginHandoff(Command command){
        if(!canAccept(command))return false;
        pending=canonical(command);phase=Phase.HANDOFF_PENDING;version++;return true;
    }
    boolean reportHandoff(boolean opened){
        if(phase!=Phase.HANDOFF_PENDING)return false;
        if(opened)phase=Phase.AWAITING_RESULT;
        else{pending=null;phase=Phase.RECORDING;}
        version++;return true;
    }
    boolean confirmResult(boolean worked){
        if(phase!=Phase.AWAITING_RESULT||pending==null)return false;
        if(worked)confirmed.add(pending);
        pending=null;phase=count()>=5?Phase.REVIEW:Phase.RECORDING;version++;return true;
    }
    void stop(){
        if(phase==Phase.RECORDING||phase==Phase.HANDOFF_PENDING||phase==Phase.AWAITING_RESULT){
            pending=null;phase=Phase.REVIEW;version++;
        }
    }
    boolean resume(){
        if(phase!=Phase.REVIEW||count()>=5)return false;
        phase=Phase.RECORDING;version++;return true;
    }
    void discard(){confirmed.clear();pending=null;phase=Phase.DISCARDED;version++;}
    boolean markSaved(){
        if(phase!=Phase.REVIEW||confirmed.isEmpty())return false;
        confirmed.clear();pending=null;phase=Phase.SAVED;version++;return true;
    }

    /** A fixed supported local capability, not the input string or external app contents. */
    static String canonical(Command command){
        if(command==null||!Command.reusable(command)||command.arg==null||command.body==null||!command.arg.isEmpty()||!command.body.isEmpty())return null;
        String result;
        switch(command.kind){
            case WIFI:result="Open Wi-Fi settings";break;
            case BLUETOOTH:result="Open Bluetooth settings";break;
            case SETTINGS:result="Open settings";break;
            case DISPLAY:result="Open display settings";break;
            case SOUND:result="Open sound settings";break;
            case BATTERY:result="Open battery settings";break;
            case NOTIFICATIONS:result="Open notification settings";break;
            case STORAGE:result="Open storage settings";break;
            case DATE_TIME:result="Open date and time settings";break;
            case DATA_USAGE:result="Open data usage settings";break;
            case CALCULATOR:result="Open calculator";break;
            case CAMERA:result="Open camera";break;
            case ALARM:
                if(command.value<0||command.value>=24*60)return null;
                result=String.format(Locale.ROOT,"Set an alarm for %02d:%02d",command.value/60,command.value%60);break;
            case TIMER:
                if(command.value<1||command.value>180)return null;
                result="Set a timer for "+command.value+" minutes";break;
            default:return null; // No external queries, sharing, contacts, weather or network handoffs.
        }
        Command roundTrip=Command.parse(result);
        return roundTrip.kind==command.kind&&roundTrip.value==command.value?result:null;
    }

    /** User may edit the final draft, but only into bounded canonical local commands. */
    static String reviewedDraft(String input){
        if(input==null||!Command.safeCloudCandidate(input))return null;
        List<Command> commands=RouteBook.steps(input);
        if(commands.isEmpty()||commands.size()>5)return null;
        List<String> safe=new ArrayList<>();
        for(Command command:commands){
            String step=canonical(command);if(step==null)return null;safe.add(step);
        }
        return String.join("; ",safe);
    }
}
