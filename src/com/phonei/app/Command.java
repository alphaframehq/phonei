package com.phonei.app;

import java.util.Locale;
import java.util.regex.*;

final class Command {
    enum Kind { ALARM, TIMER, WIFI, CALCULATOR, CANCEL, UNKNOWN }
    final Kind kind;
    final int value;
    Command(Kind k, int v) { kind = k; value = v; }

    private static final Pattern CLOCK = Pattern.compile(
        "(?:(?:set (?:an )?alarm (?:at |for )?|alarm |अलार्म ))?" +
        "(?:(subah|सुबह|shaam|sham|शाम|raat|रात) )?([0-9]{1,2})(?::([0-9]{2}))?" +
        "(?: ?(am|pm))?(?: (?:baje|बजे))?(?: (?:ka |का )?(?:alarm|अलार्म))?(?: (?:lagao|लगाओ|set karo))?");
    private static final Pattern TIMER = Pattern.compile(
        "(?:(?:start |set )(?:a )?timer (?:for )?|timer )?([0-9]{1,3}) ?(?:m|min|mins|minutes?|मिनट)(?: (?:ka |का )?(?:timer|टाइमर))?(?: (?:lagao|लगाओ))?");
    static Command parse(String text) {
        String s = text.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ")
            .replaceFirst("^(?:hey phonei|हे फोनी)[, ]+", "").replaceFirst("[.!।]+$", "");
        for(int i=0;i<10;i++) s=s.replace((char)('०'+i),(char)('0'+i));
        if(s.matches("cancel|stop|रुको|ruko|cancel karo")) return new Command(Kind.CANCEL,0);
        if(s.matches("(?:open )?(?:wi-fi|wifi|वाईफाई) settings(?: kholo)?")) return new Command(Kind.WIFI,0);
        if(s.matches("(?:open )?(?:calculator|कैलकुलेटर)(?: kholo| खोलो)?")) return new Command(Kind.CALCULATOR,0);
        Matcher t=TIMER.matcher(s);
        if((s.contains("timer")||s.contains("टाइमर")) && t.matches()){
            int n=Integer.parseInt(t.group(1));
            if(n>0 && n<=180) return new Command(Kind.TIMER,n);
        }
        Matcher m=CLOCK.matcher(s);
        if((s.contains("alarm")||s.contains("अलार्म")) && m.matches()){
            int h=Integer.parseInt(m.group(2)), min=m.group(3)==null?0:Integer.parseInt(m.group(3));
            String period=m.group(1), suffix=m.group(4);
            if(period!=null && suffix!=null) return unknown();
            if(period!=null && h==12) return unknown();
            if(period!=null || suffix!=null){
                if(h<1 || h>12) return unknown();
                boolean pm=period==null?suffix.equals("pm"):!period.matches("subah|सुबह");
                h=h%12+(pm?12:0);
            } else if(h>=1 && h<=12 && (m.group(3)==null||m.group(2).length()!=2)) return unknown();
            if(h<24 && min<60) return new Command(Kind.ALARM,h*60+min);
        }
        return unknown();
    }
    private static Command unknown(){ return new Command(Kind.UNKNOWN,0); }
}
