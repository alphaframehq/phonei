package com.phonei.app;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.*;

final class Command {
    enum Kind { ALARM, TIMER, WIFI, CALCULATOR, CANCEL, ASK_PERIOD, ASK_DURATION, UNKNOWN }
    final Kind kind;
    final int value;
    Command(Kind k, int v) { kind = k; value = v; }

    private static final String ALARM = "(?:alarm|अलार्म)";
    private static final String TIMER = "(?:timer|टाइमर)";
    private static final String VERB = "(?: (?:lagao|लगाओ|set karo|सेट करो|शुरू करो))?";
    private static final Pattern ALARM_REQUEST = Pattern.compile(
        "(?:(?:set (?:an? )?)?" + ALARM + " (?:(?:at|for) )?(.+)|(.+?) (?:ka |का )?" + ALARM + ")" + VERB);
    private static final Pattern TIMER_REQUEST = Pattern.compile(
        "(?:(?:(?:start|set) (?:a )?)?" + TIMER + " (?:for )?(.+)|(.+?) (?:ka |का )?" + TIMER + ")" + VERB);
    private static final Pattern CLOCK = Pattern.compile(
        "(?:(subah|सुबह|shaam|sham|शाम|raat|रात|dopahar|दोपहर) (?:ke |के )?)?" +
        "([0-9]{1,2})(?::([0-9]{2}))?(?: ?(am|pm|एएम|पीएम))?(?: (?:baje|बजे))?");
    private static final Pattern DURATION = Pattern.compile(
        "([0-9]{1,3}) ?(h|hrs?|hours?|घंटा|घंटे|ghanta|ghante|m|min|mins|minutes?|मिनट|minat)?");
    private static final Map<String,String> NUMBERS = new HashMap<>();
    static {
        String[] names = {
        "one|एक|ek", "two|दो|do", "three|तीन|teen", "four|चार|chaar",
        "five|पाँच|पांच|paanch", "six|छह|छः|chhe", "seven|सात|saat",
        "eight|आठ|aath", "nine|नौ|nau", "ten|दस|das", "eleven|ग्यारह", "twelve|बारह"
        };
        for (int i = 0; i < names.length; i++) {
            for (String name : names[i].split("[|]")) NUMBERS.put(name, Integer.toString(i + 1));
        }
    }

    private static String normalizeNumber(String phrase) {
        String[] words = phrase.split(" ");
        for (int i = 0; i < words.length; i++) {
            words[i] = NUMBERS.getOrDefault(words[i], words[i]);
        }
        return String.join(" ", words);
    }

    // Both request forms require a noun, either before or after the time.
    private static String argument(Matcher request) {
        return normalizeNumber(request.group(1) == null ? request.group(2) : request.group(1));
    }
    static Command parse(String text) {
        if (text == null || text.length() > 256) return unknown();
        String s = text.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ")
            .replaceFirst("^(?:hey phonei|हे फोनी)[, ]+", "").replaceFirst("[.!।]+$", "");
        for(int i=0;i<10;i++) s=s.replace((char)('०'+i),(char)('0'+i));
        if(s.matches("cancel|stop|रुको|ruko|cancel karo|रद्द करो|कैंसल करो")) return new Command(Kind.CANCEL,0);
        if(s.matches("(?:open )?(?:wi[ -]?fi|वाईफाई|वाई-फाई) (?:settings|सेटिंग्स|सेटिंग)(?: kholo| खोलो)?")) return new Command(Kind.WIFI,0);
        if(s.matches("(?:open )?(?:calculator|कैलकुलेटर|कैल्कुलेटर)(?: app| ऐप)?(?: kholo| खोलो)?")) return new Command(Kind.CALCULATOR,0);
        if (s.equals("timer") || s.equals("टाइमर")) return new Command(Kind.ASK_DURATION, 0);
        Matcher timer = TIMER_REQUEST.matcher(s);
        if (timer.matches()) {
            Matcher duration = DURATION.matcher(argument(timer));
            if (!duration.matches()) return unknown();
            int minutes = Integer.parseInt(duration.group(1));
            String unit = duration.group(2);
            if (minutes < 1 || minutes > 180) return unknown();
            if (unit == null) return new Command(Kind.ASK_DURATION, 0);
            if (unit.startsWith("h") || unit.startsWith("घ") || unit.startsWith("gh")) minutes *= 60;
            return minutes <= 180 ? new Command(Kind.TIMER, minutes) : unknown();
        }
        Matcher alarm = ALARM_REQUEST.matcher(s);
        if (!alarm.matches()) return unknown();
        Matcher clock = CLOCK.matcher(argument(alarm).replaceFirst("([ap])\\.m$", "$1m"));
        if (!clock.matches()) return unknown();
        String period = clock.group(1), suffix = clock.group(4);
        int hour = Integer.parseInt(clock.group(2));
        int minute = clock.group(3) == null ? 0 : Integer.parseInt(clock.group(3));
        if (hour > 23 || minute > 59) return unknown();
        if (period != null && (suffix != null || hour == 12)) return unknown();
        if (period != null || suffix != null) {
            if (hour < 1 || hour > 12) return unknown();
            boolean pm = period == null ? suffix.matches("pm|पीएम") : !period.matches("subah|सुबह");
            hour = hour % 12 + (pm ? 12 : 0);
        } else if (hour >= 1 && hour <= 12 && (clock.group(3) == null || clock.group(2).length() != 2)) {
            return new Command(Kind.ASK_PERIOD, hour * 60 + minute);
        }
        return new Command(Kind.ALARM, hour * 60 + minute);
    }
    private static Command unknown(){ return new Command(Kind.UNKNOWN,0); }
}
