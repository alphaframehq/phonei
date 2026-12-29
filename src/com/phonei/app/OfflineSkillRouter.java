package com.phonei.app;

import java.math.*;
import java.util.*;
import java.util.regex.*;

/** Built-in, versioned, data-only offline micro-skills and quantized intent suggestions. */
final class OfflineSkillRouter {
    static final String VERSION="offline-skills-v1";
    enum Kind { NONE, ANSWER, HELP, SUGGESTION, DIVIDE_BY_ZERO }
    static final class Decision {
        final Kind kind;final String answer;final Command suggestion;final int score;final boolean signedEvidence;
        private Decision(Kind kind,String answer,Command suggestion,int score){this(kind,answer,suggestion,score,false);}
        private Decision(Kind kind,String answer,Command suggestion,int score,boolean signedEvidence){
            this.kind=kind;this.answer=answer;this.suggestion=suggestion;this.score=score;this.signedEvidence=signedEvidence;
        }
    }
    private static final Decision NONE=new Decision(Kind.NONE,null,null,0);
    private static final Decision HELP=new Decision(Kind.HELP,null,null,0);
    private static final Decision ZERO=new Decision(Kind.DIVIDE_BY_ZERO,null,null,0);
    private static final String[] CUES={"open","show","find","change","adjust","settings","where","how","help",
        "खोलो","खोलें","दिखाओ","कहाँ","कहां","कैसे","बदलें","kholo","dikhao","kaise","kahan","kaha"};
    private static final String[] STOP={"no","not","never","don t","do not","without","except","avoid","cancel","stop","and","or","then","also","both",
        "मत","नहीं","नही","बिना","और","या","फिर","दोनों","nahi","nahin","mat","aur","disable","turn off","send","message","call","sms","dial","pay","buy","delete","erase","install",
        "download","share","upload","record","camera","alarm","timer","search","map","weather","http","https","www","link"};
    // Source-reviewed signed-byte feature weights; no arbitrary executable or remotely downloaded model.
    private static final class Feature {
        final String phrase;final byte weight;
        Feature(String phrase,int weight){this.phrase=phrase;this.weight=(byte)weight;}
    }
    private static final class Module {
        final Command.Kind target;final Feature[] features;
        Module(Command.Kind target,Feature... features){this.target=target;this.features=features;}
    }
    private static Feature f(String phrase,int weight){return new Feature(phrase,weight);}
    private static final Module[] MODULES={
        new Module(Command.Kind.WIFI,f("wifi",6),f("wi fi",6),f("wireless network",6),f("वाई फाई",6),f("वाईफाई",6)),
        new Module(Command.Kind.BLUETOOTH,f("bluetooth",6),f("ब्लूटूथ",6)),
        new Module(Command.Kind.DISPLAY,f("brightness",6),f("display",6),f("screen brightness",7),f("चमक",6),f("डिस्प्ले",6),f("screen",4)),
        new Module(Command.Kind.SOUND,f("volume",6),f("sound",6),f("आवाज",6),f("आवाज़",6)),
        new Module(Command.Kind.BATTERY,f("battery",6),f("बैटरी",6),f("power saver",6)),
        new Module(Command.Kind.STORAGE,f("storage",6),f("स्टोरेज",6),f("disk space",6)),
        new Module(Command.Kind.NOTIFICATIONS,f("notifications",6),f("notification",6),f("नोटिफिकेशन",6)),
        new Module(Command.Kind.CALCULATOR,f("calculator",6),f("कैलकुलेटर",6)),
        new Module(Command.Kind.SETTINGS,f("system preferences",6),f("system settings",6),f("phone preferences",6))
    };

