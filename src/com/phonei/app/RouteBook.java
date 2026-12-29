package com.phonei.app;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.text.Normalizer;
import java.util.regex.Pattern;
final class RouteBook {
    enum WriteResult { SAVED, UNCHANGED, INVALID, DUPLICATE, FULL, STALE, STORAGE_ERROR }
    private static final int MAX_ROUTES = 100;
    private RouteBook(){}

    /** A create never replaces a route; an edit must still match what the editor opened. */
    static WriteResult write(Map<String,String> book,String name,String expected,String target){
        if(!validAlias(name,target))return WriteResult.INVALID;
        String key=Command.normalize(name);
        String current=book.get(key);
        if(expected==null){
            if(current!=null)return WriteResult.DUPLICATE;
            if(book.size()>=MAX_ROUTES)return WriteResult.FULL;
        }else{
            if(!expected.equals(current))return WriteResult.STALE;
            if(target.equals(current))return WriteResult.UNCHANGED;
        }
        book.put(key,target);
        return WriteResult.SAVED;
    }

    static List<Command> steps(String target){
        if(target==null||target.length()>400)return Collections.emptyList();
        String[] lines=target.split("[;\\n]",-1);
        if(lines.length>5)return Collections.emptyList();
        List<Command> steps=new ArrayList<>();
        for(String line:lines){
            Command c=Command.parse(line);
            if(!Command.reusable(c))return Collections.emptyList();
            steps.add(c);
        }
        return steps;
    }
    private static final String LEFT="(?<![\\p{L}\\p{M}\\p{N}])",RIGHT="(?![\\p{L}\\p{M}\\p{N}])";
    private static final Pattern HARD_CLAUSE=Pattern.compile("[;；؛\\r\\n\\u0085\\u2028\\u2029]");
    private static final Pattern CLAUSE=Pattern.compile("[;；؛、。,:，：!?！？\\r\\n\\u0085\\u2028\\u2029]");
    private static final String JOIN_WORD="(?:and|or|aur|और|या|y|o|et|ou|und|oder|e|lalu|dan|atau|ثم|أو|و)";
    private static final Pattern JOIN=Pattern.compile(LEFT+JOIN_WORD+RIGHT+"|そして|それから");
    private static final Pattern NEGATION=Pattern.compile(LEFT+
        "(?:don't|don’t|do not|not|never|cannot|can't|can’t|nahi|nahin|नहीं|मत|nunca|não|nicht|nein|jangan|bukan|لا|ليس|مت|نہیں)"+RIGHT
        +"|(?:^| )no(?: |$)(?=(?:open|run|launch|start|execute|abras|abra|abrir|ejecutar|ejecutes)"+RIGHT+")"
        +"|^no"+RIGHT+"|"+LEFT+"no$"
        +"|^mat"+RIGHT+"|"+LEFT+"mat (?:karo|kholo|chalao|lagao|karna)"+RIGHT
        +"|^ne .+"+LEFT+"pas"+RIGHT+"|^n['’](?:ouvre|ouvrez|lance|lancez|active|exécute)"
        +"|(?:しない(?:で)?|するな|ないで|やめて)$");
    private static boolean negated(String key){return NEGATION.matcher(key).find();}
    private static boolean fuzzyCompound(String key){
        return CLAUSE.matcher(key).find()||JOIN.matcher(key).find();
    }
    private static boolean compoundControls(String key){
        int count=0;
        for(String piece:CLAUSE.split(JOIN.matcher(key).replaceAll(";"))){
            if(Command.parse(piece).kind!=Command.Kind.UNKNOWN&&++count>=2)return true;
        }
        return false;
    }
    private static boolean combining(int cp){
        int type=Character.getType(cp);
        return type==Character.NON_SPACING_MARK||type==Character.COMBINING_SPACING_MARK||type==Character.ENCLOSING_MARK;
    }
    private static Character.UnicodeScript adjacentScript(String key,int offset,boolean before){
        while(before?offset>0:offset<key.length()){
            int cp=before?key.codePointBefore(offset):key.codePointAt(offset);
            offset+=before?-Character.charCount(cp):Character.charCount(cp);
            if(Character.isLetter(cp))return Character.UnicodeScript.of(cp);
            if(!combining(cp))return null;
        }
        return null;
    }
    private static boolean nativeJoiner(String key,int start,int end){
        Character.UnicodeScript left=adjacentScript(key,start,true),right=adjacentScript(key,end,false);
        if(left==null||left!=right)return false;
        // Preserve contextual joining forms in supported native scripts; do not silently
        // strip a zero-width character to create a different executable alias identity.
        switch(left){
            case ARABIC:case DEVANAGARI:case BENGALI:case GUJARATI:case TAMIL:case TELUGU:
            case KANNADA:case MALAYALAM:case GURMUKHI:case ORIYA:return true;
            default:return false;
        }
    }
    private static boolean visibleAliasIdentity(String raw,String key){
        if(raw==null||HARD_CLAUSE.matcher(raw).find()||!key.equals(Command.normalize(Normalizer.normalize(raw,Normalizer.Form.NFKC))))return false;
        boolean visible=false;
        int spoofScripts=0;
        for(int i=0;i<key.length();){
            int start=i,cp=key.codePointAt(i);i+=Character.charCount(cp);
            int type=Character.getType(cp);
            if(cp==0x200c||cp==0x200d){
                if(!nativeJoiner(key,start,i))return false;
                continue;
            }
            if(type==Character.FORMAT||type==Character.CONTROL||type==Character.SURROGATE
                    ||cp==0x034f||cp>=0x180b&&cp<=0x180f||cp>=0xfe00&&cp<=0xfe0f||cp>=0xe0100&&cp<=0xe01ef)return false;
            if(!combining(cp)&&!Character.isSpaceChar(cp))visible=true;
            if(Character.isLetter(cp)){
                switch(Character.UnicodeScript.of(cp)){
                    case LATIN:spoofScripts|=1;break;
                    case GREEK:spoofScripts|=2;break;
                    case CYRILLIC:spoofScripts|=4;break;
                    default:break;
                }
                // A narrow mixed-letter-token policy, not a complete confusable detector.
                if(Integer.bitCount(spoofScripts)>1)return false;
            }else if(!combining(cp)&&!Character.isDigit(cp))spoofScripts=0;
        }
        return visible;
    }
    static boolean validName(String name){
        String key=Command.normalize(name);
        return key.length()>=2 && key.length()<=80 && Command.safeCloudCandidate(name)
            && visibleAliasIdentity(name,key) && !negated(key) && !compoundControls(key)
            && Command.parse(key).kind==Command.Kind.UNKNOWN;
    }
    static boolean validAlias(String name,String target){
        return validName(name) && !steps(target).isEmpty();
    }
    static List<Command> learned(String text,Map<String,String> book){
        String target=book.get(Command.normalize(text));
        if(target!=null && validAlias(text,target))return steps(target);
        return Collections.emptyList();
    }
    static String suggest(String text,Map<String,String> book){
        if(!Command.safeCloudCandidate(text)||text.length()>80||Command.parse(text).kind!=Command.Kind.UNKNOWN)return null;
        String q=Command.normalize(text);
        if(q.length()<6||!visibleAliasIdentity(text,q)||negated(q)||fuzzyCompound(q))return null;
        String best=null;double top=0,second=0;
        for(String alias:book.keySet()){
            if(!validAlias(alias,book.get(alias))||alias.equals(q))continue;
            double similarity=similarity(q,alias);
            if(similarity>top){second=top;top=similarity;best=alias;}else if(similarity>second)second=similarity;
        }
        return top>=0.72&&top-second>=0.16?best:null;
    }
    private static double similarity(String a,String b){
        java.util.Set<String> x=grams(a),y=grams(b);
        int n=0;for(String g:x)if(y.contains(g))n++;
        return 2.0*n/(x.size()+y.size());
    }
    private static java.util.Set<String> grams(String s){
        java.util.Set<String> g=new java.util.HashSet<>();
        String t=" "+s+" ";for(int i=0;i+2<t.length();i++)g.add(t.substring(i,i+3));
        return g;
    }
    static Command resolve(String text,Map<String,String> book){
        Command c=Command.parse(text);
        if(c.kind!=Command.Kind.UNKNOWN)return c;
        List<Command> steps=learned(text,book);
        if(steps.size()==1)return steps.get(0);
        return c;
    }
}
