package com.ex2tools.iv.voice;

import com.ex2tools.iv.widgets.WidgetsCommon;

/**
 * Spoken names for overlay widgets (keys match Prefs.overlay_<key>_enabled).
 */
public final class VoiceWidgets {

    // key, label, aliases (comma separated, normalized)
    private static final String[][] TABLE = {
            {WidgetsCommon.SIZE_SPEED, "Спидометр", "спидометр"},
            {WidgetsCommon.SIZE_APPS, "Приложения", "приложения,приложение,список приложений"},
            {WidgetsCommon.SIZE_CLOCK, "Часы", "часы,часов,время"},
            {WidgetsCommon.SIZE_OUTSIDE_TEMP, "Температура за бортом", "температура за бортом,температуру за бортом,температуры за бортом,температура снаружи,уличная температура,погода"},
            {WidgetsCommon.SIZE_DRIVE_REGEN, "Режим езды + рекуперация", "режим езды и рекуперация,режимы езды и рекуперации,езда и рекуперация"},
            {WidgetsCommon.SIZE_DRIVE_MODE, "Режим езды", "режим езды,режим вождения"},
            {WidgetsCommon.SIZE_REGEN, "Рекуперация", "рекуперация,рекуперацию,рекуперации"},
            {WidgetsCommon.SIZE_FAN, "Вентилятор", "вентилятор,вентилятора,скорость вентилятора"},
            {WidgetsCommon.SIZE_TEMP, "Температура печки", "температура печки,температуру печки,печка,печки"},
            {WidgetsCommon.SIZE_VENT, "Направление обдува", "направление обдува,направления обдува,куда дует"},
            {WidgetsCommon.SIZE_RECIRC, "Рециркуляция", "рециркуляция,рециркуляцию,рециркуляции"},
            {WidgetsCommon.SIZE_HEATING, "Обогревы", "обогревы,обогревов,обогрев,подогревы,подогревов"},
            {WidgetsCommon.SIZE_WINDSHIELD_HEAT, "Электрообогрев лобового", "электрообогрев лобового,обогрев лобового,обогрев лобового стекла,лобовое"},
            {WidgetsCommon.SIZE_WHEEL_HEAT, "Подогрев руля", "подогрев руля,обогрев руля,руль"},
            {WidgetsCommon.SIZE_SEAT_PASSENGER, "Подогрев правого сиденья", "подогрев правого сиденья,подогрев пассажира,обогрев пассажира,сиденье пассажира"},
            {WidgetsCommon.SIZE_PARKING_COMFORT, "Удобная парковка", "удобная парковка,удобную парковку,парковка"},
            {WidgetsCommon.SIZE_BATTERY_RANGE, "АКБ + запас хода", "акб запас хода,акб и запас хода,акб плюс запас хода,запас хода"},
            {WidgetsCommon.SIZE_REAL_RANGE, "Реальный запас хода", "реальный запас хода,реального запаса хода"},
            {WidgetsCommon.SIZE_CPU, "Процессор", "процессор,процессора,процессоры"},
            {WidgetsCommon.SIZE_VOLUME, "Громкость", "громкость,громкости"},
            {WidgetsCommon.SIZE_MUTE, "Звук", "звук,звука"},
            {WidgetsCommon.SIZE_PLAYER, "Плеер", "плеер,плеера"},
            {WidgetsCommon.SIZE_SCENARIOS, "Сценарии", "сценарии,сценариев"},
            {WidgetsCommon.SIZE_PROFILES, "Профили", "профили,профилей"},
            {WidgetsCommon.SIZE_WIPERS, "Сервисный режим дворников", "сервисный режим дворников,дворники,дворников"},
            {WidgetsCommon.SIZE_POWER_OFF, "Выключить машину", "выключить машину,выключение машины,выключения машины"},
            {WidgetsCommon.SIZE_LOCK, "Блокировка экрана", "блокировка экрана,блокировку экрана,блокировка"},
            {WidgetsCommon.SIZE_CLIMATE, "Оверлей «Климат-контроль»", "оверлей климат контроль,климат контроль,климата контроль,климат,климата"}
    };

    private VoiceWidgets() {
    }

    public static String keyAt(int index) {
        return TABLE[index][0];
    }

    public static String labelAt(int index) {
        return TABLE[index][1];
    }

    public static int size() {
        return TABLE.length;
    }

    public static int indexOfKey(String key) {
        for (int i = 0; i < TABLE.length; i++) {
            if (TABLE[i][0].equals(key)) return i;
        }
        return -1;
    }

    public static String labelFor(String key) {
        int i = indexOfKey(key);
        return i >= 0 ? TABLE[i][1] : key;
    }

    public static String[] labels() {
        String[] out = new String[TABLE.length];
        for (int i = 0; i < TABLE.length; i++) out[i] = TABLE[i][1];
        return out;
    }

    /** Finds widget key mentioned in normalized text; requires the word "виджет"/"оверлей" for ambiguous names. */
    public static String match(String normalized) {
        if (normalized == null || normalized.isEmpty()) return null;
        boolean hasWidgetWord = normalized.contains("виджет") || normalized.contains("оверлей");
        String best = null;
        int bestScore = 0;
        for (String[] row : TABLE) {
            String key = row[0];
            boolean climate = WidgetsCommon.SIZE_CLIMATE.equals(key);
            if (climate && !hasWidgetWord) continue;
            if (!climate && !hasWidgetWord && !WidgetsCommon.SIZE_HEATING.equals(key)) {
                // without the word "виджет" only the heating widget is recognized
                continue;
            }
            String[] aliases = row[2].split(",");
            for (String alias : aliases) {
                int score = matchAlias(normalized, alias.trim());
                if (score > bestScore) {
                    bestScore = score;
                    best = key;
                }
            }
        }
        return best;
    }

    private static int matchAlias(String normalized, String alias) {
        if (alias.isEmpty()) return 0;
        String[] parts = alias.split(" ");
        String[] words = normalized.split(" ");
        int score = 0;
        for (String part : parts) {
            boolean found = false;
            for (String word : words) {
                if (tokenMatch(word, part)) {
                    found = true;
                    break;
                }
            }
            if (!found) return 0;
            score += part.length();
        }
        return score;
    }

    static boolean tokenMatch(String a, String b) {
        if (a.equals(b)) return true;
        int min = Math.min(a.length(), b.length());
        if (min >= 4) {
            if (a.length() >= 4 && b.startsWith(a)) return true;
            if (b.length() >= 4 && a.startsWith(b)) return true;
            int max = Math.max(a.length(), b.length());
            if (max - min <= 3 && levenshtein(a, b) <= 1) return true;
        }
        return false;
    }

    static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
}