    static Decision route(String raw,boolean shared){return route(raw,shared,Collections.emptyList());}
    /** Optional signed, validated data may add evidence only, never change the host's gates. */
    static Decision route(String raw,boolean shared,List<OfflinePackVerifier.Feature> signed){
        if(shared||raw==null||raw.length()>160||!Command.safeCloudCandidate(raw)
                ||Command.parse(raw).kind!=Command.Kind.UNKNOWN||raw.contains("://")||raw.indexOf(';')>=0
                ||raw.indexOf('\n')>=0||raw.indexOf('\r')>=0)return NONE;
        String normalized=Command.normalize(raw).replace('×','*').replace('÷','/').replace('−','-');
        Decision conversion=convert(normalized);if(conversion!=NONE)return conversion;
        Decision calculation=calculate(normalized);if(calculation!=NONE)return calculation;
        String words=normalized.replaceAll("[^\\p{L}\\p{M}\\p{N}]+"," ").trim().replaceAll(" +"," ");
        if(words.isEmpty()||words.split(" ").length>24)return NONE;
        if(words.equals("offline help")||words.equals("what works offline")||words.equals("what can you do offline")
                ||words.equals("local capabilities")||words.equals("offline me kya kar sakte ho")
                ||words.equals("ऑफ़लाइन क्या कर सकते हो"))return HELP;
        if(words.matches(".*\\p{N}.*"))return NONE; // Parameter-free suggestions only.
        for(String stop:STOP)if(has(words,stop))return NONE;
        int cue=0;for(String word:CUES)if(has(words,word)){cue=2;break;}
        if(cue==0)return NONE;
        if(signed==null||signed.size()>64)return NONE;
        if(!signed.isEmpty()){
            // The signed schema does not extend host-language/safety coverage.
            // Reject the additional ambiguous script/hidden-control cases
            // instead of guessing a settings intent from mixed material.
            if(!OfflinePackVerifier.supportedWords(words))return NONE;
            for(int i=0;i<raw.length();){
                int cp=raw.codePointAt(i);i+=Character.charCount(cp);
                if(Character.getType(cp)==Character.FORMAT)return NONE;
            }
        }
        for(OfflinePackVerifier.Feature feature:signed)if(feature==null||feature.weight<4||feature.weight>7)return NONE;
        Module best=null;int highest=0,second=0,domains=0;boolean bestSigned=false;
        for(Module module:MODULES){
            int builtIn=0,extra=0;
            for(Feature feature:module.features)if(has(words,feature.phrase))builtIn=Math.max(builtIn,(int)feature.weight);
            // No pack target can be instantiated; only match an already existing
            // reviewed, parameter-free module. Scores cannot bypass host policy.
            for(OfflinePackVerifier.Feature feature:signed)
                if(module.target.name().equals(feature.target)&&has(words,feature.phrase))extra=Math.max(extra,feature.weight);
            int evidence=Math.max(builtIn,extra);
            if(evidence==0)continue;
            domains++;
            int score=evidence+cue;
            if(score>highest){second=highest;highest=score;best=module;bestSigned=extra>builtIn;}else second=Math.max(second,score);
        }
        if(best==null||domains!=1||highest<8||highest-second<3)return NONE;
        // A suggestion is never a direct request or approval. Caller must show fresh review.
        return new Decision(Kind.SUGGESTION,null,new Command(best.target,0),highest,bestSigned);
    }

    private static boolean has(String words,String feature){return (" "+words+" ").contains(" "+feature+" ");}
    private static Decision answer(String text){return new Decision(Kind.ANSWER,text,null,0);}

    private static final BigDecimal MAX=new BigDecimal("1000000000000");
    private static final MathContext APPROX=new MathContext(18,RoundingMode.HALF_UP);
    private static final Pattern UNIT=Pattern.compile(
        "(?:convert )?([+-]?[0-9]{1,4}(?:\\.[0-9]{1,4})?)\\s+(km|m|cm|mm|kg|g|min|h|s|c|f)\\s+(?:to|in)\\s+(km|m|cm|mm|kg|g|min|h|s|c|f)");
    private static final class Unit {
        final int dimension;final BigDecimal factor;
        Unit(int dimension,String factor){this.dimension=dimension;this.factor=new BigDecimal(factor);}
    }
    private static Unit unit(String name){
        switch(name){
            case "km":return new Unit(1,"1000");case "m":return new Unit(1,"1");
            case "cm":return new Unit(1,"0.01");case "mm":return new Unit(1,"0.001");
            case "kg":return new Unit(2,"1000");case "g":return new Unit(2,"1");
            case "h":return new Unit(3,"3600");case "min":return new Unit(3,"60");case "s":return new Unit(3,"1");
            default:return new Unit(4,"1");
        }
    }
    private static Decision convert(String input){
        Matcher match=UNIT.matcher(input);if(!match.matches())return NONE;
        String from=match.group(2),to=match.group(3);Unit a=unit(from),b=unit(to);
        if(a.dimension!=b.dimension)return NONE;
        try{
            BigDecimal value=new BigDecimal(match.group(1));Arithmetic calc=new Arithmetic("");BigDecimal result;
            if(from.equals(to))result=value;
            else if(a.dimension==4){
                result=from.equals("c")?calc.divide(value.multiply(new BigDecimal("9")),new BigDecimal("5")).add(new BigDecimal("32"))
                    :calc.divide(value.subtract(new BigDecimal("32")).multiply(new BigDecimal("5")),new BigDecimal("9"));
            }else result=calc.divide(value.multiply(a.factor),b.factor);
            return answer(value.stripTrailingZeros().toPlainString()+" "+from+calc.formatted(result)+" "+to);
        }catch(ArithmeticException invalid){return NONE;}
    }

