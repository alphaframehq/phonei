package com.phonei.app;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Device-only language preference, script detection, and locale mapping. No network. */
final class LanguageEngine {
    static final String[] CODES={"Auto","English","Hindi","Hinglish","bn","mr","gu","ta","te","kn","ml","pa","ur","or","as","es","fr","de","pt","ar","id","ja"};
    static final String[] NAMES={"Auto","English","हिन्दी · Hindi","Hinglish","বাংলা · Bengali","मराठी · Marathi","ગુજરાતી · Gujarati","தமிழ் · Tamil","తెలుగు · Telugu","ಕನ್ನಡ · Kannada","മലയാളം · Malayalam","ਪੰਜਾਬੀ · Punjabi","اردو · Urdu","ଓଡ଼ିଆ · Odia","অসমীয়া · Assamese","Español","Français","Deutsch","Português","العربية","Bahasa Indonesia","日本語"};
    static final Set<String> ROMAN_HINDI=new HashSet<>(Arrays.asList("karo","kholo","lagao","baje","chahiye","kaise","kya","mera","meri","mujhe","hai","hain","batao","dikhao","krna","krdo","karna","aaj","kal","abhi","samay","subah","shaam","ruko","liye","mein","nahi","sakta"));
    private static final Set<String> ENGLISH_WORDS=new HashSet<>(Arrays.asList(
        "the","a","an","is","are","can","could","please","open","set","show","what","how","why",
        "for","you","my","me","with","tell","and","weather","timer","alarm","search","explain","help",
        "read","would","this","that","where"));
    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{M}]+");
    private static final Pattern CLAUSE_BOUNDARY=Pattern.compile("[;；؛、。\\r\\n\\u0085\\u2028\\u2029]+");
    static String canonical(String value){
        if(value==null)return "Auto";
        String candidate=value.trim();
        if(candidate.length()>128)return "Auto";
        if(candidate.indexOf('-')>=0){
            try{
                candidate=new Locale.Builder().setLanguageTag(candidate).build().getLanguage();
            }catch(IllformedLocaleException e){return "Auto";}
        }
        if(candidate.equalsIgnoreCase("en"))return "English";
        if(candidate.equalsIgnoreCase("hi"))return "Hindi";
        if(candidate.equalsIgnoreCase("in"))return "id"; // Legacy JDK alias for Indonesian.
        for(String c:CODES)if(c.equalsIgnoreCase(candidate))return c;
        return "Auto";
    }
    static boolean builtIn(String code){return code.equals("English")||code.equals("Hindi")||code.equals("Hinglish");}
    static String name(String code){int n=Arrays.asList(CODES).indexOf(canonical(code));return NAMES[n];}
    static String detect(String raw,String fallback){
        String preferred=canonical(fallback);
        // This is presentation/preference evidence, not command authorization.
        // Private or review-unsafe text must not switch even the transient language.
        if(raw==null||!Command.safeCloudCandidate(raw))return preferred;
        String sample=Command.commandText(raw);
        if(sample.isEmpty()||compoundCommands(sample))return preferred;
        String normalized=Command.normalizeText(sample);
        GlobalCommands.Match command=GlobalCommands.match(normalized, sample);
        if(command!=null){
            Command admitted=Command.parse(raw);
            // A module alone can match the first prefix of a rejected compound.
            // Only the actual reviewed parser's exact matching command is evidence.
            return sameCommand(admitted,command.command)?command.languageFor(preferred):preferred;
        }
        String payloadLanguage=payloadPrefixLanguage(normalized);
        if(payloadLanguage!=null){
            Command admitted=Command.parse(raw);
            switch(admitted.kind){
                case SEARCH:case MAP:case URL:case READ_URL:
                    return "Auto".equals(preferred)?payloadLanguage:preferred;
                default:return preferred; // Do not infer from a rejected payload.
            }
        }
        String localEvidence=LocalLexicon.languageFor(normalized,preferred);
        // Exact lexicon evidence may guide the language only if the original request
        // is a recognized command, not if normalization concealed an invalid input.
        if(localEvidence!=null&&Command.parse(raw).kind!=Command.Kind.UNKNOWN)return localEvidence;

        String[] codes={"Hindi","bn","gu","ta","te","kn","ml","pa","ur","or","ja"};
        int[] counts=new int[codes.length];int latin=0,kana=0,han=0;
        for(int i=0;i<sample.length();){
            int cp=sample.codePointAt(i);i+=Character.charCount(cp);
            if(!Character.isLetter(cp))continue;
            switch(Character.UnicodeScript.of(cp)){
                case DEVANAGARI:counts[0]++;break;
                case BENGALI:counts[1]++;break;
                case GUJARATI:counts[2]++;break;
                case TAMIL:counts[3]++;break;
                case TELUGU:counts[4]++;break;
                case KANNADA:counts[5]++;break;
                case MALAYALAM:counts[6]++;break;
                case GURMUKHI:counts[7]++;break;
                case ARABIC:counts[8]++;break;
                case ORIYA:counts[9]++;break;
                case HIRAGANA:case KATAKANA:kana++;break;
                case HAN:han++;break;
                case LATIN:latin++;break;
                default:break;
            }
        }
        // Han by itself is shared; even mixed text needs real kana evidence.
        if(kana>0&&kana+han>=2&&kana+han>=latin)counts[10]=kana+han;
        int top=-1,highest=0,second=0;
        for(int n=0;n<counts.length;n++){
            if(counts[n]>highest){second=highest;highest=counts[n];top=n;}
            else if(counts[n]>second)second=counts[n];
        }
        if(highest>=2){
            if(highest==second)return "Auto";
            if(top==0&&(sample.matches("(?s).*(मराठी|आहे|आणि|करा|उघडा|मला|तुम्ही|वाजता).*")||"mr".equals(preferred)))return "mr";
            if(top==1&&(sample.matches("(?s).*[ৰৱ].*")||"as".equals(preferred)))return "as";
            // Arabic script alone cannot pick Arabic vs Urdu (or an unsupported language).
            if(top==8){
                if(sample.matches("(?s).*(ہے|ہیں|کریں|کھولیں|مجھے).*"))return "ur";
                return "ar".equals(preferred)||"ur".equals(preferred)?preferred:"Auto";
            }
            return codes[top];
        }
        int hints=0,english=0;
        Matcher words=WORD.matcher(sample.toLowerCase(Locale.ROOT));
        while(words.find()){
            String word=words.group();
            if(ROMAN_HINDI.contains(word))hints++;
            if(ENGLISH_WORDS.contains(word))english++;
        }
        if(hints>=2||hints==1&&"Hinglish".equals(preferred))return "Hinglish";
        // A single Hindi imperative is sufficient evidence only for an already
        // recognized, reusable local command. It cannot change command routing,
        // inspect query/message arguments, or replace a supplied language fallback.
        if(hints==1&&"Auto".equals(preferred)&&knownHinglishCommand(raw,sample))return "Hinglish";
        if(latin>=4&&hints==0&&english>=1)return "English";
        return preferred;
    }
    private static boolean sameCommand(Command a,Command b){
        return a.kind!=Command.Kind.UNKNOWN&&a.kind==b.kind&&a.value==b.value
                &&a.arg.equals(b.arg)&&a.body.equals(b.body);
    }
    /** Local payload language is fixed by the reviewed prefix, not the query,
     * place name, link, or message text. "Google" is a neutral brand. */
    private static String payloadPrefixLanguage(String normalized){
        int split=normalized.indexOf(' ');
        String first=split<0?normalized:normalized.substring(0,split);
        switch(first){
            case "search":case "map":case "maps":return "English";
            case "सर्च":case "नक्शा":return "Hindi";
            case "google":return "Auto";
            case "directions":return normalized.startsWith("directions to ")?"English":null;
            case "open":case "read":return split>=0&&normalized.substring(split+1).startsWith("https://")?"English":null;
            default:return null;
        }
    }
    /** Abstain on multiple complete commands separated by explicit clause
     * boundaries, even when the original is not a payload command. The normal
     * parser itself stays unchanged. Bound inspection to its input limit. */
    private static boolean compoundCommands(String sample){
        if(sample.length()>2000||!CLAUSE_BOUNDARY.matcher(sample).find())return false;
        int count=0;
        for(String clause:CLAUSE_BOUNDARY.split(sample))
            if(Command.parse(clause).kind!=Command.Kind.UNKNOWN&&++count>=2)return true;
        return false;
    }
    private static boolean knownHinglishCommand(String raw,String sample){
        String normalized=Command.normalizeText(sample);
        int space=normalized.lastIndexOf(' ');
        if(space<=0)return false;
        String verb=normalized.substring(space+1);
        if(!verb.equals("kholo")&&!verb.equals("lagao")&&!verb.equals("karo"))return false;
        return Command.reusable(Command.parse(raw));
    }
    static String device(){String c=canonical(Locale.getDefault().toLanguageTag());return c.equals("Auto")?"English":c;}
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
            default:return Locale.forLanguageTag(canonical(code)+"-IN");
        }
    }
    static String speechTag(String code){return locale(code).toLanguageTag();}
}
