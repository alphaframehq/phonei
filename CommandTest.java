package com.phonei.app;
public class CommandTest {
    static int count;
    static void check(String input,String result){
        Command c=Command.parse(input);
        if(!(c.kind+":"+c.value).equals(result)) throw new AssertionError(input+" expected "+result+" got "+c.kind+":"+c.value);
        count++;
    }
    static short[] tone(int frequency){
        short[] samples=new short[16000];for(int i=0;i<samples.length;i++)samples[i]=(short)(3000*Math.sin(2*Math.PI*frequency*i/16000.0));
        return samples;
    }
    public static void main(String[] args){
        check("Hey Phonei, subah 7 baje ka alarm lagao","ALARM:420");
        check("सुबह ७ बजे का अलार्म लगाओ","ALARM:420");
        check("Set an alarm for 12:30 pm","ALARM:750");
        check("Alarm 12 am","ALARM:0");
        check("Alarm 23:59","ALARM:1439");
        check("Start a timer for 5 minutes","TIMER:5");
        check("१० मिनट का टाइमर लगाओ","TIMER:10");
        String[] englishMinutes={"one","two","three","four","five","six","seven","eight","nine","ten"};
        String[] hindiMinutes={"एक","दो","तीन","चार","पाँच","छह","सात","आठ","नौ","दस"};
        String[] hinglishMinutes={"ek","do","teen","chaar","paanch","chhah","saat","aath","nau","das"};
        for(int i=0;i<englishMinutes.length;i++){
            String expected="TIMER:"+(i+1);
            check("set a timer for "+englishMinutes[i]+" minutes",expected);
            check(hindiMinutes[i]+" मिनट का टाइमर लगाओ",expected);
            check(hinglishMinutes[i]+" minute ka timer lagao",expected);
        }
        check("five-minute timer","TIMER:5");
        check("timer one minute","TIMER:1");
        check("start timer for six mins","TIMER:6");
        check("पांच मिनट का टाइमर लगाएं","TIMER:5");
        check("chhe minutes timer lagao","TIMER:6");
        check("dus minute ka timer","TIMER:10");
        for(String invalid:new String[]{
            "five minutes","do minute timer","timer zero minutes","timer minus five minutes",
            "timer -one minutes","one hundred minute timer","timer eleven minutes","one second timer",
            "don't set a timer for five minutes","set a timer for five minutes and open camera",
            "set timer for five minutes; cancel","cancel five minute timer","alarm five am",
            "दो सेकंड का टाइमर लगाओ","एक मिनट का टाइमर मत लगाओ","शून्य मिनट का टाइमर लगाओ",
            "minus paanch minute ka timer lagao","paanch minute ka timer mat lagao",
            "五秒のタイマー","৫ মিনিটের টাইমার সেট করুন"})
            check(invalid,"UNKNOWN:0");
        if(!Command.parse("Search for five minute timer").arg.equals("five minute timer")
            || !Command.parse("SMS 9876543210: पाँच मिनट का टाइमर लगाओ").body.equals("पाँच मिनट का टाइमर लगाओ"))
            throw new AssertionError("spoken timer terms may not change search or SMS payloads");
        RequestRouter.Decision spokenPlan=RequestRouter.plan("paanch minute ka timer lagao",false,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
        if(spokenPlan.route!=RequestRouter.Route.ACTION_REVIEW||spokenPlan.command.value!=5)
            throw new AssertionError("spoken timer still requires reviewed device routing");
        check("calculator kholo","CALCULATOR:0");
        check("Open Wi-Fi settings","WIFI:0");
        check("cancel karo","CANCEL:0");
        for(String s:new String[]{"","alarm 7","alarm 25:00","alarm 12:60","7 am","timer 0 min","181 min timer","send OTP","unlock phone","calculator and call","alarm 7 pm delete","subah 7 pm alarm","alarm 13 pm","upi://pay","shaam 12 alarm"}) check(s,"UNKNOWN:0");
        check("Open Bluetooth settings","BLUETOOTH:0");
        check("Camera kholo","CAMERA:0");
        check("Weather","WEATHER:0");
        check("Open https://example.org/article","URL:0");
        check("Open https://user@example.org","UNKNOWN:0");
        check("Open javascript:alert(1)","UNKNOWN:0");
        check("Open http://example.org","UNKNOWN:0");
        check("Search for Phonei","SEARCH:0");
        check("Map Indore","MAP:0");
        check("Call +919876543210","DIAL:0");
        check("SMS 9876543210: Arrive at 5 PM","SMS:0");
        if(!Command.parse("SMS 9876543210: Hello World!").body.equals("Hello World!")) throw new AssertionError("message changed");
        for(String s:new String[]{"call 112","call *123#","sms 123: hi","sms 9876543210","call 9876543210 and send OTP"})check(s,"UNKNOWN:0");
        check("Open display settings","DISPLAY:0");
        check("volume settings kholo","SOUND:0");
        check("बैटरी सेटिंग्स खोलो","BATTERY:0");
        check("open notification settings","NOTIFICATIONS:0");
        check("open storage settings","STORAGE:0");
        check("date and time settings","DATE_TIME:0");
        check("mobile data settings","DATA_USAGE:0");
        check("Read https://example.org/article","READ_URL:0");
        check("Read http://example.org/article","UNKNOWN:0");
        check("Read https://user@example.org","UNKNOWN:0");
        check("ক্যামেরা খুলুন","CAMERA:0");
        check("कॅल्क्युलेटर उघडा","CALCULATOR:0");
        check("வானிலை","WEATHER:0");
        check("ترتیبات کھولیں","SETTINGS:0");
        check("কেমেৰা খোলক","CAMERA:0");
        String[][] nativeControls={
            {"Hindi","कैलकुलेटर खोलें","कैमरा खोलें","सेटिंग्स खोलें"},
            {"mr","कॅल्क्युलेटर उघडा","कॅमेरा उघडा","सेटिंग्ज उघडा"},
            {"bn","ক্যালকুলেটর খুলুন","ক্যামেরা খুলুন","সেটিংস খুলুন"},
            {"gu","કેલ્ક્યુલેટર ખોલો","કેમેરા ખોલો","સેટિંગ્સ ખોલો"},
            {"ta","கால்குலேட்டரை திற","கேமராவை திற","அமைப்புகளை திற"},
            {"te","కాలిక్యులేటర్ తెరువు","కెమెరా తెరువు","సెట్టింగ్స్ తెరువు"},
            {"kn","ಕ್ಯಾಲ್ಕುಲೇಟರ್ ತೆರೆಯಿರಿ","ಕ್ಯಾಮೆರಾ ತೆರೆಯಿರಿ","ಸೆಟ್ಟಿಂಗ್ಸ್ ತೆರೆಯಿರಿ"},
            {"ml","കാൽക്കുലേറ്റർ തുറക്കൂ","ക്യാമറ തുറക്കൂ","ക്രമീകരണങ്ങൾ തുറക്കൂ"},
            {"pa","ਕੈਲਕੁਲੇਟਰ ਖੋਲ੍ਹੋ","ਕੈਮਰਾ ਖੋਲ੍ਹੋ","ਸੈਟਿੰਗਾਂ ਖੋਲ੍ਹੋ"},
            {"ur","کیلکولیٹر کھولیں","کیمرہ کھولیں","ترتیبات کھولیں"},
            {"or","କାଲକୁଲେଟର ଖୋଲନ୍ତୁ","କ୍ୟାମେରା ଖୋଲନ୍ତୁ","ସେଟିଂସ୍ ଖୋଲନ୍ତୁ"},
            {"as","কেলকুলেটৰ খোলক","কেমেৰা খোলক","ছেটিংছ খোলক"}};
        for(String[] nativeLocale:nativeControls){
            check(nativeLocale[1],"CALCULATOR:0");
            check(nativeLocale[2],"CAMERA:0");
            check(nativeLocale[3],"SETTINGS:0");
            for(int i=1;i<nativeLocale.length;i++)
                if(!LanguageEngine.detect(nativeLocale[i],"Auto").equals(nativeLocale[0]))
                    throw new AssertionError("exact native locale evidence");
        }
        String[][] nativeWeatherCancel={
            {"Hindi","मौसम दिखाएँ","रद्द करें","Hindi","Hindi"},
            {"mr","हवामान","रद्द करा","Auto","mr"},
            {"bn","আবহাওয়া","বাতিল","Auto","Auto"},
            {"gu","હવામાન","રદ કરો","gu","gu"},
            {"ta","வானிலை","ரத்து செய்","ta","ta"},
            {"te","వాతావరణం","రద్దు చేయి","te","te"},
            {"kn","ಹವಾಮಾನ","ರದ್ದುಮಾಡಿ","kn","kn"},
            {"ml","കാലാവസ്ഥ","റദ്ദാക്കുക","ml","ml"},
            {"pa","ਮੌਸਮ","ਰੱਦ ਕਰੋ","pa","pa"},
            {"ur","موسم","منسوخ کریں","Auto","ur"},
            {"or","ପାଣିପାଗ","ବାତିଲ କରନ୍ତୁ","or","or"},
            {"as","বতৰ","বাতিল কৰক","as","as"}};
        for(String[] sample:nativeWeatherCancel){
            check(sample[1],"WEATHER:0");
            check(sample[2],"CANCEL:0");
            if(!LanguageEngine.detect(sample[1],"Auto").equals(sample[3])
                || !LanguageEngine.detect(sample[2],"Auto").equals(sample[4]))
                throw new AssertionError("native exact weather/cancel phrase parity");
        }
        for(String[] sample:new String[][]{
            {"wifi ki settings kholo","WIFI:0","Hinglish"},
            {"वाई-फ़ाई सेटिंग्स खोलें","WIFI:0","Hindi"},
            {"वाई-फाई सेटिंग्स खोलें","WIFI:0","Hindi"},
            {"bluetooth ki settings kholo","BLUETOOTH:0","Hinglish"},
            {"ब्लूटूथ सेटिंग्स खोलें","BLUETOOTH:0","Hindi"},
            {"phone settings kholo","SETTINGS:0","Hinglish"},
            {"फ़ोन की सेटिंग्स खोलें","SETTINGS:0","Hindi"}}){
            check(sample[0],sample[1]);
            if(!LanguageEngine.detect(sample[0],"Auto").equals(sample[2]))
                throw new AssertionError("native or mixed exact settings phrase parity");
        }
        String[][] sharedNative={{"हवामान","mr"},{"আবহাওয়া","bn"},{"موسم","ur"},{"বাতিল","as"}};
        for(String[] shared:sharedNative){
            if(Command.parse(shared[0]).kind==Command.Kind.UNKNOWN
                || !LanguageEngine.detect(shared[0],"Auto").equals("Auto")
                || !LanguageEngine.detect(shared[0],shared[1]).equals(shared[1]))
                throw new AssertionError("single shared-script word must stay ambiguous in Auto");
        }
        if(!LanguageEngine.detect("بەتر","Auto").equals("Auto")
            || !LanguageEngine.detect("বতৰ","Auto").equals("as")
            || !LanguageEngine.detect("कॅमेरा उघडा","Hindi").equals("Hindi")
            || !LanguageEngine.detect("کیمرہ کھولیں","ar").equals("ar")
            || !LanguageEngine.detect("ক্যামেরা খুলুন","as").equals("as"))
            throw new AssertionError("exact native evidence must not override supplied language");
        check("हवामान","WEATHER:0");
        check("আবহাওয়া","WEATHER:0");
        check("موسم","WEATHER:0");
        check("বাতিল","CANCEL:0");
        if(!PreferenceProfile.add("",LanguageEngine.detect("हवामान","Auto"),PreferenceProfile.LANGUAGES).isEmpty())
            throw new AssertionError("ambiguous native word must not enter learned profile");
        RequestRouter.Decision nativeReview=RequestRouter.plan("ক্যামেরা খুলুন",false,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
        RequestRouter.Decision nativeShared=RequestRouter.plan("ক্যামেরা খুলুন",true,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
        if(nativeReview.route!=RequestRouter.Route.ACTION_REVIEW||nativeShared.route!=RequestRouter.Route.CLOUD_ANALYSIS)
            throw new AssertionError("exact native language evidence cannot grant action authority");
        check("timer ৫ min","TIMER:5");
        String[][] nativeTimers={
            {"১ মিনিটের জন্য একটি টাইমার সেট করো","TIMER:1","bn"},
            {"২ মিনিটের জন্য টাইমার সেট করুন","TIMER:2","bn"},
            {"৫ মিনিটের জন্য একটি টাইমার চালু করুন","TIMER:5","bn"},
            {"10 মিনিটের জন্য টাইমার সেট করো","TIMER:10","bn"},
            {"১৭৯ মিনিটের জন্য টাইমার সেট করুন","TIMER:179","bn"},
            {"১৮০ মিনিটের জন্য একটি টাইমার চালু করুন","TIMER:180","bn"},
            {"१ मिनिटाचा टायमर सेट करा","TIMER:1","mr"},
            {"२ मिनिटांचा टायमर सेट करा","TIMER:2","mr"},
            {"५ मिनिटांसाठी टायमर सेट करा","TIMER:5","mr"},
            {"10 मिनिटांचा टायमर सेट करा","TIMER:10","mr"},
            {"१७९ मिनिटांसाठी टायमर सेट करा","TIMER:179","mr"},
            {"१८० मिनिटांचा टायमर सेट करा","TIMER:180","mr"}};
        for(String[] sample:nativeTimers){
            check(sample[0],sample[1]);
            if(!LanguageEngine.detect(sample[0],"Auto").equals(sample[2]))
                throw new AssertionError("native numeric timer language evidence");
            RequestRouter.Decision directTimer=RequestRouter.plan(sample[0],false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
            RequestRouter.Decision sharedTimer=RequestRouter.plan(sample[0],true,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(directTimer.route!=RequestRouter.Route.ACTION_REVIEW
                || ActionApproval.canRemember(directTimer.command,directTimer.directAction,false)
                || sharedTimer.route!=RequestRouter.Route.CLOUD_ANALYSIS)
                throw new AssertionError("native timer must remain explicitly reviewed and shared text analysis-only");
        }
        for(String rejected:new String[]{
            "০ মিনিটের জন্য টাইমার সেট করুন","১৮১ মিনিটের জন্য টাইমার সেট করো",
            "১০০০ মিনিটের জন্য টাইমার সেট করো","-৫ মিনিটের জন্য টাইমার সেট করো",
            "৫ সেকেন্ডের জন্য টাইমার সেট করো","৫ মিনিটের জন্য টাইমার সেট করো না",
            "৫ মিনিটের জন্য অন্য একটি টাইমার সেট করো","৫ মিনিটের জন্য টাইমার সেট করো; ক্যামেরা খুলুন",
            "৫ মিনিটের জন্য","পাঁচ মিনিটের জন্য টাইমার সেট করো",
            "० मिनिटाचा टायमर सेट करा","१८१ मिनिटांचा टायमर सेट करा",
            "१००० मिनिटांचा टायमर सेट करा","-५ मिनिटांचा टायमर सेट करा",
            "५ सेकंदांसाठी टायमर सेट करा","१ मिनिटांचा टायमर सेट करा",
            "५ मिनिटाचा टायमर सेट करा","१ मिनिटांसाठी टायमर सेट करा",
            "५ मिनिटांचा टायमर सेट करू नका","५ मिनिटांचा टायमर सेट करा; कॅमेरा उघडा",
            "पाच मिनिटांचा टायमर सेट करा","५ मिनिटांचा"}){
            check(rejected,"UNKNOWN:0");
        }
        String[][] dravidianTimers={
            {"௧ நிமிடத்திற்கு டைமரை செட் பண்ணு","TIMER:1","ta"},
            {"௨ நிமிடங்களுக்கு டைமரை செட் பண்ணு","TIMER:2","ta"},
            {"௫ நிமிடங்களுக்கு டைமரை செட் பண்ணு","TIMER:5","ta"},
            {"10 நிமிடங்களுக்கு டைமரை செட் பண்ணு","TIMER:10","ta"},
            {"௧௭௯ நிமிடங்களுக்கு டைமரை செட் பண்ணு","TIMER:179","ta"},
            {"௧௮௦ நிமிடங்களுக்கு டைமரை செட் பண்ணு","TIMER:180","ta"},
            {"టైమర్\u200cను ౧ నిమిషానికి సెట్ చేయండి","TIMER:1","te"},
            {"టైమర్ను ౨ నిమిషాలకు సెట్ చేయండి","TIMER:2","te"},
            {"టైమర్\u200cను ౫ నిమిషాలకు సెట్ చేయండి","TIMER:5","te"},
            {"టైమర్\u200cను 10 నిమిషాలకు సెట్ చేయండి","TIMER:10","te"},
            {"టైమర్\u200cను ౧౭౯ నిమిషాలకు సెట్ చేయండి","TIMER:179","te"},
            {"టైమర్\u200cను ౧౮౦ నిమిషాలకు సెట్ చేయండి","TIMER:180","te"}};
        for(String[] sample:dravidianTimers){
            check(sample[0],sample[1]);
            if(!LanguageEngine.detect(sample[0],"Auto").equals(sample[2]))
                throw new AssertionError("Tamil/Telugu exact numeric timer evidence");
            RequestRouter.Decision review=RequestRouter.plan(sample[0],false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
            RequestRouter.Decision external=RequestRouter.plan(sample[0],true,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(review.route!=RequestRouter.Route.ACTION_REVIEW
                ||ActionApproval.canRemember(review.command,review.directAction,false)
                ||external.route!=RequestRouter.Route.CLOUD_ANALYSIS)
                throw new AssertionError("Tamil/Telugu timer requires reviewed action and external isolation");
        }
        for(String rejected:new String[]{
            "௦ நிமிடத்திற்கு டைமரை செட் பண்ணு","௧௮௧ நிமிடங்களுக்கு டைமரை செட் பண்ணு",
            "1000 நிமிடங்களுக்கு டைமரை செட் பண்ணு","-௫ நிமிடங்களுக்கு டைமரை செட் பண்ணு",
            "௫ வினாடிகளுக்கு டைமரை செட் பண்ணு","௧ நிமிடங்களுக்கு டைமரை செட் பண்ணு",
            "௫ நிமிடத்திற்கு டைமரை செட் பண்ணு","௫ நிமிடங்களுக்கு டைமரை செட் பண்ணாதே",
            "௫ நிமிடங்களுக்கு டைமரை செட் பண்ணு; கேமராவை திற",
            "ஐந்து நிமிடங்களுக்கு டைமரை செட் பண்ணு","௫ நிமிடங்களுக்கு மற்றொரு டைமரைச் சேர்",
            "టైమర్\u200cను ౦ నిమిషానికి సెట్ చేయండి","టైమర్\u200cను ౧౮౧ నిమిషాలకు సెట్ చేయండి",
            "టైమర్\u200cను 1000 నిమిషాలకు సెట్ చేయండి","టైమర్\u200cను -౫ నిమిషాలకు సెట్ చేయండి",
            "టైమర్\u200cను ౫ సెకన్లకు సెట్ చేయండి","టైమర్\u200cను ౧ నిమిషాలకు సెట్ చేయండి",
            "టైమర్\u200cను ౫ నిమిషానికి సెట్ చేయండి","టైమర్\u200cను ౫ నిమిషాలకు సెట్ చేయవద్దు",
            "టైమర్\u200cను ౫ నిమిషాలకు సెట్ చేయండి; కెమెరా తెరువు",
            "టైమర్\u200cను ఐదు నిమిషాలకు సెట్ చేయండి","టైమర్\u200bను ౫ నిమిషాలకు సెట్ చేయండి"}){
            check(rejected,"UNKNOWN:0");
        }
        if(!LanguageEngine.detect("௫ நிமிடங்களுக்கு டைமரை செட் பண்ணு","English").equals("English")
            ||!LanguageEngine.detect("టైమర్\u200cను ౫ నిమిషాలకు సెట్ చేయండి","Hindi").equals("Hindi"))
            throw new AssertionError("Tamil/Telugu evidence cannot override supplied language");
        if(!Command.parse("Search for ௫ நிமிடங்களுக்கு டைமரை செட் பண்ணு").arg.equals("௫ நிமிடங்களுக்கு டைமரை செட் பண்ணு")
            ||!Command.parse("SMS 5550100: టైమర్\u200cను ౫ నిమిషాలకు సెట్ చేయండి").body.equals("టైమర్\u200cను ౫ నిమిషాలకు సెట్ చేయండి"))
            throw new AssertionError("Tamil/Telugu timer grammar must leave literal payloads unchanged");
        String[][] kannadaMalayalamTimers={
            {"೧ ನಿಮಿಷಕ್ಕೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","TIMER:1","kn"},
            {"೨ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","TIMER:2","kn"},
            {"೫ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","TIMER:5","kn"},
            {"10 ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","TIMER:10","kn"},
            {"೧೭೯ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","TIMER:179","kn"},
            {"೧೮೦ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","TIMER:180","kn"},
            {"൧ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","TIMER:1","ml"},
            {"൨ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","TIMER:2","ml"},
            {"൫ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","TIMER:5","ml"},
            {"10 മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","TIMER:10","ml"},
            {"൧൭൯ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","TIMER:179","ml"},
            {"൧൮൦ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","TIMER:180","ml"}};
        for(String[] sample:kannadaMalayalamTimers){
            check(sample[0],sample[1]);
            if(!LanguageEngine.detect(sample[0],"Auto").equals(sample[2]))
                throw new AssertionError("Kannada/Malayalam exact numeric timer evidence");
            RequestRouter.Decision review=RequestRouter.plan(sample[0],false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
            RequestRouter.Decision external=RequestRouter.plan(sample[0],true,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(review.route!=RequestRouter.Route.ACTION_REVIEW
                ||ActionApproval.canRemember(review.command,review.directAction,false)
                ||external.route!=RequestRouter.Route.CLOUD_ANALYSIS)
                throw new AssertionError("Kannada/Malayalam timer requires review and external isolation");
        }
        for(String rejected:new String[]{
            "೦ ನಿಮಿಷಕ್ಕೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","೧೮೧ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ",
            "1000 ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","-೫ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ",
            "೫ ಸೆಕೆಂಡುಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","೧ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ",
            "೫ ನಿಮಿಷಕ್ಕೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","೫ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಬೇಡಿ",
            "೫ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ; ಕ್ಯಾಮೆರಾ ತೆರೆಯಿರಿ",
            "ಐದು ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","೫ ನಿಮಿಷಗಳಿಗೆ",
            "൦ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","൧൮൧ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക",
            "1000 മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","-൫ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക",
            "൫ സെക്കൻഡ് ടൈമർ സെറ്റ് ചെയ്യുക","൫ മിനിറ്റുകൾ ടൈമർ സെറ്റ് ചെയ്യുക",
            "൫ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യരുത്","൫ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക; ക്യാമറ തുറക്കൂ",
            "അഞ്ച് മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","൫ മിനിറ്റ്"}){
            check(rejected,"UNKNOWN:0");
        }
        if(!LanguageEngine.detect("೫ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ","English").equals("English")
            ||!LanguageEngine.detect("൫ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക","Hindi").equals("Hindi"))
            throw new AssertionError("Kannada/Malayalam evidence cannot override supplied language");
        if(!Command.parse("Search for ೫ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ").arg.equals("೫ ನಿಮಿಷಗಳಿಗೆ ಟೈಮರ್ ಸೆಟ್ ಮಾಡಿ")
            ||!Command.parse("SMS 5550100: ൫ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക").body.equals("൫ മിനിറ്റ് ടൈമർ സെറ്റ് ചെയ്യുക"))
            throw new AssertionError("Kannada/Malayalam timer grammar must leave literal payloads unchanged");
        String[][] gujaratiPunjabiTimers={
            {"૧ મિનિટ માટે ટાઈમર સેટ કરો","TIMER:1","gu"},
            {"૨ મિનિટ માટે ટાઈમર સેટ કરો","TIMER:2","gu"},
            {"૫ મિનિટ માટે ટાઈમર સેટ કરો","TIMER:5","gu"},
            {"10 મિનિટ માટે ટાઈમર સેટ કરો","TIMER:10","gu"},
            {"૧૭૯ મિનિટ માટે ટાઈમર સેટ કરો","TIMER:179","gu"},
            {"૧૮૦ મિનિટ માટે ટાઈમર સેટ કરો","TIMER:180","gu"},
            {"੧ ਮਿੰਟ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","TIMER:1","pa"},
            {"੨ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","TIMER:2","pa"},
            {"੫ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","TIMER:5","pa"},
            {"10 ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","TIMER:10","pa"},
            {"੧੭੯ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","TIMER:179","pa"},
            {"੧੮੦ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","TIMER:180","pa"}};
        for(String[] sample:gujaratiPunjabiTimers){
            check(sample[0],sample[1]);
            if(!LanguageEngine.detect(sample[0],"Auto").equals(sample[2]))
                throw new AssertionError("Gujarati/Punjabi exact numeric timer evidence");
            RequestRouter.Decision review=RequestRouter.plan(sample[0],false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
            RequestRouter.Decision external=RequestRouter.plan(sample[0],true,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(review.route!=RequestRouter.Route.ACTION_REVIEW
                ||ActionApproval.canRemember(review.command,review.directAction,false)
                ||external.route!=RequestRouter.Route.CLOUD_ANALYSIS)
                throw new AssertionError("Gujarati/Punjabi timer requires review and external isolation");
        }
        for(String rejected:new String[]{
            "૦ મિનિટ માટે ટાઈમર સેટ કરો","૧૮૧ મિનિટ માટે ટાઈમર સેટ કરો",
            "1000 મિનિટ માટે ટાઈમર સેટ કરો","-૫ મિનિટ માટે ટાઈમર સેટ કરો",
            "૫ સેકન્ડ માટે ટાઈમર સેટ કરો","૫ મિનિટ માટે ટાઈમર સેટ ન કરો",
            "૫ મિનિટ માટે ટાઈમર સેટ કરો; કેમેરા ખોલો",
            "પાંચ મિનિટ માટે ટાઈમર સેટ કરો","૫ મિનિટ માટે",
            "੦ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","੧੮੧ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ",
            "1000 ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","-੫ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ",
            "੫ ਸਕਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","੧ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ",
            "੫ ਮਿੰਟ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","੫ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਨਾ ਕਰੋ",
            "੫ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ; ਕੈਮਰਾ ਖੋਲ੍ਹੋ",
            "ਪੰਜ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","੫ ਮਿੰਟਾਂ ਲਈ"}){
            check(rejected,"UNKNOWN:0");
        }
        if(!LanguageEngine.detect("૫ મિનિટ માટે ટાઈમર સેટ કરો","Hindi").equals("Hindi")
            ||!LanguageEngine.detect("੫ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ","English").equals("English"))
            throw new AssertionError("Gujarati/Punjabi evidence cannot override supplied language");
        if(!Command.parse("Search for ૫ મિનિટ માટે ટાઈમર સેટ કરો").arg.equals("૫ મિનિટ માટે ટાઈમર સેટ કરો")
            ||!Command.parse("SMS 5550100: ੫ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ").body.equals("੫ ਮਿੰਟਾਂ ਲਈ ਟਾਈਮਰ ਸੈੱਟ ਕਰੋ"))
            throw new AssertionError("Gujarati/Punjabi timer grammar must leave literal payloads unchanged");
        String[][] urduOdiaAssameseTimers={
            {"۱ منٹ کے لیے ٹائمر سیٹ کریں","TIMER:1","ur"},
            {"۲ منٹ کے لیے ٹائمر سیٹ کریں","TIMER:2","ur"},
            {"۵ منٹ کے لیے ٹائمر سیٹ کریں","TIMER:5","ur"},
            {"10 منٹ کے لیے ٹائمر سیٹ کریں","TIMER:10","ur"},
            {"۱۷۹ منٹ کے لیے ٹائمر سیٹ کریں","TIMER:179","ur"},
            {"۱۸۰ منٹ کے لیے ٹائمر سیٹ کریں","TIMER:180","ur"},
            {"ٹائمر کو ٥ منٹ کے لیے سیٹ کریں۔","TIMER:5","ur"},
            {"୧ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର","TIMER:1","or"},
            {"୨ ମିନିଟ୍ ପାଇଁ ଟାଇମର ସେଟ କରନ୍ତୁ","TIMER:2","or"},
            {"୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର","TIMER:5","or"},
            {"10 ମିନିଟ୍ ପାଇଁ ଟାଇମର ସେଟ କରନ୍ତୁ","TIMER:10","or"},
            {"୧୭୯ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର","TIMER:179","or"},
            {"୧୮୦ ମିନିଟ୍ ପାଇଁ ଟାଇମର ସେଟ କରନ୍ତୁ","TIMER:180","or"},
            {"১ মিনিটৰ বাবে টাইমাৰ ছেট কৰক","TIMER:1","as"},
            {"২ মিনিটৰ বাবে টাইমাৰ ছেট কৰক","TIMER:2","as"},
            {"৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক","TIMER:5","as"},
            {"10 মিনিটৰ বাবে টাইমাৰ ছেট কৰক","TIMER:10","as"},
            {"১৭৯ মিনিটৰ বাবে টাইমাৰ ছেট কৰক","TIMER:179","as"},
            {"১৮০ মিনিটৰ বাবে টাইমাৰ ছেট কৰক।","TIMER:180","as"}};
        for(String[] sample:urduOdiaAssameseTimers){
            check(sample[0],sample[1]);
            if(!LanguageEngine.detect(sample[0],"Auto").equals(sample[2]))
                throw new AssertionError("Urdu/Odia/Assamese exact numeric timer evidence");
            RequestRouter.Decision review=RequestRouter.plan(sample[0],false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
            RequestRouter.Decision external=RequestRouter.plan(sample[0],true,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(review.route!=RequestRouter.Route.ACTION_REVIEW
                ||ActionApproval.canRemember(review.command,review.directAction,false)
                ||external.route!=RequestRouter.Route.CLOUD_ANALYSIS)
                throw new AssertionError("Urdu/Odia/Assamese timer requires review and external isolation");
        }
        for(String rejected:new String[]{
            "۰ منٹ کے لیے ٹائمر سیٹ کریں","۱۸۱ منٹ کے لیے ٹائمر سیٹ کریں","1000 منٹ کے لیے ٹائمر سیٹ کریں",
            "-۵ منٹ کے لیے ٹائمر سیٹ کریں","۵ سیکنڈ کے لیے ٹائمر سیٹ کریں","ٹائمر کو ۱۸۱ منٹ کے لیے سیٹ کریں",
            "۵ منٹ کے لیے ٹائمر سیٹ نہ کریں","ٹائمر کو ۰ منٹ کے لیے سیٹ کریں",
            "۵ منٹ کے لیے ٹائمر سیٹ کریں؛ کیمرہ کھولیں","۵ منٹ کے لیے ٹائمر سیٹ کریں اور کیمرہ کھولیں",
            "پانچ منٹ کے لیے ٹائمر سیٹ کریں","۵ منٹ کے لیے","۵ منٹ کے لیے ٹائمر سیٹ کریں؟",
            "میں نے ۵ منٹ کے لیے ٹائمر سیٹ کیا","کیا ۵ منٹ کے لیے ٹائمر سیٹ کریں گے",
            "مجھے لگتا ہے ۵ منٹ کے لیے ٹائمر سیٹ کریں",
            "୦ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର","୧୮୧ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର",
            "1000 ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର","-୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର",
            "୫ ସେକେଣ୍ଡ ପାଇଁ ଟାଇମର ସେଟ କର","୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର ନାହିଁ",
            "୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର; କ୍ୟାମେରା ଖୋଲନ୍ତୁ",
            "ପାଞ୍ଚ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର","୫ ମିନିଟ ପାଇଁ",
            "୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର?","ମୁଁ ୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କରିଛି",
            "କେମିତି ୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କରିବି","୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର ଏବଂ କ୍ୟାମେରା ଖୋଲ",
            "০ মিনিটৰ বাবে টাইমাৰ ছেট কৰক","১৮১ মিনিটৰ বাবে টাইমাৰ ছেট কৰক",
            "1000 মিনিটৰ বাবে টাইমাৰ ছেট কৰক","-৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক",
            "৫ ছেকেণ্ডৰ বাবে টাইমাৰ ছেট কৰক","৫ মিনিটৰ বাবে টাইমাৰ ছেট নকৰিব",
            "৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক; কেমেৰা খোলক",
            "পাঁচ মিনিটৰ বাবে টাইমাৰ ছেট কৰক","৫ মিনিটৰ বাবে","৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক?",
            "মই ৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰিছোঁ","কেনেকৈ ৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰিম",
            "৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক আৰু কেমেৰা খোলক"}){
            check(rejected,"UNKNOWN:0");
        }
        if(!LanguageEngine.detect("۵ منٹ کے لیے ٹائمر سیٹ کریں","ar").equals("ar")
            ||!LanguageEngine.detect("୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର","Hindi").equals("Hindi")
            ||!LanguageEngine.detect("৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক","bn").equals("bn"))
            throw new AssertionError("Urdu/Odia/Assamese evidence cannot override supplied language");
        if(!Command.parse("Search for ۵ منٹ کے لیے ٹائمر سیٹ کریں").arg.equals("۵ منٹ کے لیے ٹائمر سیٹ کریں")
            ||!Command.parse("Search for ୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର").arg.equals("୫ ମିନିଟ ପାଇଁ ଟାଇମର ସେଟ କର")
            ||!Command.parse("SMS 5550100: ৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক").body.equals("৫ মিনিটৰ বাবে টাইমাৰ ছেট কৰক"))
            throw new AssertionError("Urdu/Odia/Assamese timer grammar must leave literal payloads unchanged");
        if(!LanguageEngine.detect("५ मिनिटांचा टायमर सेट करा","Hindi").equals("Hindi")
            ||!LanguageEngine.detect("৫ মিনিটের জন্য টাইমার সেট করো","as").equals("as"))
            throw new AssertionError("native timer evidence must not override supplied preferences");
        if(!Command.parse("Search for ৫ মিনিটের জন্য একটি টাইমার সেট করো").arg.equals("৫ মিনিটের জন্য একটি টাইমার সেট করো")
            ||!Command.parse("SMS 5550100: ५ मिनिटांचा टायमर सेट करा").body.equals("५ मिनिटांचा टायमर सेट करा"))
            throw new AssertionError("native numeric grammar cannot rewrite literal payloads");
        check("કેમેરા ખોલો and call","UNKNOWN:0");
        check("wifi ki settings kholo","WIFI:0");
        check("वाई-फ़ाई सेटिंग्स खोलें","WIFI:0");
        check("phone settings kholo","SETTINGS:0");
        check("Abre la calculadora","CALCULATOR:0");
        check("abre los ajustes","SETTINGS:0");
        check("temporizador de 5 minutos","TIMER:5");
        String[] spanishWords={"un","dos","tres","cuatro","cinco","seis","siete","ocho","nueve","diez"};
        String[] frenchWords={"une","deux","trois","quatre","cinq","six","sept","huit","neuf","dix"};
        String[] portugueseWords={"um","dois","três","quatro","cinco","seis","sete","oito","nove","dez"};
        for(int i=0;i<10;i++){
            String expected="TIMER:"+(i+1);
            check("temporizador de "+spanishWords[i]+(i==0?" minuto":" minutos"),expected);
            check("minuteur "+(i==0?"d’":"de ")+frenchWords[i]+(i==0?" minute":" minutes"),expected);
            check("temporizador de "+portugueseWords[i]+(i==0?" minuto":" minutos"),expected);
        }
        check("minuteur d'une minute","TIMER:1");
        check("minuteur une minute","TIMER:1");
        check("temporizador un minuto","TIMER:1");
        check("temporizador um minuto","TIMER:1");
        check("temporizador três minutos","TIMER:3");
        for(String unknown:new String[]{"no temporizador de cinco minutos","não temporizador de cinco minutos",
            "ne lance pas le minuteur de cinq minutes","temporizador de cinco segundos",
            "minuteur de cinq secondes","temporizador de dois segundos","temporizador de cero minutos",
            "temporizador de menos cinco minutos","minuteur de onze minutes","temporizador de onze minutos",
            "temporizador de cinco minutos; abre la cámara","minuteur de cinq minutes et ouvre la calculatrice",
            "temporizador de dois minutos e abra a câmera","temporizador de um minutos","temporizador de un minutos",
            "minuteur d’une minutes","minuteur de une minute","temporizador de dos minuto",
            "temporizador de dois minuto","minuteur de deux minute","cinco minutos","十一分のタイマー"}){
            check(unknown,"UNKNOWN:0");
        }
        if(!LanguageEngine.detect("temporizador de cinco minutos","Auto").equals("Auto")
            || !LanguageEngine.detect("temporizador de seis minutos","Auto").equals("Auto")
            || !LanguageEngine.detect("temporizador de cinco minutos","es").equals("es")
            || !LanguageEngine.detect("temporizador de cinco minutos","pt").equals("pt")
            || !LanguageEngine.detect("temporizador de cinco minutos","fr").equals("Auto")
            || !LanguageEngine.detect("temporizador de dois minutos","Auto").equals("pt")
            || !LanguageEngine.detect("temporizador de dos minutos","Auto").equals("es")
            || !LanguageEngine.detect("minuteur de cinq minutes","Auto").equals("fr"))
            throw new AssertionError("global word timer language ambiguity");
        if(!Command.parse("busca temporizador de cinco minutos").arg.equals("temporizador de cinco minutos")
            || !Command.parse("SMS 5550100: minuteur de cinq minutes").body.equals("minuteur de cinq minutes"))
            throw new AssertionError("global timer number words must not rewrite text payloads");
        RequestRouter.Decision globalSpoken=RequestRouter.plan("minuteur de cinq minutes",false,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
        if(globalSpoken.route!=RequestRouter.Route.ACTION_REVIEW||globalSpoken.command.value!=5
            ||ActionApproval.canRemember(globalSpoken.command,globalSpoken.directAction,false))
            throw new AssertionError("global word timer still requires per-request action review");
        RequestRouter.Decision externalGlobalSpoken=RequestRouter.plan("minuteur de cinq minutes",true,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
        if(externalGlobalSpoken.route!=RequestRouter.Route.CLOUD_ANALYSIS)
            throw new AssertionError("shared global timer phrase remains analysis only");
        check("busca Museo del Prado","SEARCH:0");
        check("ouvre la calculatrice","CALCULATOR:0");
        check("minuteur de 7 minutes","TIMER:7");
        check("carte de Lyon","MAP:0");
        check("öffne die einstellungen","SETTINGS:0");
        check("timer für 8 minuten","TIMER:8");
        check("suche nach Café Berlin","SEARCH:0");
        check("abra a câmera","CAMERA:0");
        check("temporizador de 12 minutos","TIMER:12");
        check("pesquise por Museu do Amanhã","SEARCH:0");
        check("افتح الإعدادات","SETTINGS:0");
        check("مؤقت لمدة ٥ دقائق","TIMER:5");
        check("خريطة القاهرة","MAP:0");
        check("buka kalkulator","CALCULATOR:0");
        check("timer 9 menit","TIMER:9");
        String[] germanWords={"eine","zwei","drei","vier","fünf","sechs","sieben","acht","neun","zehn"};
        String[] indonesianWords={"satu","dua","tiga","empat","lima","enam","tujuh","delapan","sembilan","sepuluh"};
        for(int i=0;i<10;i++){
            String expected="TIMER:"+(i+1),germanDuration=germanWords[i]+(i==0?" Minute":" Minuten");
            check("Timer für "+germanDuration,expected);
            check("Stelle einen Timer für "+germanDuration,expected);
            check("timer "+indonesianWords[i]+" menit",expected);
            check("setel timer selama "+indonesianWords[i]+" menit",expected);
        }
        check("Timer eine Minute","TIMER:1");
        check("timer selama lima menit","TIMER:5");
        for(String rejected:new String[]{"Timer für ein Minute","Timer für eins Minute",
            "Timer für eine Minuten","Timer für zwei Minute","Timer für fünf Sekunden",
            "Timer für null Minuten","Timer für minus fünf Minuten","Timer für elf Minuten",
            "nicht Timer für fünf Minuten","Stelle keinen Timer für fünf Minuten",
            "Timer für fünf Minuten und öffne die Kamera","Timer für fünf Minuten; abbrechen",
            "timer nol menit","timer sebelas menit","timer minus lima menit","timer dua detik",
            "jangan setel timer selama lima menit","setel timer selama lima menit; buka kamera",
            "timer dua menit-menit","setel timer selama","lima menit"}){
            check(rejected,"UNKNOWN:0");
        }
        if(!LanguageEngine.detect("Timer für fünf Minuten","Auto").equals("de")
            || !LanguageEngine.detect("setel timer selama lima menit","Auto").equals("id")
            || !LanguageEngine.detect("temporizador de cinco minutos","Auto").equals("Auto"))
            throw new AssertionError("German and Indonesian timer evidence must remain exact");
        if(!Command.parse("suche nach Timer für fünf Minuten").arg.equals("Timer für fünf Minuten")
            || !Command.parse("cari timer lima menit").arg.equals("timer lima menit")
            || !Command.parse("SMS 5550100: Timer für fünf Minuten").body.equals("Timer für fünf Minuten"))
            throw new AssertionError("German and Indonesian timer words cannot rewrite literal payloads");
        for(String phrase:new String[]{"Timer für fünf Minuten","setel timer selama lima menit"}){
            RequestRouter.Decision reviewed=RequestRouter.plan(phrase,false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
            RequestRouter.Decision shared=RequestRouter.plan(phrase,true,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(reviewed.route!=RequestRouter.Route.ACTION_REVIEW||reviewed.command.value!=5
                ||ActionApproval.canRemember(reviewed.command,reviewed.directAction,false)
                ||shared.route!=RequestRouter.Route.CLOUD_ANALYSIS)
                throw new AssertionError("number-word timer still requires explicit review");
        }
        check("cari Jakarta","SEARCH:0");
        check("設定を開く","SETTINGS:0");
        check("５分のタイマー","TIMER:5");
        String[] japaneseWords={"一","二","三","四","五","六","七","八","九","十"};
        String[] arabicDurations={"دقيقة واحدة","دقيقتين","ثلاث دقائق","أربع دقائق","خمس دقائق",
            "ست دقائق","سبع دقائق","ثماني دقائق","تسع دقائق","عشر دقائق"};
        for(int i=0;i<10;i++){
            String expected="TIMER:"+(i+1);
            check(japaneseWords[i]+"分のタイマー",expected);
            check(japaneseWords[i]+"分間のタイマーをセットして",expected);
            check("مؤقت لمدة "+arabicDurations[i],expected);
            check("اضبط المؤقت على "+arabicDurations[i],expected);
        }
        check("五分タイマーをセット","TIMER:5");
        check("اضبط المؤقت لمدة دقيقتين","TIMER:2");
        for(String rejected:new String[]{
            "零分のタイマー","十一分のタイマー","五秒のタイマー","ごふんのタイマー",
            "五分のタイマーをセットしないで","五分のタイマー、カメラを開く","五分",
            "مؤقت لمدة صفر دقائق","مؤقت لمدة إحدى عشرة دقيقة","مؤقت لمدة خمس ثوان",
            "لا تضبط المؤقت لمدة خمس دقائق","اضبط المؤقت على دقيقتان","مؤقت لمدة اثنتان دقيقة",
            "مؤقت لمدة خمسة دقائق","مؤقت لمدة ثلاث دقيقة","مؤقت لمدة ثمانية دقائق",
            "مؤقت لمدة دقيقة اثنتين","مؤقت لمدة خمس دقائق؛افتح الكاميرا","خمس دقائق"}){
            check(rejected,"UNKNOWN:0");
        }
        if(!LanguageEngine.detect("五分のタイマー","Auto").equals("ja")
            || !LanguageEngine.detect("مؤقت لمدة خمس دقائق","Auto").equals("ar")
            || !LanguageEngine.detect("temporizador de cinco minutos","Auto").equals("Auto"))
            throw new AssertionError("exact timer language evidence and shared Romance ambiguity");
        if(!Command.parse("五分のタイマーを検索").arg.equals("五分のタイマー")
            || !Command.parse("ابحث عن مؤقت لمدة خمس دقائق").arg.equals("مؤقت لمدة خمس دقائق")
            || !Command.parse("SMS 5550100: مؤقت لمدة خمس دقائق").body.equals("مؤقت لمدة خمس دقائق"))
            throw new AssertionError("Japanese/Arabic number words must not rewrite query or SMS text");
        for(String phrase:new String[]{"五分のタイマー","مؤقت لمدة خمس دقائق"}){
            RequestRouter.Decision directTimer=RequestRouter.plan(phrase,false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
            RequestRouter.Decision sharedTimer=RequestRouter.plan(phrase,true,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(directTimer.route!=RequestRouter.Route.ACTION_REVIEW||directTimer.command.value!=5
                ||ActionApproval.canRemember(directTimer.command,directTimer.directAction,false)
                ||sharedTimer.route!=RequestRouter.Route.CLOUD_ANALYSIS)
                throw new AssertionError("Japanese/Arabic timer must keep per-request review and external isolation");
        }
        check("東京の地図","MAP:0");
        check("no abras la calculadora","UNKNOWN:0");
        check("minuteur de 181 minutes","UNKNOWN:0");
        check("مؤقت لمدة ٠ دقائق","UNKNOWN:0");
        check("buka kamera lalu kirim sms","UNKNOWN:0");
        check("Hey\u00a0Phonei,\u202fabre\u00a0la calculadora！","CALCULATOR:0");
        check("timer \ud835\udfdd min","TIMER:5");
        check("３分のタイマー。","TIMER:3");
        check("افتح\u00a0الإعدادات","SETTINGS:0");
        check("東京を検索。","SEARCH:0");
        check("suche\u00a0nach\u202fCafe\u0301 de Paris?","SEARCH:0");
        check("directions\u00a0to\u202fNew Delhi","MAP:0");
        check("Hey Phonei, search\u00a0for\u202fCafé du Monde!","SEARCH:0");
        check("pesquise\u202fpor\u00a0Museu do Amanhã","SEARCH:0");
        for(String unsafe:new String[]{"suche nach","pesquise por","search for","busca\u202f","don't open camera",
            "n’ouvre pas la calculatrice","öffne die kamera nicht","não abra a câmera",
            "لا تفتح الكاميرا","カメラを開かないで。","abre la cámara y abre los ajustes"})
            check(unsafe,"UNKNOWN:0");
        for(String compound:new String[]{
            "search for cafés; open camera","map Delhi; abre la cámara","search for cafés\nOpen calculator",
            "search for Delhi；settings","search for القاهرة؛افتح الإعدادات","カメラを開いて、東京を検索",
            "東京を検索。設定を開く","search cats\u2028open calculator","Search cats; not a command; open camera"})
            check(compound,"UNKNOWN:0");
        for(String literal:new String[]{
            "Search for cats and open camera reviews","Search for cats; dogs","東京、京都を検索",
            "Search for \"cats; open camera\"","Search for café; opening hours","Search Open camera"})
            check(literal,"SEARCH:0");
        check("SMS 9876543210: Arrive at 5; open camera","SMS:0");
        check("Open https://example.org/a;camera?q=open%20calculator","URL:0");
        if(!Command.parse("Search for cats; dogs").arg.equals("cats; dogs")
            || !Command.parse("東京、京都を検索").arg.equals("東京、京都")
            || !Command.parse("SMS 9876543210: Arrive at 5; open camera").body.equals("Arrive at 5; open camera")
            || !Command.parse("Open https://example.org/a;camera?q=open%20calculator").arg.equals("https://example.org/a;camera?q=open%20calculator"))
            throw new AssertionError("compound guards must preserve valid literal payloads");
        RequestRouter.Decision compoundPlan=RequestRouter.plan("search cats; abre la cámara",false,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
        if(compoundPlan.route!=RequestRouter.Route.OFFLINE_ONLY)
            throw new AssertionError("compound request must not become a partial local action");
        if(!Command.parse("suche\u00a0nach\u202fCafe\u0301 de Paris?").arg.equals("Cafe\u0301 de Paris?")
            || !Command.parse("東京を検索。").arg.equals("東京")
            || !Command.parse("Search for for").arg.equals("for")
            || !Command.parse("Hey Phonei, search\u00a0for\u202fCafé du Monde!").arg.equals("Café du Monde!"))
            throw new AssertionError("Unicode command syntax must not rewrite payloads");
        if(!LanguageEngine.detect("temporizador de 5 minutos","es-419").equals("es")
            || !LanguageEngine.detect("temporizador de 5 minutos","pt-PT").equals("pt")
            || !LanguageEngine.detect("temporizador de 5 minutos","fr").equals("Auto"))
            throw new AssertionError("shared syntax only uses a matching language preference");
        if(!LanguageEngine.detect("こんにちは東京","Auto").equals("ja")
            || !LanguageEngine.detect("東京","Auto").equals("Auto")
            || !LanguageEngine.detect("What does こんにちは mean?","Auto").equals("English")
            || !LanguageEngine.detect("かきあ अआइ","Auto").equals("Auto")
            || !LanguageEngine.detect("مرحبا","ar-SA").equals("ar")
            || !LanguageEngine.detect("مجھے بتائیں","ar").equals("ur"))
            throw new AssertionError("script evidence must be sufficient to infer a language");
        if(!LanguageEngine.canonical("es-419").equals("es")
            || !LanguageEngine.canonical("in-ID").equals("id")
            || !LanguageEngine.canonical("es-?!").equals("Auto")
            || !LanguageEngine.canonical("ko-KR").equals("Auto"))
            throw new AssertionError("only well-formed supported locale tags can select a preference");
        if(!Command.parse("pesquise por Museu do Amanhã").arg.equals("Museu do Amanhã"))
            throw new AssertionError("global search preserves typed query");
        if(!LanguageEngine.detect("abre los ajustes","English").equals("es")
            || !LanguageEngine.detect("temporizador de 5 minutos","Auto").equals("Auto")
            || !LanguageEngine.speechTag("ja").equals("ja-JP")) throw new AssertionError("global locale routing");
        if(Command.safeCloudCandidate("mi contraseña es privada")
            || Command.safeCloudCandidate("パスワードは秘密")) throw new AssertionError("global secret filter");
        if(!LanguageEngine.detect("hola amigos","Auto").equals("Auto"))throw new AssertionError("ambiguous Latin script");
        String ambiguousVote=LanguageEngine.detect("temporizador de 5 minutos","Auto");
        if(!PreferenceProfile.add("",ambiguousVote,PreferenceProfile.LANGUAGES).isEmpty())
            throw new AssertionError("ambiguous language does not enter the local preference profile");
        RequestRouter.Decision globalPlan=RequestRouter.plan("Hey Phonei, abre la cámara。",false,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),true,false);
        if(globalPlan.route!=RequestRouter.Route.ACTION_REVIEW||globalPlan.command.kind!=Command.Kind.CAMERA)
            throw new AssertionError("global local action still goes through review");
        if(Command.safeCloudCandidate("mon mot\u00a0de passe est privé"))
            throw new AssertionError("Unicode command spaces must not bypass private input filtering");
        for(String confidential:new String[]{
            "pass\u200bword: TEST_ONLY","ｐａｓｓｗｏｒｄ: TEST_ONLY","API key: TEST_ONLY",
            "Bearer TEST_ONLY_NOT_A_TOKEN","session-id: TEST_ONLY","P.I.N.: TEST_ONLY",
            "123.456","123\u200b456","१२३/४५६","पा\u200dसवर्ड TEST_ONLY","Authorization: TEST_ONLY",
            "refresh_token: TEST_ONLY","private key: TEST_ONLY","api\u2060key: TEST_ONLY",
            "123.45\u200c6","OTP TEST_ONLY","ｐｉｎ TEST_ONLY"}){
            if(Command.safeCloudCandidate(confidential))
                throw new AssertionError("privacy fixture was considered cloud-safe");
            RequestRouter.Decision decision=RequestRouter.plan(confidential,false,
                java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
            if(decision.route!=RequestRouter.Route.PRIVATE_BLOCK)
                throw new AssertionError("privacy fixture must not reach cloud review");
        }
        for(String normal:new String[]{"مرحبا كيف حالك","שלום עולם","क्\u200dषेत्र","Explain black holes",
            "bearer bonds overview","A \u2067עברית\u2069 phrase","What time is 12:34:56?","how to classify café"}){
            if(!Command.safeCloudCandidate(normal))throw new AssertionError("ordinary privacy-safe text was blocked");
        }
        for(String visuallyUnsafe:new String[]{"Search for A\u202eBC\u202c",
            "SMS 5550100: A\u202eBC\u202c","Open https://example.org/a\u202eb\u202c",
            "Read https://example.org/a\u202ab\u202c","Search for \u2066abc",
            "Search for abc\u2069","Search for \u2066a\nb\u2069","Search for \ud800","Search hello"+((char)7)}){
            check(visuallyUnsafe,"UNKNOWN:0");
            if(Command.safeCloudCandidate(visuallyUnsafe))throw new AssertionError("unsafe review control reached cloud");
            for(boolean external:new boolean[]{false,true}){
                RequestRouter.Decision decision=RequestRouter.plan(visuallyUnsafe,external,
                    java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
                if(decision.route!=RequestRouter.Route.PRIVATE_BLOCK)
                    throw new AssertionError("unsafe control reached a handoff");
            }
        }
        if(Command.safeWebUrl("https://example.org/a\u202eb\u202c"))
            throw new AssertionError("direct URL validation must reject unsafe bidi controls");
        check("ｏｐｅｎ camera","UNKNOWN:0");
        check("oрen camera","UNKNOWN:0"); // Cyrillic 'р', not Latin 'p'.
        if(!Command.parse("Search for क्\u200dषेत्र").arg.equals("क्\u200dषेत्र")
            || !Command.parse("Search for \u2067עברית\u2069").arg.equals("\u2067עברית\u2069")
            || !Command.parse("SMS 5550100: नमस्ते 👩‍💻").body.equals("नमस्ते 👩‍💻"))
            throw new AssertionError("privacy inspection must not rewrite literal native-script or emoji payloads");
        RequestRouter.Decision safeQuery=RequestRouter.plan("Search for café",false,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
        if(safeQuery.route!=RequestRouter.Route.ACTION_REVIEW)
            throw new AssertionError("ordinary browser handoff still requires review");
        RequestRouter.Decision safeExternal=RequestRouter.plan("Search for café",true,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
        if(safeExternal.route!=RequestRouter.Route.CLOUD_ANALYSIS)
            throw new AssertionError("external command-like text still remains analysis-only");
        String observedHinglish="";
        for(String phrase:new String[]{"calculator kholo","camera kholo","wifi ki settings kholo",
            "paanch minute ka timer lagao","Hey Phonei, Calculator kholo"}){
            if(!LanguageEngine.detect(phrase,"Auto").equals("Hinglish")
                    || !Command.reusable(Command.parse(phrase)))
                throw new AssertionError("exact recognized Hinglish command should inform Auto: "+phrase);
            observedHinglish=PreferenceProfile.add(observedHinglish,
                LanguageEngine.detect(phrase,"Auto"),PreferenceProfile.LANGUAGES);
        }
        if(!PreferenceProfile.winner(observedHinglish,PreferenceProfile.LANGUAGES).equals("Hinglish")
            || !LanguageEngine.detect("calculator kholo","English").equals("English")
            || !LanguageEngine.detect("camera kholo","fr").equals("fr")
            || !LanguageEngine.detect("Open camera","Auto").equals("English"))
            throw new AssertionError("one-cue inference must respect explicit fallback and local learning");
        for(String text:new String[]{"kholo","tell me what kholo means","Search for kholo",
            "open https://example.org/kholo","SMS 5550100: kholo","Map kholo",
            "camera mat kholo","camera and calculator kholo","search cats; camera kholo",
            "Hey Phonei, Hey Phonei, calculator kholo"}){
            if(LanguageEngine.detect(text,"Auto").equals("Hinglish"))
                throw new AssertionError("new single-cue inference must not interpret unrecognized commands or payloads");
        }
        RequestRouter.Decision untrustedHinglish=RequestRouter.plan("calculator kholo",true,
            java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),false,true);
        if(untrustedHinglish.route!=RequestRouter.Route.CLOUD_ANALYSIS)
            throw new AssertionError("Hinglish shared text stays analysis-only");
        String votes="";
        for(int i=0;i<3;i++)votes=PreferenceProfile.add(votes,"Hinglish",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(votes,PreferenceProfile.LANGUAGES).equals("Hinglish"))throw new AssertionError("preference confidence");
        votes=PreferenceProfile.add(votes,"private raw text",PreferenceProfile.LANGUAGES);
        if(votes.contains("private"))throw new AssertionError("preference whitelist");
        for(int i=0;i<12;i++)votes=PreferenceProfile.add(votes,"ta",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(votes,PreferenceProfile.LANGUAGES).equals("ta")||votes.split(",").length!=12)throw new AssertionError("preference recency");
        String correction="";
        for(int i=0;i<12;i++)correction=PreferenceProfile.add(correction,"Hinglish",PreferenceProfile.LANGUAGES);
        for(int i=0;i<2;i++)correction=PreferenceProfile.add(correction,"English",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(correction,PreferenceProfile.LANGUAGES).equals("Hinglish"))
            throw new AssertionError("two contrary observations must not discard established preference");
        String mixedCorrection=PreferenceProfile.add(correction,"ta",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(mixedCorrection,PreferenceProfile.LANGUAGES).equals("Hinglish"))
            throw new AssertionError("mixed recent language usage does not establish a correction");
        correction=PreferenceProfile.add(correction,"English",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(correction,PreferenceProfile.LANGUAGES).isEmpty())
            throw new AssertionError("three repeated contrary votes must withdraw stale preference");
        if(!PreferenceProfile.winner(PreferenceProfile.add(correction,"ta",PreferenceProfile.LANGUAGES),PreferenceProfile.LANGUAGES).isEmpty())
            throw new AssertionError("new mixed usage must not revive a stale withdrawn preference");
        if(!PreferenceProfile.winner(PreferenceProfile.add(correction,"Hinglish",PreferenceProfile.LANGUAGES),PreferenceProfile.LANGUAGES).equals("Hinglish"))
            throw new AssertionError("fresh confirming evidence may restore a still-confident old preference");
        String unchangedCorrection=PreferenceProfile.add(correction,"Auto",PreferenceProfile.LANGUAGES);
        if(!unchangedCorrection.equals(correction)
            ||!PreferenceProfile.add(correction,"synthetic non-label",PreferenceProfile.LANGUAGES).equals(correction))
            throw new AssertionError("ambiguous/unaccepted text must not affect correction votes");
        correction=PreferenceProfile.add(correction,"English",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(correction,PreferenceProfile.LANGUAGES).isEmpty())
            throw new AssertionError("do not prematurely promote alternative preference");
        for(int i=0;i<4;i++)correction=PreferenceProfile.add(correction,"English",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(correction,PreferenceProfile.LANGUAGES).equals("English"))
            throw new AssertionError("alternative language becomes learned only at normal confidence");
        if(!PreferenceProfile.winner("",PreferenceProfile.LANGUAGES).isEmpty()
            ||!PreferenceProfile.winner(null,PreferenceProfile.LANGUAGES).isEmpty()
            ||!PreferenceProfile.winner(PreferenceProfile.add("","English",PreferenceProfile.LANGUAGES),PreferenceProfile.LANGUAGES).isEmpty())
            throw new AssertionError("empty/forgotten profile must not revive old preference");
        java.util.Set<String> shortcutLabels=PreferenceProfile.SHORTCUTS.keySet();
        String shortcutCorrection="";
        for(int i=0;i<12;i++)shortcutCorrection=PreferenceProfile.add(shortcutCorrection,"WIFI",shortcutLabels);
        for(int i=0;i<3;i++)shortcutCorrection=PreferenceProfile.add(shortcutCorrection,"CALCULATOR",shortcutLabels);
        if(!PreferenceProfile.winner(shortcutCorrection,shortcutLabels).isEmpty())
            throw new AssertionError("stale action shortcut withdrawn after recent correction");
        float[] acousticA=WakeFeatures.encode(tone(450),16000),acousticB=WakeFeatures.encode(tone(1550),16000);
        if(acousticA==null||acousticB==null||!WakeFeatures.matches(acousticA,new float[][]{acousticA,acousticA,acousticB})
            ||WakeFeatures.matches(acousticB,new float[][]{acousticA,acousticA,acousticA})
            ||WakeFeatures.encode(new short[16000],16000)!=null)throw new AssertionError("wake feature fixtures");
        if(!LanguageEngine.detect("mujhe weather batao","English").equals("Hinglish")
            ||!LanguageEngine.detect("தமிழ் மொழி","English").equals("ta")
            ||!LanguageEngine.detect("मराठी भाषा आहे","Hindi").equals("mr")
            ||!LanguageEngine.detect("বাংলা ভাষা","English").equals("bn")
            ||!LanguageEngine.detect("مرحبا","English").equals("Auto")
            ||!LanguageEngine.speechTag("bn").equals("bn-IN"))throw new AssertionError("language engine");
        java.util.Map<String,String> routes=new java.util.HashMap<>();
        routes.put("office mode","Open Wi-Fi settings");
        if(!"office mode".equals(RouteBook.suggest("office modes",routes)))throw new AssertionError("route suggestion");
        for(String invalidAlias:new String[]{
            "office\u200b mode","off\u202eice\u202c mode","ｏｐｅｎ camera","ｏｆｆｉｃｅ mode",
            "offіce mode","offi\u034fce mode","office\u2067 mode\u2069","office\u200d mode",
            "don't open camera","no office mode","office mode mat chalao","office mode; open camera",
            "open camera and open calculator","office mode\nopen camera","設定を開く、電卓を開く"}){
            if(RouteBook.validAlias(invalidAlias,"Open calculator"))
                throw new AssertionError("ambiguous or opaque alias accepted: "+invalidAlias);
        }
        for(String normalAlias:new String[]{"Noida office","north office","office no 2","yoga mat",
            "morning and evening","وضع المكتب","دفتر کا موڈ","कमरा मोड","क्\u200dषेत्र",
            "office Москва","東京、大阪モード"}){
            if(!RouteBook.validAlias(normalAlias,"Open calculator"))
                throw new AssertionError("normal visible alias rejected: "+normalAlias);
        }
        for(String ambiguous:new String[]{"no office mode","don't office mode","do not office mode",
            "office mode mat chalao","office mode nahi","office modes; open camera",
            "office modes, open camera","office modes aur open camera","office modes and open camera",
            "offіce modes","office\u200b modes"}){
            if(RouteBook.suggest(ambiguous,routes)!=null)
                throw new AssertionError("unsafe fuzzy suggestion: "+ambiguous);
            RequestRouter.Decision d=RequestRouter.plan(ambiguous,false,routes,routes,true,false);
            if(d.route==RequestRouter.Route.SUGGESTION_REVIEW||d.route==RequestRouter.Route.ACTION_REVIEW
                    ||d.route==RequestRouter.Route.ROUTINE_REVIEW)
                throw new AssertionError("ambiguous text unexpectedly reached a local route");
        }
        routes.put("morning and evening","Open calculator");
        RequestRouter.Decision exactLiteral=RequestRouter.plan("morning and evening",false,routes,routes,true,false);
        if(exactLiteral.route!=RequestRouter.Route.ACTION_REVIEW||exactLiteral.directAction)
            throw new AssertionError("exact user-taught alias must remain separately reviewed");
        RequestRouter.Decision externalAlias=RequestRouter.plan("morning and evening",true,routes,routes,false,true);
        RequestRouter.Decision externalFuzzy=RequestRouter.plan("office modes",true,routes,routes,false,true);
        if(externalAlias.route!=RequestRouter.Route.CLOUD_ANALYSIS||externalFuzzy.route!=RequestRouter.Route.CLOUD_ANALYSIS)
            throw new AssertionError("untrusted shared text must not resolve or suggest a taught alias");
        routes.remove("morning and evening");
        if(RouteBook.suggest("office mode send otp",routes)!=null||RouteBook.resolve("office modes",routes).kind!=Command.Kind.UNKNOWN)throw new AssertionError("fuzzy execution");
        if(RouteBook.resolve(" OFFICE   MODE ",routes).kind!=Command.Kind.WIFI) throw new AssertionError("alias");
        if(RouteBook.validAlias("send otp","open calculator")||RouteBook.validAlias("office mode","call 9876543210")||RouteBook.validAlias("open calculator","open wifi settings")) throw new AssertionError("unsafe alias");
        if(Command.safeCloudCandidate("My OTP is 123456")||Command.safeCloudCandidate("Call 9876543210")||!Command.safeCloudCandidate("Explain black holes")) throw new AssertionError("cloud filter");
        java.util.List<Command> steps=RouteBook.steps("Open Wi-Fi settings; Open calculator; alarm 7 am");
        if(steps.size()!=3||RouteBook.steps("Open calculator;send OTP").size()!=0||RouteBook.steps("Open calculator;").size()!=0) throw new AssertionError("routine validation");
        WorkflowSession run=new WorkflowSession("morning",steps);
        if(run.confirmResult(true)||run.next().kind!=Command.Kind.WIFI) throw new AssertionError("premature confirmation");
        run.recordHandoff(run.next(), DeviceHandoff.Outcome.OPENED);
        if(run.next()!=null||!run.awaiting())throw new AssertionError("must await verification");
        if(!run.confirmResult(true)||run.next().kind!=Command.Kind.CALCULATOR)throw new AssertionError("next step");
        run.recordHandoff(run.next(), DeviceHandoff.Outcome.OPENED);run.confirmResult(false);
        if(!run.done()||run.complete()||run.next()!=null)throw new AssertionError("failed step");
        System.out.println(count+" parser checks + language, preference, wake features, alias, workflow and privacy checks passed");
    }
}
