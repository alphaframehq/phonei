package com.phonei.app;
import java.util.*;
/** Explicit conservative offline intents, never generated or executed by a model. */
final class LocalLexicon {
    private static final Map<String,Command.Kind> EXACT=new HashMap<>();
    static {
        add(Command.Kind.WIFI,"wifi ki settings kholo|वाई-फ़ाई सेटिंग्स खोलें|वाई-फाई सेटिंग्स खोलें");
        add(Command.Kind.BLUETOOTH,"bluetooth ki settings kholo|ब्लूटूथ सेटिंग्स खोलें");
        add(Command.Kind.SETTINGS,"phone settings kholo|फ़ोन की सेटिंग्स खोलें");
        add(Command.Kind.CALCULATOR,"कैलकुलेटर खोलें|कॅल्क्युलेटर उघडा|ক্যালকুলেটর খুলুন|કેલ્ક્યુલેટર ખોલો|கால்குலேட்டரை திற|కాలిక్యులేటర్ తెరువు|ಕ್ಯಾಲ್ಕುಲೇಟರ್ ತೆರೆಯಿರಿ|കാൽക്കുലേറ്റർ തുറക്കൂ|ਕੈਲਕੁਲੇਟਰ ਖੋਲ੍ਹੋ|کیلکولیٹر کھولیں|କାଲକୁଲେଟର ଖୋଲନ୍ତୁ|কেলকুলেটৰ খোলক");
        add(Command.Kind.CAMERA,"कैमरा खोलें|कॅमेरा उघडा|ক্যামেরা খুলুন|કેમેરા ખોલો|கேமராவை திற|కెమెరా తెరువు|ಕ್ಯಾಮೆರಾ ತೆರೆಯಿರಿ|ക്യാമറ തുറക്കൂ|ਕੈਮਰਾ ਖੋਲ੍ਹੋ|کیمرہ کھولیں|କ୍ୟାମେରା ଖୋଲନ୍ତୁ|কেমেৰা খোলক");
        add(Command.Kind.SETTINGS,"सेटिंग्स खोलें|सेटिंग्ज उघडा|সেটিংস খুলুন|સેટિંગ્સ ખોલો|அமைப்புகளை திற|సెట్టింగ్స్ తెరువు|ಸೆಟ್ಟಿಂಗ್ಸ್ ತೆರೆಯಿರಿ|ക്രമീകരണങ്ങൾ തുറക്കൂ|ਸੈਟਿੰਗਾਂ ਖੋਲ੍ਹੋ|ترتیبات کھولیں|ସେଟିଂସ୍ ଖୋଲନ୍ତୁ|ছেটিংছ খোলক");
        add(Command.Kind.WEATHER,"मौसम दिखाएँ|हवामान|আবহাওয়া|હવામાન|வானிலை|వాతావరణం|ಹವಾಮಾನ|കാലാവസ്ഥ|ਮੌਸਮ|موسم|ପାଣିପାଗ|বতৰ");
        add(Command.Kind.CANCEL,"रद्द करें|रद्द करा|বাতিল|રદ કરો|ரத்து செய்|రద్దు చేయి|ರದ್ದುಮಾಡಿ|റദ്ദാക്കുക|ਰੱਦ ਕਰੋ|منسوخ کریں|ବାତିଲ କରନ୍ତୁ|বাতিল কৰক");
    }
    private static void add(Command.Kind kind,String phrases){for(String p:phrases.split("\\|"))EXACT.put(Command.normalize(p),kind);}
    static Command match(String normalized){
        Command.Kind k=EXACT.get(normalized);
        return k==null?null:new Command(k,0);
    }
}
