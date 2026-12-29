package com.phonei.app;

public final class OfflineSkillRouterTest {
    private static int count;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);count++;}
    private static OfflineSkillRouter.Decision route(String input){return OfflineSkillRouter.route(input,false);}
    private static void reply(String input,String expected){
        OfflineSkillRouter.Decision d=route(input);
        check(d.kind==OfflineSkillRouter.Kind.ANSWER&&d.answer.equals(expected),"answer mismatch: "+input);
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
        System.out.println(count+" bounded offline skill/model checks passed (no network or device actions)");
    }
}
