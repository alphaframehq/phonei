package com.phonei.app;

public final class OfflineSkillRouterTest {
    private static int count;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);count++;}
    private static OfflineSkillRouter.Decision route(String input){return OfflineSkillRouter.route(input,false);}
    private static void reply(String input,String expected){
        OfflineSkillRouter.Decision d=route(input);
        check(d.kind==OfflineSkillRouter.Kind.ANSWER&&d.answer.equals(expected),"answer mismatch: "+input);
    }
    private static RequestRouter.Decision plan(String text,boolean shared,RequestRouter.CloudState cloud){
        return RequestRouter.plan(text,shared,java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),cloud);
    }
    private static void testSmartAutoRouting(){
        RequestRouter.CloudState[] states=RequestRouter.CloudState.values();
        for(boolean offline:new boolean[]{false,true})for(boolean url:new boolean[]{false,true})
            for(boolean token:new boolean[]{false,true})for(boolean dev:new boolean[]{false,true}){
                RequestRouter.CloudState expected=offline?RequestRouter.CloudState.OFFLINE:dev?RequestRouter.CloudState.READY_DEV:
                    !url?RequestRouter.CloudState.NEEDS_SETUP:token?RequestRouter.CloudState.READY_GATEWAY:RequestRouter.CloudState.NEEDS_CREDENTIAL;
                RequestRouter.CloudState actual=RequestRouter.cloudState(offline,url,token,dev);
                check(actual==expected&&actual.ready()==(expected==RequestRouter.CloudState.READY_GATEWAY||expected==RequestRouter.CloudState.READY_DEV),"cloud readiness truth table");
            }
        for(RequestRouter.CloudState cloud:states){
            RequestRouter.Decision math=plan("calculate 2+3*4",false,cloud);
            check(math.route==RequestRouter.Route.LOCAL_SKILL&&math.localSkill.kind==OfflineSkillRouter.Kind.ANSWER
                &&math.localSkill.answer.equals("2+3*4 = 14")&&math.command==null&&math.steps.isEmpty()&&!math.directAction
                &&math.cloudState==cloud&&!math.canAskCloudInstead(),"arithmetic local in every mode: "+cloud);
            RequestRouter.Decision conversion=plan("convert 5 km to m",false,cloud);
            check(conversion.route==RequestRouter.Route.LOCAL_SKILL&&conversion.localSkill.answer.equals("5 km = 5000 m"),"conversion local: "+cloud);
            check(plan("what works offline",false,cloud).localSkill.kind==OfflineSkillRouter.Kind.HELP,"help local: "+cloud);
            check(plan("2/0",false,cloud).localSkill.kind==OfflineSkillRouter.Kind.DIVIDE_BY_ZERO,"bounded mathematical error local: "+cloud);
            RequestRouter.Decision suggested=plan("how can I change the brightness",false,cloud);
            check(suggested.route==RequestRouter.Route.LOCAL_SKILL&&suggested.localSkill.kind==OfflineSkillRouter.Kind.SUGGESTION
                &&suggested.command.kind==Command.Kind.DISPLAY&&!suggested.directAction
                &&!ActionApproval.canRemember(suggested.command,suggested.directAction,false),"suggestion fresh review only: "+cloud);
            check(suggested.canAskCloudInstead()==cloud.ready(),"explicit cloud alternative only with a ready session");
            RequestRouter.Decision direct=plan("Open display settings",false,cloud);
            check(direct.route==RequestRouter.Route.ACTION_REVIEW&&direct.directAction&&direct.localSkill==null,"exact command priority");
            check(plan("cancel",false,cloud).route==RequestRouter.Route.CANCEL,"exact cancellation priority");
            RequestRouter.Route fallback=cloud==RequestRouter.CloudState.OFFLINE?RequestRouter.Route.OFFLINE_ONLY:
                cloud.ready()?RequestRouter.Route.CLOUD_REPLY:RequestRouter.Route.CLOUD_SETUP;
            RequestRouter.Decision unknown=plan("tell me a fictional story",false,cloud);
            check(unknown.route==fallback&&unknown.localSkill==null&&unknown.cloudState==cloud&&!unknown.directAction,"unknown requires connection or review");
            RequestRouter.Decision shared=plan("calculate 2+3*4",true,cloud);
            check(shared.route==(cloud.ready()?RequestRouter.Route.CLOUD_ANALYSIS:fallback)&&shared.localSkill==null&&!shared.canAskCloudInstead(),"shared math analysis only");
            check(plan("how can I change the brightness",true,cloud).localSkill==null,"shared suggestion never local");
            check(plan("my password is wifi",false,cloud).route==RequestRouter.Route.PRIVATE_BLOCK,"private typed text blocked");
            check(plan("my password is wifi",true,cloud).route==RequestRouter.Route.PRIVATE_BLOCK,"private shared text blocked");
            check(plan("show wifi and bluetooth settings",false,cloud).route==fallback,"ambiguous suggestion abstains");
        }
        java.util.Map<String,String> aliases=new java.util.HashMap<>();
        aliases.put("calculate 2+3*4","Open settings; Open calculator");
        RequestRouter.Decision exactAlias=RequestRouter.plan("calculate 2+3*4",false,aliases,aliases,RequestRouter.CloudState.READY_DEV);
        check(exactAlias.route==RequestRouter.Route.ROUTINE_REVIEW&&exactAlias.steps.size()==2&&exactAlias.localSkill==null&&!exactAlias.directAction,"exact routine alias precedes arithmetic");
        aliases.clear();aliases.put("calculate 2+3*5","Open settings");
        RequestRouter.Decision deterministic=RequestRouter.plan("calculate 2+3*4",false,aliases,aliases,RequestRouter.CloudState.READY_GATEWAY);
        check(deterministic.route==RequestRouter.Route.LOCAL_SKILL,"deterministic calculation above fuzzy route suggestion");
        // RouteBook normalizes keys, as the actual store does.
        aliases.clear();aliases.put(Command.normalize("how can I change the brightness"),"Open settings");
        RequestRouter.Decision learned=RequestRouter.plan("how can I change the brightness",false,aliases,aliases,RequestRouter.CloudState.READY_GATEWAY);
        check(learned.route==RequestRouter.Route.ACTION_REVIEW&&!learned.directAction&&learned.localSkill==null,"exact single alias before local suggestion");
        check(plan("tell me a story",false,null).cloudState==RequestRouter.CloudState.NEEDS_SETUP,"unknown readiness fails closed");
        RequestRouter.Decision legacy=RequestRouter.plan("calculate 2+3*4",false,java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
        check(legacy.route==RequestRouter.Route.CLOUD_REPLY&&legacy.localSkill==null,"legacy caller does not receive unsupported typed route before UI migration");
    }
    public static void main(String[] args){
        reply("calculate 2+3*4","2+3*4 = 14");
        reply("compute (2 + 3)*4","(2 + 3)*4 = 20");
        reply("2.5*3","2.5*3 = 7.5");
        reply("1/3","1/3 ≈ 0.333333333333");
        reply("10/4","10/4 = 2.5");
        reply("convert 5 km to m","5 km = 5000 m");
        reply("2.5 kg to g","2.5 kg = 2500 g");
        reply("90 min in h","90 min = 1.5 h");
        reply("98.6 f to c","98.6 f = 37 c");
        reply("0 c to f","0 c = 32 f");
        check(route("2/0").kind==OfflineSkillRouter.Kind.DIVIDE_BY_ZERO,"division by zero safe");
        for(String invalid:new String[]{"2+","(2+3","5 km to kg","999999999999*999999","((((((((2+1))))))))",
                "2**3","2/0+","1/0 plus something","show wifi; call someone","show wifi and send a message","tell me a story","write code","open camera","call 1234567890","Search for weather",
                "wifi and bluetooth settings help","don't show wifi","wifi settings without asking","wifi","screen help","my password is wifi"})
            check(route(invalid).kind==OfflineSkillRouter.Kind.NONE,"abstain: "+invalid);
        check(route("what works offline").kind==OfflineSkillRouter.Kind.HELP,"explicit capability help");
        check(route("how can I change the brightness").kind==OfflineSkillRouter.Kind.SUGGESTION
            &&route("how can I change the brightness").suggestion.kind==Command.Kind.DISPLAY,"weighted display suggestion");
        check(route("wifi kaise change kare").suggestion.kind==Command.Kind.WIFI,"bounded Hinglish suggestion");
        check(route("बैटरी सेटिंग्स कहाँ हैं").suggestion.kind==Command.Kind.BATTERY,"bounded Hindi suggestion");
        check(route("Open Wi-Fi settings").kind==OfflineSkillRouter.Kind.NONE,"exact existing command takes precedence");
        check(OfflineSkillRouter.route("how can I change the brightness",true).kind==OfflineSkillRouter.Kind.NONE
            &&OfflineSkillRouter.route("2+3",true).kind==OfflineSkillRouter.Kind.NONE,"shared input cannot use local suggestions/skills");
        check(route("show battery and display").kind==OfflineSkillRouter.Kind.NONE,"multi-target ambiguity");
        check(route("find calculator").suggestion.arg.isEmpty()&&route("find calculator").suggestion.body.isEmpty(),
            "suggestion has no free-text action payload");
        testSmartAutoRouting();
        System.out.println(count+" bounded offline skill/model and typed request-routing checks passed (no network or device actions)");
    }
}
