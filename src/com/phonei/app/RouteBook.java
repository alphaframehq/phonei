package com.phonei.app;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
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
    static boolean validName(String name){
        String key=Command.normalize(name);
        return key.length()>=2 && key.length()<=80 && Command.safeCloudCandidate(key)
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
        if(q.length()<6)return null;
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
