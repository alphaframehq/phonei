package com.phonei.app;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Built-in locale modules produce the same typed actions used by the review flow. */
final class GlobalCommands {
    private static final class Module {
        final String language;
        final Map<String, Command.Kind> controls = new LinkedHashMap<>();
        final Pattern timer;
        final Pattern search;
        final Pattern map;

        Module(String language, String calculator, String camera, String settings,
               String wifi, String weather, String cancel, String timer, String search, String map) {
            this.language = language;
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
            Command command = matchQuery(search, raw, Command.Kind.SEARCH);
            return command == null ? matchQuery(map, raw, Command.Kind.MAP) : command;
        }
    }

    static final class Match {
        final String language;
        final Command command;
        Match(String language, Command command) {
            this.language = language;
            this.command = command;
        }
    }

    private static final Module[] MODULES = {
        new Module("es", "abre la calculadora|abrir calculadora", "abre la cámara|abrir cámara",
            "abre los ajustes|abrir ajustes", "abre los ajustes de wifi|ajustes de wifi", "el tiempo|abre el tiempo", "cancelar",
            "temporizador (?:de )?([0-9]{1,3}) minutos?", "(?:busca|buscar)\\s+(.{1,400})", "mapa de\\s+(.{1,300})"),
        new Module("fr", "ouvre la calculatrice|ouvrir la calculatrice", "ouvre l’appareil photo|ouvre l'appareil photo",
            "ouvre les paramètres", "ouvre les paramètres wi-fi|paramètres wi-fi", "la météo|ouvre la météo", "annuler",
            "minuteur (?:de )?([0-9]{1,3}) minutes?", "(?:recherche|cherche)\\s+(.{1,400})", "carte de\\s+(.{1,300})"),
        new Module("de", "öffne den taschenrechner", "öffne die kamera",
            "öffne die einstellungen", "öffne die wlan-einstellungen|wlan-einstellungen", "wetter|öffne das wetter", "abbrechen",
            "timer (?:für )?([0-9]{1,3}) minuten?", "suche(?: nach)?\\s+(.{1,400})", "karte von\\s+(.{1,300})"),
        new Module("pt", "abra a calculadora|abrir a calculadora", "abra a câmera|abra a câmara",
            "abra as configurações|abra as definições", "abra as configurações de wi-fi|configurações de wi-fi", "previsão do tempo", "cancele",
            "temporizador (?:de )?([0-9]{1,3}) minutos?", "(?:pesquise(?: por)?|busque)\\s+(.{1,400})", "mapa para\\s+(.{1,300})"),
        new Module("ar", "افتح الآلة الحاسبة|افتح الحاسبة", "افتح الكاميرا",
            "افتح الإعدادات", "افتح إعدادات الواي فاي", "الطقس|اعرض الطقس", "إلغاء",
            "مؤقت (?:لمدة )?([0-9]{1,3}) (?:دقائق|دقيقة)", "ابحث عن\\s+(.{1,400})", "خريطة\\s+(.{1,300})"),
        new Module("id", "buka kalkulator", "buka kamera",
            "buka pengaturan", "buka pengaturan wifi|buka pengaturan wi-fi", "cuaca|lihat cuaca", "batalkan",
            "timer ([0-9]{1,3}) menit", "cari\\s+(.{1,400})", "peta\\s+(.{1,300})"),
        new Module("ja", "電卓を開いて|電卓を開く", "カメラを開いて|カメラを開く",
            "設定を開いて|設定を開く", "wi-fi設定を開いて|wi-fi設定を開く", "天気を見せて|天気", "キャンセル",
            "([0-9]{1,3})分(?:の)?タイマー(?:をセット)?", "(.{1,400})を検索", "(.{1,300})の地図"),
    };

    static Match match(String normalized, String raw) {
        if (raw.length() > 2000) return null;
        Match result = null;
        for (Module module : MODULES) {
            Command command = module.parse(normalized, raw);
            if (command == null) continue;
            if (result == null) {
                result = new Match(module.language, command);
            } else {
                // Identical task phrases can be shared by more than one language.
                if (result.command.kind != command.kind || result.command.value != command.value
                        || !result.command.arg.equals(command.arg)) return null;
                result = new Match("Auto", command);
            }
        }
        return result;
    }

    static boolean supportsLanguage(String language) {
        for (Module module : MODULES) if (module.language.equals(language)) return true;
        return false;
    }

    private static Command matchQuery(Pattern pattern, String raw, Command.Kind kind) {
        Matcher match = pattern.matcher(raw);
        if (!match.matches()) return null;
        String query = match.group(1).trim();
        return query.isEmpty() ? null : new Command(kind, query);
    }

    private GlobalCommands() {}
}
