package com.phonei.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Built-in locale modules produce the same typed actions used by the review flow. */
final class GlobalCommands {
    private static final String SEP = Command.SEP;
    // Fixed, grammatical number-word timer phrases; one through ten only.
    private static final class SpokenTimer {
        private final Pattern one;
        private final Pattern two;
        private final Pattern plural;
        private final int firstListedValue;
        private final String[] pluralWords;

        SpokenTimer(String onePattern,String pluralPrefix,String pluralSuffix,String... words) {
            this(onePattern,null,pluralPrefix,pluralSuffix,words);
        }

        // Arabic uses a distinct dual duration rather than a number plus plural noun.
        SpokenTimer(String onePattern,Pattern twoPattern,String pluralPrefix,String pluralSuffix,String... words) {
            one=Pattern.compile(onePattern);
            two=twoPattern;
            firstListedValue=two==null?2:3;
            if(words.length!=11-firstListedValue)throw new IllegalArgumentException("Expected fixed words through ten");
            plural=Pattern.compile(pluralPrefix+"("+String.join("|",words)+")"+pluralSuffix);
            pluralWords=words;
        }

        int minutes(String normalized) {
            if(one.matcher(normalized).matches())return 1;
            if(two!=null&&two.matcher(normalized).matches())return 2;
            Matcher match=plural.matcher(normalized);
            if(match.matches()){
                for(int i=0;i<pluralWords.length;i++)if(pluralWords[i].equals(match.group(1)))return i+firstListedValue;
            }
            return 0;
        }
    }

    private static final class Module {
        final String language;
        final Map<String, Command.Kind> controls = new LinkedHashMap<>();
        final Pattern timer;
        final Pattern search;
        final Pattern map;
        final SpokenTimer spokenTimer;

