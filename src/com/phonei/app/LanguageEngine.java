package com.phonei.app;

import java.util.*;
/** Device-only language preference, script detection, and locale mapping. No network. */
final class LanguageEngine {
    static final String[] CODES={"Auto","English","Hindi","Hinglish","bn","mr","gu","ta","te","kn","ml","pa","ur","or","as","es","fr","de","pt","ar","id","ja"};
    static final String[] NAMES={"Auto","English","हिन्दी · Hindi","Hinglish","বাংলা · Bengali","मराठी · Marathi","ગુજરાતી · Gujarati","தமிழ் · Tamil","తెలుగు · Telugu","ಕನ್ನಡ · Kannada","മലയാളം · Malayalam","ਪੰਜਾਬੀ · Punjabi","اردو · Urdu","ଓଡ଼ିଆ · Odia","অসমীয়া · Assamese","Español","Français","Deutsch","Português","العربية","Bahasa Indonesia","日本語"};
    static final Set<String> ROMAN_HINDI=new HashSet<>(Arrays.asList("karo","kholo","lagao","baje","chahiye","kaise","kya","mera","meri","mujhe","hai","hain","batao","dikhao","krna","krdo","karna","aaj","kal","abhi","samay","subah","shaam","ruko","liye","mein","nahi","sakta"));
    static String canonical(String value){
        if(value==null)return "Auto";
        for(String c:CODES)if(c.equalsIgnoreCase(value))return c;
        if(value.equalsIgnoreCase("en"))return "English";
        if(value.equalsIgnoreCase("hi"))return "Hindi";
        return "Auto";
    }
    static boolean builtIn(String code){return code.equals("English")||code.equals("Hindi")||code.equals("Hinglish");}
    static String name(String code){int n=Arrays.asList(CODES).indexOf(canonical(code));return NAMES[n];}
    static String detect(String raw,String fallback){
        if(raw==null||raw.trim().isEmpty())return canonical(fallback);
        String sample = raw.trim();
        String commandText = sample.replaceFirst("(?i)^(?:hey phonei|हे फोनी)[, ]+","");
        GlobalCommands.Match command = GlobalCommands.match(Command.normalize(sample), commandText);
        if (command != null && !command.language.equals("Auto")) return command.language;
        String[] codes={"Hindi","bn","gu","ta","te","kn","ml","pa","ur","or"};
        int[] counts=new int[codes.length];int latin=0;
        for(int i=0;i<raw.length();i++){
            char c=raw.charAt(i);
            if(!Character.isLetter(c))continue;
            if(c>=0x0900&&c<=0x097f)counts[0]++;
            else if(c>=0x0980&&c<=0x09ff)counts[1]++;
            else if(c>=0x0a80&&c<=0x0aff)counts[2]++;
            else if(c>=0x0b80&&c<=0x0bff)counts[3]++;
            else if(c>=0x0c00&&c<=0x0c7f)counts[4]++;
            else if(c>=0x0c80&&c<=0x0cff)counts[5]++;
            else if(c>=0x0d00&&c<=0x0d7f)counts[6]++;
            else if(c>=0x0a00&&c<=0x0a7f)counts[7]++;
            else if(c>=0x0600&&c<=0x06ff)counts[8]++;
            else if(c>=0x0b00&&c<=0x0b7f)counts[9]++;
            else if(c<128)latin++;
        }
        int top=-1;for(int j=0;j<counts.length;j++)if(counts[j]>0&&(top<0||counts[j]>counts[top]))top=j;
        if(top>=0&&counts[top]>=2){
            if(top==0&&(raw.matches("(?s).*(मराठी|आहे|आणि|करा|उघडा|मला|तुम्ही|वाजता).*")||"mr".equals(fallback)))return "mr";
            if(top==1&&(raw.matches("(?s).*[ৰৱ].*")||"as".equals(fallback)))return "as";
            // Arabic script is shared: do not infer Urdu unless preference or common Urdu words establish it.
            if(top==8&&!("ur".equals(fallback)||raw.matches("(?s).*(ہے|ہیں|کریں|کھولیں|مجھے).*")))return "Auto";
            return codes[top];
        }
        int hints=0,english=0;
        Set<String> englishWords=new HashSet<>(Arrays.asList("the","a","an","is","are","can","could","please","open","set","show","what","how","why","for","you","my","me","with","tell","and","weather","timer","alarm","search","explain","help","read","would","this","that","where"));
        for(String w:raw.toLowerCase(Locale.ROOT).split("[^a-z]+")){
            if(ROMAN_HINDI.contains(w))hints++;
            if(englishWords.contains(w))english++;
        }
        if(hints>=2||hints==1&&"Hinglish".equals(fallback))return "Hinglish";
        if(latin>=4&&hints==0&&english>=1)return "English";
        return canonical(fallback);
    }
    static String device(){String c=canonical(Locale.getDefault().getLanguage());return c.equals("Auto")?"English":c;}
    static Locale locale(String code){
        switch(canonical(code)){
            case "Hindi":case "Hinglish":return Locale.forLanguageTag("hi-IN");
            case "English":case "Auto":return Locale.forLanguageTag("en-IN");
            case "es": return Locale.forLanguageTag("es-ES");
            case "fr": return Locale.forLanguageTag("fr-FR");
            case "de": return Locale.forLanguageTag("de-DE");
            case "pt": return Locale.forLanguageTag("pt-BR");
            case "ar": return Locale.forLanguageTag("ar-SA");
            case "id": return Locale.forLanguageTag("id-ID");
            case "ja": return Locale.forLanguageTag("ja-JP");
            default:return Locale.forLanguageTag(code+"-IN");
        }
    }
    static String speechTag(String code){return locale(code).toLanguageTag();}
}
