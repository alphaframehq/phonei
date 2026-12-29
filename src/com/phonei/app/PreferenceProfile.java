package com.phonei.app;
import java.util.*;
/** Bounded recency votes; stores only whitelisted language/intent labels, not raw messages. */
final class PreferenceProfile {
    static String add(String old,String value,Set<String> allowed){
        if(!allowed.contains(value))return old;
        List<String> list=clean(old,allowed);list.add(value);
        while(list.size()>12)list.remove(0);
        return String.join(",",list);
    }
    static String winner(String old,Set<String> allowed){
        List<String> list=clean(old,allowed);
        if(list.size()<3)return "";
        Map<String,Integer> votes=new HashMap<>();
        for(String value:list)votes.put(value,votes.containsKey(value)?votes.get(value)+1:1);
        String best="";int score=0,second=0;
        for(Map.Entry<String,Integer> e:votes.entrySet()){
            int n=e.getValue();
            if(n>score){second=score;score=n;best=e.getKey();}else if(n>second)second=n;
        }
        if(score<3||score*3<list.size()*2||score-second<2)return "";
        // Three consecutive accepted observations of a different label indicate
        // a recent correction. Withdraw stale personalization, but do not promote
        // the alternative until it satisfies the normal confidence threshold.
        int streak=0;
        String last="";
        // Do not revive the stale winner when another new language/action follows
        // the correction streak. A fresh observation of the old winner can confirm it.
        for(int i=list.size()-1;i>=0;i--){
            String observed=list.get(i);
            if(observed.equals(best))break;
            streak=observed.equals(last)?streak+1:1;
            last=observed;
            if(streak>=3)return "";
        }
        return best;
    }
    private static List<String> clean(String old,Set<String> allowed){
        List<String> list=new ArrayList<>();
        if(old!=null&&old.length()<=512)for(String label:old.split(","))if(allowed.contains(label))list.add(label);
        while(list.size()>12)list.remove(0);return list;
    }
    static final Set<String> LANGUAGES=new HashSet<>(Arrays.asList(LanguageEngine.CODES));
    static final Map<String,String> SHORTCUTS=new LinkedHashMap<>();
    static{
        LANGUAGES.remove("Auto");
        SHORTCUTS.put("WIFI","Open Wi-Fi settings");SHORTCUTS.put("BLUETOOTH","Open Bluetooth settings");
        SHORTCUTS.put("SETTINGS","Open settings");SHORTCUTS.put("CAMERA","Open camera");
        SHORTCUTS.put("DISPLAY","Open display settings");SHORTCUTS.put("SOUND","Open sound settings");SHORTCUTS.put("BATTERY","Open battery settings");SHORTCUTS.put("STORAGE","Open storage settings");SHORTCUTS.put("CALCULATOR","Open calculator");SHORTCUTS.put("WEATHER","Weather");
    }
}
