package com.phonei.app;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
final class RouteBook {
    private RouteBook(){}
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
    static boolean validAlias(String name,String target){
        String key=Command.normalize(name);
        return key.length()>=2 && key.length()<=80 && Command.safeCloudCandidate(key)
            && Command.parse(key).kind==Command.Kind.UNKNOWN
            && !steps(target).isEmpty();
    }
    static List<Command> learned(String text,Map<String,String> book){
        String target=book.get(Command.normalize(text));
        if(target!=null && validAlias(text,target))return steps(target);
        return Collections.emptyList();
    }
    static Command resolve(String text,Map<String,String> book){
        Command c=Command.parse(text);
        if(c.kind!=Command.Kind.UNKNOWN)return c;
        List<Command> steps=learned(text,book);
        if(steps.size()==1)return steps.get(0);
        return c;
    }
}
