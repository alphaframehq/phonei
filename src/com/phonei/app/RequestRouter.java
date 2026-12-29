package com.phonei.app;

import java.util.*;

/** Deterministic request planning. No Android APIs, provider calls, credentials or side effects.
 * External content can reach only text-analysis outcomes, never actions, learned routes or skills.
 */
final class RequestRouter {
    enum Route { CANCEL, ACTION_REVIEW, ROUTINE_REVIEW, SUGGESTION_REVIEW, PRIVATE_BLOCK,
        LOCAL_SKILL, OFFLINE_ONLY, CLOUD_SETUP, CLOUD_REPLY, CLOUD_ANALYSIS }
    /** Readiness for a separate user-reviewed send, not a claim of live authentication. */
    enum CloudState {
        OFFLINE, NEEDS_SETUP, NEEDS_CREDENTIAL, READY_GATEWAY, READY_DEV;
        boolean ready(){return this==READY_GATEWAY||this==READY_DEV;}
    }
    /** The caller supplies only booleans derived from current mode and in-memory session validity.
     * A URL by itself is not a gateway session, and a token without its valid origin is not ready.
     * Offline always wins. There is no network check or automatic fallback between providers.
     */
    static CloudState cloudState(boolean offline,boolean validGatewayOrigin,boolean gatewayTokenPresent,boolean devSessionReady){
        if(offline)return CloudState.OFFLINE;
        if(devSessionReady)return CloudState.READY_DEV;
        if(!validGatewayOrigin)return CloudState.NEEDS_SETUP;
        return gatewayTokenPresent?CloudState.READY_GATEWAY:CloudState.NEEDS_CREDENTIAL;
    }
    static final class Decision {
        final Route route;
        final Command command;
        final List<Command> steps;
        final String alias;
        final boolean directAction;
        final CloudState cloudState;
        final OfflineSkillRouter.Decision localSkill;
        private Decision(Route route,Command command,List<Command> steps,String alias,boolean directAction,
                         CloudState cloudState,OfflineSkillRouter.Decision localSkill){
            this.route=route;this.command=command;
            this.steps=Collections.unmodifiableList(new ArrayList<>(steps));
            this.alias=alias;this.directAction=directAction;this.cloudState=cloudState;this.localSkill=localSkill;
        }
        /** Merely offers an alternative review; the user and current session must approve sending. */
        boolean canAskCloudInstead(){
            return route==Route.LOCAL_SKILL&&localSkill!=null&&localSkill.kind==OfflineSkillRouter.Kind.SUGGESTION&&cloudState.ready();
        }
    }
    private static Decision decision(Route route,Command command,List<Command> steps,String alias,boolean direct,CloudState cloud){
        return new Decision(route,command,steps,alias,direct,cloud,null);
    }
    private static Decision simple(Route route,CloudState cloud){return decision(route,null,Collections.emptyList(),"",false,cloud);}
    private static Decision local(OfflineSkillRouter.Decision skill,CloudState cloud){
        return new Decision(Route.LOCAL_SKILL,skill.suggestion,Collections.emptyList(),"",false,cloud,skill);
    }
    /** Legacy compatibility for callers that do not yet consume LOCAL_SKILL. Do not use in new UI.
     * Retain the old route set so an old switch default cannot accidentally send a local skill.
     * New callers must pass CloudState to distinguish a configured URL from a usable session.
     */
    @Deprecated
    static Decision plan(String raw,boolean external,Map<String,String> routes,Map<String,String> suggestions,
                         boolean offline,boolean configured){
        return planInternal(raw,external,routes,suggestions,
            offline?CloudState.OFFLINE:configured?CloudState.READY_GATEWAY:CloudState.NEEDS_SETUP,false);
    }
    static Decision plan(String raw,boolean external,Map<String,String> routes,Map<String,String> suggestions,CloudState cloud){
        return planInternal(raw,external,routes,suggestions,cloud==null?CloudState.NEEDS_SETUP:cloud,true);
    }
    private static Decision planInternal(String raw,boolean external,Map<String,String> routes,Map<String,String> suggestions,
                                         CloudState cloud,boolean typedSkills){
        if(!external){
            Command c=Command.parse(raw);
            if(c.kind==Command.Kind.CANCEL)return simple(Route.CANCEL,cloud);
            if(c.kind!=Command.Kind.UNKNOWN)return decision(Route.ACTION_REVIEW,c,Collections.emptyList(),"",true,cloud);
            List<Command> learned=RouteBook.learned(raw,routes);
            if(learned.size()==1)return decision(Route.ACTION_REVIEW,learned.get(0),Collections.emptyList(),"",false,cloud);
            if(learned.size()>1)return decision(Route.ROUTINE_REVIEW,null,learned,Command.normalize(raw),false,cloud);
        }
        if(!Command.safeCloudCandidate(raw))return simple(Route.PRIVATE_BLOCK,cloud);
        if(!external){
            OfflineSkillRouter.Decision skill=typedSkills?OfflineSkillRouter.route(raw,false):null;
            // A deterministic answer beats a merely similar learned phrase. Explicit exact aliases
            // above retain precedence. An inferred setting remains a separate review-only proposal.
            if(skill!=null&&skill.kind!=OfflineSkillRouter.Kind.NONE&&skill.kind!=OfflineSkillRouter.Kind.SUGGESTION)
                return local(skill,cloud);
            String match=RouteBook.suggest(raw,suggestions);
            if(match!=null)return decision(Route.SUGGESTION_REVIEW,null,Collections.emptyList(),match,false,cloud);
            if(skill!=null&&skill.kind==OfflineSkillRouter.Kind.SUGGESTION)return local(skill,cloud);
        }
        if(cloud==CloudState.OFFLINE)return simple(Route.OFFLINE_ONLY,cloud);
        if(!cloud.ready())return simple(Route.CLOUD_SETUP,cloud);
        // These are requests to show the normal send review, not permission to contact the network.
        return simple(external?Route.CLOUD_ANALYSIS:Route.CLOUD_REPLY,cloud);
    }
    private RequestRouter(){}
}
