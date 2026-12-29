package com.phonei.app;

import java.util.Locale;
import java.util.regex.*;

final class Command {
    enum Kind { ALARM, TIMER, WIFI, CALCULATOR, BLUETOOTH, SETTINGS, DISPLAY, SOUND, BATTERY, NOTIFICATIONS, STORAGE, DATE_TIME, DATA_USAGE, CAMERA, SEARCH, URL, READ_URL, MAP, WEATHER, DIAL, SMS, CANCEL, UNKNOWN }
    final Kind kind;
    final int value;
    final String arg;
    final String body;
    Command(Kind k, int v) { this(k,v,"",""); }
    Command(Kind k, String a) { this(k,0,a,""); }
    Command(Kind k, int v, String a, String b){kind=k;value=v;arg=a;body=b;}
    static final String SPACE = "[\\s\\p{Z}\\u0085]";
    static final String SEP = SPACE + "++";
    private static final Pattern SPACES = Pattern.compile(SPACE + "+");
    private static final Pattern WAKE_PREFIX = Pattern.compile(
        "^(?:hey" + SPACE + "+phonei|हे" + SPACE + "+फोनी)(?:,|" + SPACE + ")+",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern TERMINATORS = Pattern.compile("[.!।。！]+$");
    static String trimSpace(String raw) {
        int start=0,end=raw.length();
        while(start<end&&isSpace(raw.charAt(start)))start++;
        while(end>start&&isSpace(raw.charAt(end-1)))end--;
        return raw.substring(start,end);
    }
    private static boolean isSpace(char c) {
        return Character.isSpaceChar(c)||(c>='\t'&&c<='\r')||c=='\u0085';
    }
    static String commandText(String raw) {
        if(raw==null)return "";
        return WAKE_PREFIX.matcher(trimSpace(raw)).replaceFirst("");
    }
    static String normalize(String raw) {
        return normalizeText(commandText(raw));
    }
    static String normalizeText(String text) {
        String s=SPACES.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ");
        s=trimSpace(TERMINATORS.matcher(s).replaceFirst(""));
        StringBuilder digits=new StringBuilder(s.length());
        for(int i=0;i<s.length();){
            int cp=s.codePointAt(i);
            int digit=Character.digit(cp,10);
            if(digit>=0)digits.append((char)('0'+digit));else digits.appendCodePoint(cp);
            i+=Character.charCount(cp);
        }
        return java.text.Normalizer.normalize(digits,java.text.Normalizer.Form.NFC);
    }
    private static final Pattern CLOCK = Pattern.compile(
        "(?:(?:set (?:an )?alarm (?:at |for )?|alarm |अलार्म ))?" +
        "(?:(subah|सुबह|shaam|sham|शाम|raat|रात) )?([0-9]{1,2})(?::([0-9]{2}))?" +
        "(?: ?(am|pm))?(?: (?:baje|बजे))?(?: (?:ka |का )?(?:alarm|अलार्म))?(?: (?:lagao|लगाओ|set karo))?");
    private static final Pattern TIMER = Pattern.compile(
        "(?:(?:start |set )(?:a )?timer (?:for )?|timer )?([0-9]{1,3}) ?(?:m|min|mins|minutes?|मिनट)(?: (?:ka |का )?(?:timer|टाइमर))?(?: (?:lagao|लगाओ))?");
    // Small, explicit timer-only spoken-number vocabulary. Never rewrite free text or payloads.
    private static final String[] EN_MINUTES={"one","two","three","four","five","six","seven","eight","nine","ten"};
    private static final String[] HI_MINUTES={"एक","दो","तीन","चार","पाँच|पांच","छह|छः","सात","आठ","नौ","दस"};
    private static final String[] ROMAN_HI_MINUTES={"ek|aik","do","teen|tin","chaar|char","paanch|panch","chhe|chhah|chha","saat|sat","aath|ath","nau","das|dus"};
    private static final String EN_WORD=numberGroup(EN_MINUTES);
    private static final String HI_WORD=numberGroup(HI_MINUTES);
    private static final String ROMAN_HI_WORD=numberGroup(ROMAN_HI_MINUTES);
    private static final Pattern EN_SPOKEN_TIMER=Pattern.compile(
        "(?:(?:(?:start |set )(?:a )?timer (?:for )?|timer )" + EN_WORD + " (?:min|mins|minutes?)|"
        + EN_WORD + "(?: |-)minutes? timer)");
    private static final Pattern HI_SPOKEN_TIMER=Pattern.compile(
        HI_WORD + " मिनट (?:का )?टाइमर(?: (?:लगाओ|लगाएँ|लगाएं|लगाइए))?");
    // "do minute timer" could be English; require a Hinglish marker in the timer grammar.
    private static final Pattern ROMAN_HI_SPOKEN_TIMER=Pattern.compile(
        ROMAN_HI_WORD + " minutes? (?:ka timer(?: lagao)?|timer lagao)");
    private static String numberGroup(String[] words){
        return "(" + String.join("|",words) + ")";
    }
    private static int spokenValue(String token,String[] words){
        for(int i=0;i<words.length;i++)
            if(token.matches("(?:" + words[i] + ")"))return i+1;
        return 0;
    }
    private static int spokenMinutes(String text){
        Matcher en=EN_SPOKEN_TIMER.matcher(text);
        if(en.matches())return spokenValue(en.group(1)!=null?en.group(1):en.group(2),EN_MINUTES);
        Matcher hi=HI_SPOKEN_TIMER.matcher(text);
        if(hi.matches())return spokenValue(hi.group(1),HI_MINUTES);
        Matcher roman=ROMAN_HI_SPOKEN_TIMER.matcher(text);
        return roman.matches()?spokenValue(roman.group(1),ROMAN_HI_MINUTES):0;
    }
    private static final Pattern DIAL = Pattern.compile("(?:dial|call|फोन|कॉल) (\\+?[0-9][0-9 -]{5,17}[0-9])");
    private static final Pattern SMS = Pattern.compile("(?is)(?:sms|message) (\\+?[0-9][0-9 -]{5,17}[0-9]):\\s*(.{1,500})");
    private static final Pattern SEARCH = Pattern.compile(
        "(?is)(?:search" + SEP + "(?:for(?:" + SEP + "|$))?+|(?:google|सर्च)" + SEP + ")(.{1,400})");
    private static final Pattern MAP = Pattern.compile(
        "(?is)(?:maps?|directions" + SEP + "to|नक्शा)" + SEP + "(.{1,300})");
    private static final Pattern CLAUSE_BOUNDARY = Pattern.compile("[;；؛、。\\r\\n\\u0085\\u2028\\u2029]+");
    static Command parse(String text) {
        if(text==null || text.length()>2000 || unsafeReviewControls(text))return unknown();
        String raw=commandText(text);
        Command command=parseSingle(raw);
        if((command.kind==Kind.SEARCH||command.kind==Kind.MAP)&&ambiguousClauses(raw))
            return unknown();
        return command;
    }
    private static boolean ambiguousClauses(String raw) {
        // Only explicit clause separators and multiple complete recognized intents are evidence.
        // A literal command-like word inside a query is not a second action.
        if(!CLAUSE_BOUNDARY.matcher(raw).find())return false;
        int recognized=0;
        for(String clause:CLAUSE_BOUNDARY.split(raw)){
            if(parseSingle(commandText(clause)).kind!=Kind.UNKNOWN&&++recognized>=2)return true;
        }
        return false;
    }
    private static Command parseSingle(String raw) {
        String s=normalizeText(raw);
        Command localized=LocalLexicon.match(s);if(localized!=null)return localized;
        if(s.matches("cancel|stop|रुको|ruko|cancel karo")) return new Command(Kind.CANCEL,0);
        if(s.matches("(?:open )?(?:wi-fi|wifi|वाईफाई|वाई-फाई) settings(?: kholo| खोलो)?")) return new Command(Kind.WIFI,0);
        if(s.matches("(?:open )?(?:calculator|कैलकुलेटर)(?: kholo| खोलो)?")) return new Command(Kind.CALCULATOR,0);
        if(s.matches("(?:open )?(?:bluetooth|bt|ब्लूटूथ) settings(?: kholo| खोलो)?")) return new Command(Kind.BLUETOOTH,0);
        if(s.matches("(?:open )?(?:settings|सेटिंग्स)(?: kholo| खोलो)?")) return new Command(Kind.SETTINGS,0);
        if(s.matches("(?:open )?(?:display|screen) settings(?: kholo| खोलो)?|डिस्प्ले सेटिंग्स खोलो"))return new Command(Kind.DISPLAY,0);
        if(s.matches("(?:open )?(?:sound|volume) settings(?: kholo| खोलो)?|आवाज़ सेटिंग्स खोलो"))return new Command(Kind.SOUND,0);
        if(s.matches("(?:open )?battery settings(?: kholo| खोलो)?|बैटरी सेटिंग्स खोलो"))return new Command(Kind.BATTERY,0);
        if(s.matches("(?:open )?notification settings(?: kholo| खोलो)?|नोटिफिकेशन सेटिंग्स खोलो"))return new Command(Kind.NOTIFICATIONS,0);
        if(s.matches("(?:open )?storage settings(?: kholo| खोलो)?|स्टोरेज सेटिंग्स खोलो"))return new Command(Kind.STORAGE,0);
        if(s.matches("(?:open )?(?:date and time|date time) settings(?: kholo| खोलो)?|समय सेटिंग्स खोलो"))return new Command(Kind.DATE_TIME,0);
        if(s.matches("(?:open )?(?:data usage|mobile data) settings(?: kholo| खोलो)?|डेटा सेटिंग्स खोलो"))return new Command(Kind.DATA_USAGE,0);
        if(s.matches("(?:open )?(?:camera|कैमरा)(?: kholo| खोलो)?")) return new Command(Kind.CAMERA,0);
        if(s.matches("(?:open )?(?:weather|मौसम)(?: app| kholo| खोलो)?")) return new Command(Kind.WEATHER,0);
        Matcher sms=SMS.matcher(raw);
        if(sms.matches()){String n=phone(sms.group(1));if(!n.isEmpty())return new Command(Kind.SMS,0,n,sms.group(2));}
        Matcher d=DIAL.matcher(s);
        if(d.matches()){String n=phone(d.group(1));if(!n.isEmpty())return new Command(Kind.DIAL,n);}
        Matcher read=Pattern.compile("(?i)^read (https://[^\\s]+)$").matcher(raw);
        if(read.matches()&&safeWebUrl(read.group(1)))return new Command(Kind.READ_URL,read.group(1));
        Matcher url=Pattern.compile("(?i)^open (https://[^\\s]+)$").matcher(raw);
        if(url.matches()&&safeWebUrl(url.group(1)))return new Command(Kind.URL,url.group(1));
        Matcher search=SEARCH.matcher(raw);
        if(search.matches())return new Command(Kind.SEARCH,trimSpace(search.group(1)));
        Matcher map=MAP.matcher(raw);
        if(map.matches())return new Command(Kind.MAP,trimSpace(map.group(1)));
        Matcher t=TIMER.matcher(s);
        if((s.contains("timer")||s.contains("टाइमर")) && t.matches()){
            int n=Integer.parseInt(t.group(1));
            if(n>0 && n<=180) return new Command(Kind.TIMER,n);
        }
        int spoken=spokenMinutes(s);
        if(spoken>0)return new Command(Kind.TIMER,spoken);
        Matcher m=CLOCK.matcher(s);
        if((s.contains("alarm")||s.contains("अलार्म")) && m.matches()){
            int h=Integer.parseInt(m.group(2)), min=m.group(3)==null?0:Integer.parseInt(m.group(3));
            String period=m.group(1), suffix=m.group(4);
            if(period!=null && suffix!=null) return unknown();
            if(period!=null && h==12) return unknown();
            if(period!=null || suffix!=null){
                if(h<1 || h>12) return unknown();
                boolean pm;
                if(period!=null&&period.matches("raat|रात")){
                    // "At night" straddles midnight: 1–4 are the clear early-morning
                    // hours, 8–11 the clear evening hours. Do not guess the boundary
                    // 5–7 or 12; the user can specify AM/PM or an exact 24-hour time.
                    if(h<=4)pm=false;
                    else if(h>=8&&h<=11)pm=true;
                    else return unknown();
                }else pm=period==null?suffix.equals("pm"):!period.matches("subah|सुबह");
                h=h%12+(pm?12:0);
            } else if(h>=1 && h<=12 && (m.group(3)==null||m.group(2).length()!=2)) return unknown();
            if(h<24 && min<60) return new Command(Kind.ALARM,h*60+min);
        }
        GlobalCommands.Match global = GlobalCommands.match(s, raw);
        return global == null ? unknown() : global.command;
    }
    static boolean safeWebUrl(String text){
        if(text==null || text.length()>1000 || unsafeReviewControls(text))return false;
        try{
            java.net.URI u=new java.net.URI(text);
            return "https".equalsIgnoreCase(u.getScheme())&&u.getHost()!=null&&u.getUserInfo()==null
                && (u.getPort()==-1||u.getPort()==443);
        }catch(java.net.URISyntaxException e){return false;}
    }
    static String phone(String raw){
        String n=raw.replace(" ","").replace("-","");
        return n.matches("\\+?[0-9]{7,15}")?n:"";
    }
    static boolean reusable(Command c){
        switch(c.kind){
            case ALARM: case TIMER: case WIFI: case BLUETOOTH: case CALCULATOR: case SETTINGS: case DISPLAY: case SOUND: case BATTERY: case NOTIFICATIONS: case STORAGE: case DATE_TIME: case DATA_USAGE: case CAMERA: case WEATHER: return true;
            default:return false;
        }
    }
    /** Reject controls that could obscure a reviewed payload; ordinary RTL text,
     * contextual joining characters and balanced directional isolates remain permitted. */
    private static boolean unsafeReviewControls(String raw){
        int isolates=0;
        for(int i=0;i<raw.length();){
            int cp=raw.codePointAt(i);i+=Character.charCount(cp);
            // Explicit bidi embeddings/overrides and their terminator are not needed in review text.
            if(cp>=0x202a&&cp<=0x202e)return true;
            if(cp>=0x2066&&cp<=0x2068){if(++isolates>16)return true;}
            else if(cp==0x2069){if(--isolates<0)return true;}
            if((cp=='\r'||cp=='\n'||cp==0x85||cp==0x2029)&&isolates!=0)return true;
            if(Character.isISOControl(cp)&&cp!='\t'&&cp!='\n'&&cp!='\r'&&cp!=0x85)return true;
            if(Character.getType(cp)==Character.SURROGATE)return true;
        }
        return isolates!=0;
    }
    private static final Pattern PRIVATE_LABEL=Pattern.compile(
        "otp|password|passcode|p[ ._-]*i[ ._-]*n\\b|upi|banking|bank account|credit card|debit card|cvv|aadhaar|आधार|पासवर्ड|ओटीपी|पिन|भुगतान|contraseña|mot de passe|passwort|senha|كلمة المرور|kata sandi|パスワード"
        + "|(?:api|access|refresh|auth|session)[ ._-]*(?:key|token|secret)|session[ ._-]*id"
        + "|(?:client|signing)[ ._-]*secret|private[ ._-]*key|authorization *:"
        + "|\\bbearer +(?=[a-z0-9._~+/=-]{8,})(?=[a-z0-9._~+/=-]*[0-9._~+/=-])[a-z0-9._~+/=-]+");
    // Common separators; this intentionally does not treat every punctuation character as a digit separator.
    private static final Pattern PRIVATE_NUMBER=Pattern.compile("[0-9](?:[ .,/()\\-–—]*[0-9]){5}");
    static boolean safeCloudCandidate(String raw){
        if(raw==null||unsafeReviewControls(raw))return false;
        // Compatibility form is used ONLY for privacy inspection, never for parsing or forwarding.
        // Do not remove joiners/variation selectors from actual native-script or emoji payloads.
        String compatibility=java.text.Normalizer.normalize(raw,java.text.Normalizer.Form.NFKC);
        StringBuilder visible=new StringBuilder(compatibility.length());
        for(int i=0;i<compatibility.length();){
            int cp=compatibility.codePointAt(i);i+=Character.charCount(cp);
            if(Character.getType(cp)==Character.FORMAT||cp==0x034f
                    ||cp>=0x180b&&cp<=0x180f||cp>=0xfe00&&cp<=0xfe0f||cp>=0xe0100&&cp<=0xe01ef)continue;
            visible.appendCodePoint(cp);
        }
        String inspection=normalizeText(visible.toString());
        // This is a conservative heuristic, not a complete secret detector.
        return !PRIVATE_LABEL.matcher(inspection).find()&&!PRIVATE_NUMBER.matcher(inspection).find();
    }
    private static Command unknown(){ return new Command(Kind.UNKNOWN,0); }
}