        Module(String language, String calculator, String camera, String settings,
               String wifi, String weather, String cancel, String timer, String search, String map,
               SpokenTimer spokenTimer) {
            this.language = language;
            this.spokenTimer=spokenTimer;
            add(calculator, Command.Kind.CALCULATOR);
            add(camera, Command.Kind.CAMERA);
            add(settings, Command.Kind.SETTINGS);
            add(wifi, Command.Kind.WIFI);
            add(weather, Command.Kind.WEATHER);
            add(cancel, Command.Kind.CANCEL);
            this.timer = Pattern.compile(timer);
            this.search = Pattern.compile(search, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            this.map = Pattern.compile(map, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }

        private void add(String phrases, Command.Kind kind) {
            for (String phrase : phrases.split("\\|")) controls.put(Command.normalize(phrase), kind);
        }

        Command parse(String normalized, String raw) {
            Command.Kind kind = controls.get(normalized);
            if (kind != null) return new Command(kind, 0);

            Matcher match = timer.matcher(normalized);
            if (match.matches()) {
                int minutes = Integer.parseInt(match.group(1));
                if (minutes > 0 && minutes <= 180) return new Command(Command.Kind.TIMER, minutes);
                return null;
            }
            if(spokenTimer!=null){
                int minutes=spokenTimer.minutes(normalized);
                if(minutes>0)return new Command(Command.Kind.TIMER,minutes);
            }
            Command command = matchQuery(search, raw, Command.Kind.SEARCH);
            return command == null ? matchQuery(map, raw, Command.Kind.MAP) : command;
        }
    }

    static final class Match {
        private final List<String> languages;
        final Command command;
        Match(List<String> languages, Command command) {
            this.languages = languages;
            this.command = command;
        }
        String languageFor(String preference) {
            if (languages.size() == 1) return languages.get(0);
            // Resolve pronunciation, not execution. Never learn from this as new evidence.
            return languages.contains(preference) ? preference : "Auto";
        }
    }

    private static final Module[] MODULES = {
        new Module("es", "abre la calculadora|abrir calculadora", "abre la cámara|abrir cámara",
            "abre los ajustes|abrir ajustes", "abre los ajustes de wifi|ajustes de wifi", "el tiempo|abre el tiempo", "cancelar",
            "temporizador (?:de )?([0-9]{1,3}) minutos?", "(?:busca|buscar)" + SEP + "(.{1,400})", "mapa" + SEP + "de" + SEP + "(.{1,300})",
            new SpokenTimer("temporizador (?:de )?un minuto","temporizador (?:de )?"," minutos",
                "dos","tres","cuatro","cinco","seis","siete","ocho","nueve","diez")),
        new Module("fr", "ouvre la calculatrice|ouvrir la calculatrice", "ouvre l’appareil photo|ouvre l'appareil photo",
            "ouvre les paramètres", "ouvre les paramètres wi-fi|paramètres wi-fi", "la météo|ouvre la météo", "annuler",
            "minuteur (?:de )?([0-9]{1,3}) minutes?", "(?:recherche|cherche)" + SEP + "(.{1,400})", "carte" + SEP + "de" + SEP + "(.{1,300})",
            new SpokenTimer("minuteur (?:d['’])?une minute","minuteur (?:de )?"," minutes",
                "deux","trois","quatre","cinq","six","sept","huit","neuf","dix")),
        new Module("de", "öffne den taschenrechner", "öffne die kamera",
            "öffne die einstellungen", "öffne die wlan-einstellungen|wlan-einstellungen", "wetter|öffne das wetter", "abbrechen",
            "timer (?:für )?([0-9]{1,3}) minuten?", "suche" + SEP + "(?:nach(?:" + SEP + "|$))?+(.{1,400})", "karte" + SEP + "von" + SEP + "(.{1,300})",
            new SpokenTimer("(?:timer (?:für )?|stelle einen timer für )eine minute",
                "(?:timer (?:für )?|stelle einen timer für )"," minuten",
                "zwei","drei","vier","fünf","sechs","sieben","acht","neun","zehn")),
        new Module("pt", "abra a calculadora|abrir a calculadora", "abra a câmera|abra a câmara",
            "abra as configurações|abra as definições", "abra as configurações de wi-fi|configurações de wi-fi", "previsão do tempo", "cancele",
            "temporizador (?:de )?([0-9]{1,3}) minutos?", "(?:pesquise" + SEP + "(?:por(?:" + SEP + "|$))?+|busque" + SEP + ")(.{1,400})", "mapa" + SEP + "para" + SEP + "(.{1,300})",
            new SpokenTimer("temporizador (?:de )?um minuto","temporizador (?:de )?"," minutos",
                "dois","três","quatro","cinco","seis","sete","oito","nove","dez")),
        new Module("ar", "افتح الآلة الحاسبة|افتح الحاسبة", "افتح الكاميرا",
            "افتح الإعدادات", "افتح إعدادات الواي فاي", "الطقس|اعرض الطقس", "إلغاء",
            "مؤقت (?:لمدة )?([0-9]{1,3}) (?:دقائق|دقيقة)", "ابحث" + SEP + "عن" + SEP + "(.{1,400})", "خريطة" + SEP + "(.{1,300})",
            new SpokenTimer("(?:مؤقت لمدة |اضبط المؤقت (?:لمدة |على ))دقيقة واحدة",
                Pattern.compile("(?:مؤقت لمدة |اضبط المؤقت (?:لمدة |على ))دقيقتين"),
                "(?:مؤقت لمدة |اضبط المؤقت (?:لمدة |على ))"," دقائق",
                "ثلاث","أربع","خمس","ست","سبع","ثماني","تسع","عشر")),
        new Module("id", "buka kalkulator", "buka kamera",
            "buka pengaturan", "buka pengaturan wifi|buka pengaturan wi-fi", "cuaca|lihat cuaca", "batalkan",
            "timer ([0-9]{1,3}) menit", "cari" + SEP + "(.{1,400})", "peta" + SEP + "(.{1,300})",
            new SpokenTimer("(?:timer (?:selama )?|setel timer selama )satu menit",
                "(?:timer (?:selama )?|setel timer selama )"," menit",
                "dua","tiga","empat","lima","enam","tujuh","delapan","sembilan","sepuluh")),
        new Module("ja", "電卓を開いて|電卓を開く", "カメラを開いて|カメラを開く",
            "設定を開いて|設定を開く", "wi-fi設定を開いて|wi-fi設定を開く", "天気を見せて|天気", "キャンセル",
            "([0-9]{1,3})分(?:の)?タイマー(?:をセット)?", "(.{1,400})を検索[。！.!]*", "(.{1,300})の地図[。！.!]*",
            new SpokenTimer("一分(?:間)?(?:の)?タイマー(?:を(?:セット|設定)(?:して)?)?",
                "","分(?:間)?(?:の)?タイマー(?:を(?:セット|設定)(?:して)?)?",
                "二","三","四","五","六","七","八","九","十")),
    };

    static Match match(String normalized, String raw) {
        if (raw.length() > 2000) return null;
        Command result = null;
        List<String> languages = new ArrayList<>();
        for (Module module : MODULES) {
            Command command = module.parse(normalized, raw);
            if (command == null) continue;
            // Only identical actions may be shared across languages, regardless of preferences.
            if (result != null && (result.kind != command.kind || result.value != command.value
                    || !result.arg.equals(command.arg) || !result.body.equals(command.body))) return null;
            result = command;
            languages.add(module.language);
        }
        return result == null ? null : new Match(languages, result);
    }

    static boolean supportsLanguage(String language) {
        for (Module module : MODULES) if (module.language.equals(language)) return true;
        return false;
    }

    private static Command matchQuery(Pattern pattern, String raw, Command.Kind kind) {
        Matcher match = pattern.matcher(raw);
        if (!match.matches()) return null;
        String query = Command.trimSpace(match.group(1));
        return query.isEmpty() ? null : new Command(kind, query);
    }

    private GlobalCommands() {}
}
