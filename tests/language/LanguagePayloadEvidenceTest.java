package com.phonei.app;

/** Authored text only; no provider, installed pack, device or private user input. */
public final class LanguagePayloadEvidenceTest {
    static int checks;
    static int failures;
    static void check(boolean b,String message){checks++;if(!b){failures++;System.err.println("FAIL "+message);}}
    static void language(String text,String preference,String expected){String actual=LanguageEngine.detect(text,preference);check(expected.equals(actual),"language expected="+expected+" actual="+actual+" text="+text);}
    static void command(String text,Command.Kind expected,String arg){Command c=Command.parse(text);check(c.kind==expected&&c.arg.equals(arg),"unchanged parser "+text);}
    public static void main(String[] args){
        // Local payloads use only explicit command language, never payload words.
        language("Search for नमस्ते","Auto","English");
        language("search for مجھے بتائیں","Auto","English");
        language("search for বাংলা ভাষা","Auto","English");
        language("search for mujhe kal batao","Auto","English");
        language("directions to मुझे बताएं","Auto","English");
        language("Map বাংলা ভাষা","Auto","English");
        language("सर्च hello world","Auto","Hindi");
        language("नक्शा central park","Auto","Hindi");
        language("Google हिंदी","Auto","Auto");
        language("Google हिंदी","ar","ar");
        language("Search for नमस्ते","fr","fr");
        language("नक्शा central park","ur","ur");
        language("search for नमस्ते; camera kholo","Auto","Auto");
        language("open camera; open calculator","Auto","Auto");
        language("calculator kholo; सेटिंग्स खोलो","Auto","Auto");
        language("open camera; open calculator","Hindi","Hindi");
        language("busca gatos; ouvre la calculatrice","Auto","Auto");
        language("busca gatos; ouvre la calculatrice","fr","fr");
        language("ابحث عن قطط; open camera","Auto","Auto");
        language("search for cats\u202Eabc","Auto","Auto");
        language("busca gato\u202Eabc","Auto","Auto");
        language("SMS 5550100: मुझे बताएं","Auto","Auto");
        language("SMS 5550100: मुझे बताएं","fr","fr");
        language("password नमस्ते","Auto","Auto");
        language("फोन 5550100","Auto","Auto");
        language("read https://example.invalid/example","Auto","English");
        language("open https://example.invalid/example","Hindi","Hindi");
        // Global exact language precedence and shared ambiguity remain unchanged.
        language("busca नमस्ते","Auto","es");
        language("ابحث عن नमस्ते","Auto","ar");
        language("नमस्ते दुनिया","Auto","Hindi");
        language("mujhe weather batao","English","Hinglish");
        language("calculator kholo","Auto","Hinglish");
        language("calculator kholo","English","English");
        language("मराठी भाषा आहे","Hindi","mr");
        language("مرحبا","ar-SA","ar");
        language("مجھے بتائیں","ar","ur");
        language("temporizador de 5 minutos","Auto","Auto");
        language("temporizador de 5 minutos","pt-PT","pt");
        language("What does こんにちは mean?","Auto","English");
        command("Search for नमस्ते",Command.Kind.SEARCH,"नमस्ते");
        command("Map বাংলা ভাষা",Command.Kind.MAP,"বাংলা ভাষা");
        command("सर्च hello world",Command.Kind.SEARCH,"hello world");
        command("busca नमस्ते",Command.Kind.SEARCH,"नमस्ते");
        command("ابحث عن नमस्ते",Command.Kind.SEARCH,"नमस्ते");
        command("busca gatos; ouvre la calculatrice",Command.Kind.UNKNOWN,"");
        command("search for नमस्ते; camera kholo",Command.Kind.UNKNOWN,"");
        command("read https://example.invalid/example",Command.Kind.READ_URL,"https://example.invalid/example");
        // Preference votes still contain whitelisted labels only; neutral and
        // rejected/private requests do not enter the synthetic local profile.
        String votes="";
        for(String text:new String[]{"Search for नमस्ते","Search for मुझे बताएं","Map বাংলা ভাষা"})
            votes=PreferenceProfile.add(votes,LanguageEngine.detect(text,"Auto"),PreferenceProfile.LANGUAGES);
        check(PreferenceProfile.winner(votes,PreferenceProfile.LANGUAGES).equals("English"),"prefix-only preference vote");
        String neutral="";
        for(String text:new String[]{"Google हिंदी","busca gatos; ouvre la calculatrice","SMS 5550100: मुझे बताएं","password नमस्ते"})
            neutral=PreferenceProfile.add(neutral,LanguageEngine.detect(text,"Auto"),PreferenceProfile.LANGUAGES);
        check(neutral.isEmpty(),"no neutral/rejected/private language preference vote");
        check(UiPackPolicy.storageKey("ar","3c5670e532c57531")!=null&&!LanguageEngine.builtIn("ar"),"RTL pack selection remains separate");
        System.out.println("LANGUAGE_PAYLOAD checks="+checks+" failures="+failures);
        if(failures>0)throw new AssertionError("language payload evidence failure");
    }
}
