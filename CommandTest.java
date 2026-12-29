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
            "temporizador de cinco minutos","五分のタイマー","৫ মিনিটের টাইমার সেট করুন"})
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
        check("timer ৫ min","TIMER:5");
        check("કેમેરા ખોલો and call","UNKNOWN:0");
        check("wifi ki settings kholo","WIFI:0");
        check("वाई-फ़ाई सेटिंग्स खोलें","WIFI:0");
        check("phone settings kholo","SETTINGS:0");
        check("Abre la calculadora","CALCULATOR:0");
        check("abre los ajustes","SETTINGS:0");
        check("temporizador de 5 minutos","TIMER:5");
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
        check("cari Jakarta","SEARCH:0");
        check("設定を開く","SETTINGS:0");
        check("５分のタイマー","TIMER:5");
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
        String votes="";
        for(int i=0;i<3;i++)votes=PreferenceProfile.add(votes,"Hinglish",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(votes,PreferenceProfile.LANGUAGES).equals("Hinglish"))throw new AssertionError("preference confidence");
        votes=PreferenceProfile.add(votes,"private raw text",PreferenceProfile.LANGUAGES);
        if(votes.contains("private"))throw new AssertionError("preference whitelist");
        for(int i=0;i<12;i++)votes=PreferenceProfile.add(votes,"ta",PreferenceProfile.LANGUAGES);
        if(!PreferenceProfile.winner(votes,PreferenceProfile.LANGUAGES).equals("ta")||votes.split(",").length!=12)throw new AssertionError("preference recency");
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
