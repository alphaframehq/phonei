package com.phonei.app;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
/** Explicit conservative offline intents, never generated or executed by a model. */
final class LocalLexicon {
    private static final class Entry {
        final Command.Kind kind;
        final String language;
        Entry(Command.Kind kind,String language){this.kind=kind;this.language=language;}
    }
    private static final class NativeTimer {
        final String language;
        final int minutes;
        NativeTimer(String language,int minutes){this.language=language;this.minutes=minutes;}
    }
    private static final Pattern BENGALI_TIMER=Pattern.compile(
        "([0-9]{1,3}) মিনিটের জন্য (?:একটি )?টাইমার (?:সেট (?:করো|করুন)|চালু করুন)");
    private static final Pattern MARATHI_TIMER=Pattern.compile(
        "([0-9]{1,3}) (मिनिटाचा|मिनिटांचा|मिनिटांसाठी) टायमर सेट करा");
    private static final Pattern TAMIL_TIMER=Pattern.compile(
        "([0-9]{1,3}) (நிமிடத்திற்கு|நிமிடங்களுக்கு) டைமரை செட் பண்ணு");
    // The Telugu object suffix can have the contextual nonjoiner used in localized text.
    private static final Pattern TELUGU_TIMER=Pattern.compile(
        "టైమర్\\u200c?ను ([0-9]{1,3}) (నిమిషానికి|నిమిషాలకు) సెట్ చేయండి");
    private static final Pattern KANNADA_TIMER=Pattern.compile(
        "([0-9]{1,3}) (ನಿಮಿಷಕ್ಕೆ|ನಿಮಿಷಗಳಿಗೆ) ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ");
    private static final Pattern MALAYALAM_TIMER=Pattern.compile(
        "([0-9]{1,3}) മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക");
    private static final Pattern GUJARATI_TIMER=Pattern.compile(
        "([0-9]{1,3}) મિનિટ માટે ટાઈમર સેટ કરો");
    private static final Pattern PUNJABI_TIMER=Pattern.compile(
        "([0-9]{1,3}) (ਮਿੰਟ|ਮਿੰਟਾਂ) ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ");
    private static final Pattern URDU_TIMER=Pattern.compile(
        "(?:([0-9]{1,3}) منٹ کے لیے ٹائمر سیٹ کریں|ٹائمر کو ([0-9]{1,3}) منٹ کے لیے سیٹ کریں)۔?");
    private static final Pattern ODIA_TIMER=Pattern.compile(
        "([0-9]{1,3}) ମିନିଟ(?:୍)? ପାଇଁ ଟାଇମର ସେଟ (?:କର|କରନ୍ତୁ)");
    private static final Pattern ASSAMESE_TIMER=Pattern.compile(
        "([0-9]{1,3}) মিনিটৰ বাবে টাইমাৰ ছেট কৰক");
    private static NativeTimer numericTimer(String normalized){
        Matcher bn=BENGALI_TIMER.matcher(normalized);
        if(bn.matches()){
            int minutes=Integer.parseInt(bn.group(1));
            return minutes>=1&&minutes<=180?new NativeTimer("bn",minutes):null;
        }
        Matcher mr=MARATHI_TIMER.matcher(normalized);
        if(mr.matches()){
            int minutes=Integer.parseInt(mr.group(1));
            // Restrict to the evidenced singular genitive or plural duration forms.
            boolean singular=mr.group(2).equals("मिनिटाचा");
            if(minutes>=1&&minutes<=180&&(minutes==1)==singular)
                return new NativeTimer("mr",minutes);
        }
        Matcher ta=TAMIL_TIMER.matcher(normalized);
        if(ta.matches()){
            int minutes=Integer.parseInt(ta.group(1));
            boolean singular=ta.group(2).equals("நிமிடத்திற்கு");
            return minutes>=1&&minutes<=180&&(minutes==1)==singular?new NativeTimer("ta",minutes):null;
        }
        Matcher te=TELUGU_TIMER.matcher(normalized);
        if(te.matches()){
            int minutes=Integer.parseInt(te.group(1));
            boolean singular=te.group(2).equals("నిమిషానికి");
            return minutes>=1&&minutes<=180&&(minutes==1)==singular?new NativeTimer("te",minutes):null;
        }
        Matcher kn=KANNADA_TIMER.matcher(normalized);
        if(kn.matches()){
            int minutes=Integer.parseInt(kn.group(1));
            boolean singular=kn.group(2).equals("ನಿಮಿಷಕ್ಕೆ");
            return minutes>=1&&minutes<=180&&(minutes==1)==singular?new NativeTimer("kn",minutes):null;
        }
        Matcher ml=MALAYALAM_TIMER.matcher(normalized);
        if(ml.matches()){
            int minutes=Integer.parseInt(ml.group(1));
            return minutes>=1&&minutes<=180?new NativeTimer("ml",minutes):null;
        }
        Matcher gu=GUJARATI_TIMER.matcher(normalized);
        if(gu.matches()){
            int minutes=Integer.parseInt(gu.group(1));
            return minutes>=1&&minutes<=180?new NativeTimer("gu",minutes):null;
        }
        Matcher pa=PUNJABI_TIMER.matcher(normalized);
        if(pa.matches()){
            int minutes=Integer.parseInt(pa.group(1));
            boolean singular=pa.group(2).equals("ਮਿੰਟ");
            return minutes>=1&&minutes<=180&&(minutes==1)==singular?new NativeTimer("pa",minutes):null;
        }
        Matcher ur=URDU_TIMER.matcher(normalized);
        if(ur.matches()){
            int minutes=Integer.parseInt(ur.group(1)!=null?ur.group(1):ur.group(2));
            return minutes>=1&&minutes<=180?new NativeTimer("ur",minutes):null;
        }
        Matcher or=ODIA_TIMER.matcher(normalized);
        if(or.matches()){
            int minutes=Integer.parseInt(or.group(1));
            return minutes>=1&&minutes<=180?new NativeTimer("or",minutes):null;
        }
        Matcher as=ASSAMESE_TIMER.matcher(normalized);
        if(as.matches()){
            int minutes=Integer.parseInt(as.group(1));
            return minutes>=1&&minutes<=180?new NativeTimer("as",minutes):null;
        }
        return null;
    }
    private static final Map<String,Entry> EXACT=new HashMap<>();
    private static final String[] INDIAN={"Hindi","mr","bn","gu","ta","te","kn","ml","pa","ur","or","as"};
    // Single words in shared scripts do not establish a language on their own.
    private static final Set<String> AMBIGUOUS=new HashSet<>(Arrays.asList("हवामान","আবহাওয়া","موسم","বাতিল"));
    static {
        add(Command.Kind.WIFI,"Hinglish","wifi ki settings kholo");
        add(Command.Kind.WIFI,"Hindi","वाई-फ़ाई सेटिंग्स खोलें|वाई-फाई सेटिंग्स खोलें");
        add(Command.Kind.BLUETOOTH,"Hinglish","bluetooth ki settings kholo");
        add(Command.Kind.BLUETOOTH,"Hindi","ब्लूटूथ सेटिंग्स खोलें");
        add(Command.Kind.SETTINGS,"Hinglish","phone settings kholo");
        add(Command.Kind.SETTINGS,"Hindi","फ़ोन की सेटिंग्स खोलें");
        addIndian(Command.Kind.CALCULATOR,"कैलकुलेटर खोलें|कॅल्क्युलेटर उघडा|ক্যালকুলেটর খুলুন|કેલ્ક્યુલેટર ખોલો|கால்குலேட்டரை திற|కాలిక్యులేటర్ తెరువు|ಕ್ಯಾಲ್ಕುಲೇಟರ್ ತೆರೆಯಿರಿ|കാൽക്കുലേറ്റർ തുറക്കൂ|ਕੈਲਕੁਲੇਟਰ ਖੋਲ੍ਹੋ|کیلکولیٹر کھولیں|କାଲକୁଲେଟର ଖୋଲନ୍ତୁ|কেলকুলেটৰ খোলক");
        addIndian(Command.Kind.CAMERA,"कैमरा खोलें|कॅमेरा उघडा|ক্যামেরা খুলুন|કેમેરા ખોલો|கேமராவை திற|కెమెరా తెరువు|ಕ್ಯಾಮೆರಾ ತೆರೆಯಿರಿ|ക്യാമറ തുറക്കൂ|ਕੈਮਰਾ ਖੋਲ੍ਹੋ|کیمرہ کھولیں|କ୍ୟାମେରା ଖୋଲନ୍ତୁ|কেমেৰা খোলক");
        addIndian(Command.Kind.SETTINGS,"सेटिंग्स खोलें|सेटिंग्ज उघडा|সেটিংস খুলুন|સેટિંગ્સ ખોલો|அமைப்புகளை திற|సెట్టింగ్స్ తెరువు|ಸೆಟ್ಟಿಂಗ್ಸ್ ತೆರೆಯಿರಿ|ക്രമീകരണങ്ങൾ തുറക്കൂ|ਸੈਟਿੰਗਾਂ ਖੋਲ੍ਹੋ|ترتیبات کھولیں|ସେଟିଂସ୍ ଖୋଲନ୍ତୁ|ছেটিংছ খোলক");
        addIndian(Command.Kind.WEATHER,"मौसम दिखाएँ|हवामान|আবহাওয়া|હવામાન|வானிலை|వాతావరణం|ಹವಾಮಾನ|കാലാവസ്ഥ|ਮੌਸਮ|موسم|ପାଣିପାଗ|বতৰ");
        addIndian(Command.Kind.CANCEL,"रद्द करें|रद्द करा|বাতিল|રદ કરો|ரத்து செய்|రద్దు చేయి|ರದ್ದುಮಾಡಿ|റദ്ദാക്കുക|ਰੱਦ ਕਰੋ|منسوخ کریں|ବାତିଲ କରନ୍ତୁ|বাতিল কৰক");
    }
    private static void addIndian(Command.Kind kind,String phrases){
        String[] values=phrases.split("\\|");
        if(values.length!=INDIAN.length)throw new IllegalArgumentException("Locale lexicon size");
        for(int i=0;i<values.length;i++)add(kind,AMBIGUOUS.contains(values[i])?"Auto":INDIAN[i],values[i]);
    }
    private static void add(Command.Kind kind,String language,String phrases){
        for(String p:phrases.split("\\|")){
            String key=Command.normalize(p);
            Entry previous=EXACT.get(key);
            String evidence=previous!=null&&(previous.kind!=kind||!previous.language.equals(language))?"Auto":language;
            EXACT.put(key,new Entry(kind,evidence));
        }
    }
    static Command match(String normalized){
        Entry entry=EXACT.get(normalized);
        if(entry!=null)return new Command(entry.kind,0);
        NativeTimer timer=numericTimer(normalized);
        return timer==null?null:new Command(Command.Kind.TIMER,timer.minutes);
    }
    static String languageFor(String normalized,String preferred){
        Entry entry=EXACT.get(normalized);
        if(entry!=null)return "Auto".equals(preferred)?entry.language:preferred;
        NativeTimer timer=numericTimer(normalized);
        if(timer==null)return null;
        return "Auto".equals(preferred)?timer.language:preferred;
    }
}