    private static Decision calculate(String input){
        String expr=input;
        if(expr.startsWith("calculate "))expr=expr.substring(10).trim();
        else if(expr.startsWith("compute "))expr=expr.substring(8).trim();
        if(expr.isEmpty()||expr.length()>64||!expr.matches("[0-9.()+* /\\-]+"))return NONE;
        Arithmetic calc=new Arithmetic(expr);
        try{
            BigDecimal value=calc.expression(0);calc.space();
            if(calc.pos!=expr.length()||calc.operations==0)return NONE;
            if(calc.zeroDenominator)return ZERO;
            return answer(expr+calc.formatted(value));
        }catch(ArithmeticException invalid){return NONE;}
    }

    private static final class Arithmetic {
        final String expression;int pos,operations;boolean approximate,zeroDenominator;
        Arithmetic(String expression){this.expression=expression;}
        void space(){while(pos<expression.length()&&expression.charAt(pos)==' ')pos++;}
        boolean take(char c){space();if(pos<expression.length()&&expression.charAt(pos)==c){pos++;return true;}return false;}
        void op(){if(++operations>12)throw new ArithmeticException("Too many operations");}
        BigDecimal bounded(BigDecimal value){
            if(value.abs().compareTo(MAX)>0||value.precision()>80)throw new ArithmeticException("Bound");
            return value;
        }
        BigDecimal expression(int depth){
            BigDecimal value=term(depth);
            while(true){
                if(take('+')){op();value=bounded(value.add(term(depth)));}
                else if(take('-')){op();value=bounded(value.subtract(term(depth)));}
                else return value;
            }
        }
        BigDecimal term(int depth){
            BigDecimal value=factor(depth);
            while(true){
                if(take('*')){op();value=bounded(value.multiply(factor(depth)));}
                else if(take('/')){op();value=bounded(divide(value,factor(depth)));}
                else return value;
            }
        }
        BigDecimal factor(int depth){
            if(depth>6)throw new ArithmeticException("Depth");
            if(take('+'))return factor(depth+1);
            if(take('-'))return factor(depth+1).negate();
            if(take('(')){
                BigDecimal value=expression(depth+1);
                if(!take(')'))throw new ArithmeticException("Missing close");
                return value;
            }
            space();int start=pos,digits=0,dots=0;
            while(pos<expression.length()){
                char c=expression.charAt(pos);
                if(c>='0'&&c<='9'){digits++;pos++;}
                else if(c=='.'&&dots++==0)pos++;
                else break;
            }
            if(digits==0||digits>8)throw new ArithmeticException("Invalid number");
            try{return bounded(new BigDecimal(expression.substring(start,pos)));}
            catch(NumberFormatException invalid){throw new ArithmeticException("Invalid number");}
        }
        BigDecimal divide(BigDecimal a,BigDecimal b){
            if(b.signum()==0){zeroDenominator=true;return BigDecimal.ZERO;}
            try{return a.divide(b);}
            catch(ArithmeticException repeating){approximate=true;return a.divide(b,APPROX);}
        }
        String formatted(BigDecimal value){
            value=bounded(value).stripTrailingZeros();
            if(value.scale()>12){
                BigDecimal rounded=value.setScale(12,RoundingMode.HALF_UP);
                if(value.compareTo(rounded)!=0)approximate=true;
                value=rounded.stripTrailingZeros();
            }
            return (approximate?" ≈ ":" = ")+value.toPlainString();
        }
    }
}
