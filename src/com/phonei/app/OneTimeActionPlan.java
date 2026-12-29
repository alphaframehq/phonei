package com.phonei.app;

import java.util.*;

/** Explicit separately entered local steps. No inference, approval, storage, or execution. */
final class OneTimeActionPlan {
    enum Issue { NONE, EMPTY, GAP, TOO_MANY, UNSAFE }
    static final class Validation {
        final Issue issue;final int field;final OneTimeActionPlan plan;
        private Validation(Issue issue,int field,OneTimeActionPlan plan){this.issue=issue;this.field=field;this.plan=plan;}
    }
    final List<String> steps;
    final List<Command> commands;

    private OneTimeActionPlan(List<String> steps,List<Command> commands){
        this.steps=Collections.unmodifiableList(new ArrayList<>(steps));
        this.commands=Collections.unmodifiableList(new ArrayList<>(commands));
    }
    String draft(){return String.join("; ",steps);}
    static Validation validate(List<String> fields){
        if(fields==null||fields.isEmpty())return invalid(Issue.EMPTY,0);
        if(fields.size()>5)return invalid(Issue.TOO_MANY,5);
        List<String> steps=new ArrayList<>();List<Command> commands=new ArrayList<>();
        boolean blank=false;
        for(int i=0;i<fields.size();i++){
            String supplied=fields.get(i);
            String raw=supplied==null?"":supplied.trim();
            if(raw.isEmpty()){blank=true;continue;}
            if(blank)return invalid(Issue.GAP,i);
            if(supplied.length()>160||supplied.indexOf(';')>=0||supplied.indexOf('\n')>=0||supplied.indexOf('\r')>=0
                    ||!Command.safeCloudCandidate(raw))return invalid(Issue.UNSAFE,i);
            String canonical=TeachSession.canonical(Command.parse(raw));
            if(canonical==null)return invalid(Issue.UNSAFE,i);
            steps.add(canonical);commands.add(Command.parse(canonical));
        }
        if(steps.isEmpty())return invalid(Issue.EMPTY,0);
        if(RouteBook.steps(String.join("; ",steps)).size()!=steps.size())return invalid(Issue.UNSAFE,0);
        return new Validation(Issue.NONE,-1,new OneTimeActionPlan(steps,commands));
    }
    private static Validation invalid(Issue issue,int field){return new Validation(issue,field,null);}
}
