package com.ex2tools.iv.backup;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.scenarios.Scenario;
import com.ex2tools.iv.scenarios.ScenarioStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Экспорт и импорт настроек EX2ToolsIV в JSON-файл (через SAF).
 *
 * <p>Сохраняются все локальные SharedPreferences приложения (основные
 * device-protected настройки, «Поездки»/цены, звуки замка, модель запаса хода,
 * системные контролы) и сценарии с переменными. История поездок, маршруты,
 * логи, кэши и резервные копии APK в файл не входят.</p>
 */
public final class SettingsBackup {

    public static final String FORMAT = "ex2tools-settings";
    public static final int VERSION = 1;
    private static final String MAIN_PREFS = "ex2tools_prefs";
    private static final String[] OTHER_PREFS = {
            "journey", "lock_sounds", "range_model", "ex2_system_controls", "ex2_profiles"
    };
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ITEMS = 5000;

    private SettingsBackup() {
    }

    public static String exportJson(Context context) throws Exception {
        Context app = context.getApplicationContext();
        JSONObject root = new JSONObject();
        root.put("format", FORMAT);
        root.put("version", VERSION);
        root.put("exportedAt", System.currentTimeMillis());
        try {
            root.put("appVersion", app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0).versionName);
        } catch (Throwable ignored) {
        }

        JSONObject prefs = new JSONObject();
        prefs.put(MAIN_PREFS, dumpPrefs(Prefs.get(app)));
        for (String name : OTHER_PREFS) {
            prefs.put(name, dumpPrefs(app.getSharedPreferences(name, Context.MODE_PRIVATE)));
        }
        root.put("prefs", prefs);

        JSONObject scenarios;
        try {
            scenarios = new JSONObject(ScenarioStore.exportJson(app, ScenarioStore.load(app)));
        } catch (Throwable t) {
            scenarios = new JSONObject();
        }
        root.put("scenarios", scenarios);
        return root.toString(2);
    }

    public static void importJson(Context context, String raw) throws Exception {
        if (raw == null || raw.trim().isEmpty()) throw new JSONException("empty backup file");
        JSONObject root = new JSONObject(raw);
        if (!FORMAT.equals(root.optString("format"))) {
            throw new JSONException("not an EX2ToolsIV settings backup");
        }
        int version = root.optInt("version", 0);
        if (version < 1 || version > VERSION) {
            throw new JSONException("unsupported backup version: " + version);
        }
        JSONObject prefs = root.optJSONObject("prefs");
        if (prefs == null) throw new JSONException("backup has no prefs");
        JSONObject main = prefs.optJSONObject(MAIN_PREFS);
        if (main == null) throw new JSONException("backup has no main settings");

        Context app = context.getApplicationContext();
        applyPrefs(Prefs.get(app), main);
        for (String name : OTHER_PREFS) {
            applyPrefs(app.getSharedPreferences(name, Context.MODE_PRIVATE),
                    prefs.optJSONObject(name));
        }

        JSONObject scenarios = root.optJSONObject("scenarios");
        List<Scenario> list = ScenarioStore.importJson(app,
                scenarios == null ? "{}" : scenarios.toString());
        ScenarioStore.save(app, list);
    }

    /** Чтение файла резервной копии напрямую (встроенный файловый пикер, без SAF). */
    public static String readFile(File file) throws IOException {
        if (file == null || !file.isFile()) throw new IOException("backup file not found");
        try (InputStream in = new FileInputStream(file)) {
            return readLimited(in);
        }
    }

    /** Запись файла резервной копии напрямую (встроенный файловый пикер, без SAF). */
    public static void writeFile(File file, String data) throws IOException {
        if (file == null) throw new IOException("backup file is null");
        byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("backup file is too large");
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create folder");
        }
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
            out.flush();
        }
    }

    private static String readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) > 0) {
            total += read;
            if (total > MAX_BYTES) throw new IOException("backup file is too large");
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    public static String readUri(Context context, Uri uri) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("cannot open input");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > MAX_BYTES) throw new IOException("backup file is too large");
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    public static void writeUri(Context context, Uri uri, String data) throws IOException {
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("cannot open output");
            out.write(data.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    public static JSONObject dumpPrefs(SharedPreferences prefs) throws JSONException {
        JSONObject out = new JSONObject();
        Map<String, ?> all = prefs.getAll();
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || value == null) continue;
            JSONObject item = new JSONObject();
            if (value instanceof Boolean) {
                item.put("type", "boolean");
                item.put("value", value);
            } else if (value instanceof Integer) {
                item.put("type", "int");
                item.put("value", value);
            } else if (value instanceof Long) {
                item.put("type", "long");
                item.put("value", value);
            } else if (value instanceof Float) {
                item.put("type", "float");
                item.put("value", value.toString());
            } else if (value instanceof String) {
                item.put("type", "string");
                item.put("value", value);
            } else if (value instanceof Set) {
                JSONArray array = new JSONArray();
                for (Object element : (Set<?>) value) {
                    if (element != null) array.put(element.toString());
                }
                item.put("type", "string_set");
                item.put("value", array);
            } else {
                continue;
            }
            out.put(key, item);
        }
        return out;
    }

    public static void applyPrefs(SharedPreferences prefs, JSONObject data) throws Exception {
        SharedPreferences.Editor editor = prefs.edit().clear();
        if (data != null) {
            if (data.length() > MAX_ITEMS) throw new JSONException("too many settings");
            Iterator<String> keys = data.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject item = data.optJSONObject(key);
                if (item == null) continue;
                String type = item.optString("type", "");
                switch (type) {
                    case "boolean":
                        editor.putBoolean(key, item.optBoolean("value", false));
                        break;
                    case "int":
                        editor.putInt(key, item.optInt("value", 0));
                        break;
                    case "long":
                        editor.putLong(key, item.optLong("value", 0L));
                        break;
                    case "float": {
                        float value;
                        try {
                            value = Float.parseFloat(item.optString("value", "0"));
                        } catch (NumberFormatException e) {
                            throw new JSONException("bad float for " + key);
                        }
                        editor.putFloat(key, value);
                        break;
                    }
                    case "string":
                        editor.putString(key, item.optString("value", ""));
                        break;
                    case "string_set": {
                        JSONArray array = item.optJSONArray("value");
                        Set<String> set = new LinkedHashSet<>();
                        if (array != null) {
                            for (int i = 0; i < array.length(); i++) {
                                String value = array.optString(i, null);
                                if (value != null) set.add(value);
                            }
                        }
                        editor.putStringSet(key, set);
                        break;
                    }
                    default:
                        break;
                }
            }
        }
        if (!editor.commit()) throw new IOException("failed to save preferences");
    }
}
