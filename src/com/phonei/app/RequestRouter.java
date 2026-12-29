package com.phonei.app;

import java.util.*;

/** Deterministic request planning. No Android APIs, provider calls, or side effects.
 * External content can reach only text-analysis outcomes, never actions or learned routes.
 */
final class RequestRouter {
    enum Route { CANCEL, ACTION_REVIEW, ROUTINE_REVIEW, SUGGESTION_REVIEW, PRIVATE_BLOCK,
        OFFLINE_ONLY, CLOUD_SETUP, CLOUD_REPLY, CLOUD_ANALYSIS }
    static final class Decision {
        final Route route;
        final Command command;
        final List<Command> steps;
        final String alias;
        final boolean directAction;
        private Decision(Route route,Command command,List<Command> steps,String alias){
            this(route,command,steps,alias,false);
        }
        private Decision(Route route, Command command, List<Command> steps, String alias, boolean directAction) {
            this.route = route;
            this.command = command;
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
            this.alias = alias;
            this.directAction = directAction;
        }
    }
    private static Decision simple(Route r){return new Decision(r,null,Collections.emptyList(),"");}
    static Decision plan(String raw,boolean external,Map<String,String> routes,Map<String,String> suggestions,
                         boolean offline,boolean configured){
        if(!external){
            Command c=Command.parse(raw);
            if(c.kind==Command.Kind.CANCEL)return simple(Route.CANCEL);
            if(c.kind!=Command.Kind.UNKNOWN)return new Decision(Route.ACTION_REVIEW,c,Collections.emptyList(),"",true);
            List<Command> learned=RouteBook.learned(raw,routes);
            if(learned.size()==1)return new Decision(Route.ACTION_REVIEW,learned.get(0),Collections.emptyList(),"");
            if(learned.size()>1)return new Decision(Route.ROUTINE_REVIEW,null,learned,Command.normalize(raw));
            if(Command.safeCloudCandidate(raw)){
                String match=RouteBook.suggest(raw,suggestions);
                if(match!=null)return new Decision(Route.SUGGESTION_REVIEW,null,Collections.emptyList(),match);
            }
        }
        if(!Command.safeCloudCandidate(raw))return simple(Route.PRIVATE_BLOCK);
        if(offline)return simple(Route.OFFLINE_ONLY);
        if(!configured)return simple(Route.CLOUD_SETUP);
        return simple(external?Route.CLOUD_ANALYSIS:Route.CLOUD_REPLY);
    }
    private RequestRouter(){}
}
