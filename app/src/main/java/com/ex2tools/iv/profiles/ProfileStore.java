package com.ex2tools.iv.profiles;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatDelegate;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.backup.SettingsBackup;
import com.ex2tools.iv.service.AppSync;
import com.ex2tools.iv.widgets.OverlayWidgetService;
import com.ex2tools.iv.widgets.WidgetUpdateService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Локальные профили водителей: именованные снимки настроек приложения.
 *
 * <p>Профиль хранит отфильтрованный снимок основных prefs (без runtime-состояния,
 * миграционных флагов и кэшей). Применение профиля заменяет текущие настройки
 * приложения снимком, синхронизирует сервисы и перезапускает overlay-виджеты.</p>
 */
public final class ProfileStore {

    private static final String PREFS = "ex2_profiles";
    private static final String KEY_ITEMS = "items";
    private static final String KEY_ACTIVE = "active_id";
    public static final int MAX_PROFILES = 12;
    public static final int MAX_NAME = 40;
    public static final int MAX_WIDGET_ROWS = 12;

    private static final Set<String> SKIP_KEYS = new HashSet<>(Arrays.asList(
            "last_result", "last_applied", "last_temp_set",
            "climate_trim", "climate_applied", "climate_action_at",
            "status_brightness_applied", "status_brightness_applied_value",
            "status_brightness_saved", "status_legacy_ids_cleared",
            "status_old_generations_cleared", "status_notif_base", "status_order_sig",
            "sensor_at", "sensor_temp", "sensor_humidity", "sensor_battery",
            "speed_cache", "trip_start_odometer_km",
            "wheel_heat_pending", "wheel_heat_pending_at", "wheel_heat_retry_at",
            "saved_wheel_heat", "service_active", "overlay_pinned_hidden", "status_wifi"
    ));
    private static final String[] SKIP_PREFIXES = {"widget_cache_", "overlay_profiles_"};
    /**
     * Настройки overlay-виджета «Профили» не входят в снимок и не перезаписываются
     * при применении профиля: иначе тап по профилю в виджете скрывал бы сам виджет
     * (в старом снимке overlay_profiles_enabled=false) и сбрасывал его позицию.
     */
    private static final String PRESERVE_PREFIX = "overlay_profiles_";

    private ProfileStore() {
    }

    public static final class Profile {
        public final String id;
        public String name;
        public final long createdAt;
        public JSONObject settings;

        Profile(String id, String name, long createdAt, JSONObject settings) {
            this.id = id == null || id.isEmpty() ? UUID.randomUUID().toString() : id;
            this.name = normalizeName(name, "Профиль");
            this.createdAt = createdAt;
            this.settings = settings == null ? new JSONObject() : settings;
        }

        JSONObject toJson() {
            JSONObject out = new JSONObject();
            try {
                out.put("id", id);
                out.put("name", name);
                out.put("createdAt", createdAt);
                out.put("settings", settings);
            } catch (Throwable ignored) {
            }
            return out;
        }

        static Profile fromJson(JSONObject in) {
            if (in == null) return null;
            String id = in.optString("id", "");
            String name = in.optString("name", "");
            if (id.isEmpty() || name.trim().isEmpty()) return null;
            JSONObject settings = in.optJSONObject("settings");
            if (settings == null) settings = new JSONObject();
            return new Profile(id, name, in.optLong("createdAt", 0L), settings);
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String normalizeName(String raw, String fallback) {
        String name = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) name = fallback;
        if (name.length() > MAX_NAME) name = name.substring(0, MAX_NAME).trim();
        return name;
    }

    public static List<Profile> list(Context c) {
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(c).getString(KEY_ITEMS, "[]"));
            for (int i = 0; i < array.length() && out.size() < MAX_PROFILES; i++) {
                Profile profile = Profile.fromJson(array.optJSONObject(i));
                if (profile != null) out.add(profile);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Профили для виджета: активный первым, затем остальные (не больше MAX_WIDGET_ROWS). */
    public static List<Profile> forWidget(Context c) {
        List<Profile> all = list(c);
        String active = activeId(c);
        List<Profile> out = new ArrayList<>();
        Profile activeProfile = null;
        for (Profile profile : all) {
            if (profile.id.equals(active)) {
                activeProfile = profile;
                break;
            }
        }
        if (activeProfile != null) out.add(activeProfile);
        for (Profile profile : all) {
            if (out.size() >= MAX_WIDGET_ROWS) break;
            if (activeProfile != null && profile.id.equals(activeProfile.id)) continue;
            out.add(profile);
        }
        return out;
    }

    public static String activeId(Context c) {
        return prefs(c).getString(KEY_ACTIVE, "");
    }

    public static Profile active(Context c) {
        String id = activeId(c);
        if (id.isEmpty()) return null;
        for (Profile profile : list(c)) {
            if (id.equals(profile.id)) return profile;
        }
        return null;
    }

    public static Profile find(Context c, String id) {
        if (id == null || id.isEmpty()) return null;
        for (Profile profile : list(c)) {
            if (id.equals(profile.id)) return profile;
        }
        return null;
    }

    private static void save(Context c, List<Profile> items, String activeId) {
        JSONArray array = new JSONArray();
        for (Profile profile : items) {
            if (profile != null) array.put(profile.toJson());
        }
        prefs(c).edit()
                .putString(KEY_ITEMS, array.toString())
                .putString(KEY_ACTIVE, activeId == null ? "" : activeId)
                .apply();
    }

    public static JSONObject capture(Context c) throws Exception {
        Context app = c.getApplicationContext();
        JSONObject all = SettingsBackup.dumpPrefs(Prefs.get(app));
        java.util.List<String> remove = new java.util.ArrayList<>();
        Iterator<String> keys = all.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            boolean skip = SKIP_KEYS.contains(key);
            if (!skip) {
                for (String prefix : SKIP_PREFIXES) {
                    if (key.startsWith(prefix)) {
                        skip = true;
                        break;
                    }
                }
            }
            if (skip) remove.add(key);
        }
        for (String key : remove) all.remove(key);
        return all;
    }

    public static Profile create(Context c, String name) {
        Context app = c.getApplicationContext();
        List<Profile> items = list(app);
        if (items.size() >= MAX_PROFILES) return null;
        try {
            JSONObject snapshot = capture(app);
            String normalized = normalizeName(name, "Профиль " + (items.size() + 1));
            Profile profile = new Profile(UUID.randomUUID().toString(), normalized,
                    System.currentTimeMillis(), snapshot);
            items.add(profile);
            save(app, items, profile.id);
            LogStore.add(app, "profile created: " + profile.name);
            refreshWidgets(app);
            return profile;
        } catch (Throwable t) {
            LogStore.add(app, "profile create failed: " + t);
            return null;
        }
    }

    /** Перезаписать снимок профиля текущими настройками приложения. */
    public static boolean overwrite(Context c, String id) {
        Context app = c.getApplicationContext();
        List<Profile> items = list(app);
        for (Profile profile : items) {
            if (!profile.id.equals(id)) continue;
            try {
                profile.settings = capture(app);
                save(app, items, activeId(app));
                LogStore.add(app, "profile overwritten: " + profile.name);
                refreshWidgets(app);
                return true;
            } catch (Throwable t) {
                LogStore.add(app, "profile overwrite failed: " + t);
                return false;
            }
        }
        return false;
    }

    public static boolean rename(Context c, String id, String name) {
        Context app = c.getApplicationContext();
        String normalized = normalizeName(name, "");
        if (normalized.isEmpty()) return false;
        List<Profile> items = list(app);
        for (Profile profile : items) {
            if (!profile.id.equals(id)) continue;
            profile.name = normalized;
            save(app, items, activeId(app));
            LogStore.add(app, "profile renamed: " + profile.name);
            refreshWidgets(app);
            return true;
        }
        return false;
    }

    public static boolean delete(Context c, String id) {
        Context app = c.getApplicationContext();
        List<Profile> items = list(app);
        Profile removed = null;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (id != null && id.equals(items.get(i).id)) {
                removed = items.remove(i);
                break;
            }
        }
        if (removed == null) return false;
        String active = activeId(app);
        if (removed.id.equals(active)) active = "";
        save(app, items, active);
        LogStore.add(app, "profile deleted: " + removed.name);
        refreshWidgets(app);
        return true;
    }

    public static boolean apply(Context c, String id) {
        Context app = c.getApplicationContext();
        Profile profile = find(app, id);
        if (profile == null) return false;
        try {
            SharedPreferences prefs = Prefs.get(app);
            Map<String, Object> keep = new HashMap<>();
            for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                if (entry.getKey() != null && entry.getKey().startsWith(PRESERVE_PREFIX)
                        && entry.getValue() != null) {
                    keep.put(entry.getKey(), entry.getValue());
                }
            }
            SettingsBackup.applyPrefs(prefs, profile.settings);
            if (!keep.isEmpty()) {
                SharedPreferences.Editor editor = prefs.edit();
                for (Map.Entry<String, Object> entry : keep.entrySet()) {
                    String key = entry.getKey();
                    Object value = entry.getValue();
                    if (value instanceof Boolean) {
                        editor.putBoolean(key, (Boolean) value);
                    } else if (value instanceof Integer) {
                        editor.putInt(key, (Integer) value);
                    } else if (value instanceof Long) {
                        editor.putLong(key, (Long) value);
                    } else if (value instanceof Float) {
                        editor.putFloat(key, (Float) value);
                    } else if (value instanceof String) {
                        editor.putString(key, (String) value);
                    } else if (value instanceof Set) {
                        Set<String> strings = new HashSet<>();
                        for (Object element : (Set<?>) value) {
                            if (element != null) strings.add(element.toString());
                        }
                        editor.putStringSet(key, strings);
                    }
                }
                editor.commit();
            }
            prefs(app).edit().putString(KEY_ACTIVE, profile.id).apply();
            LogStore.add(app, "profile applied: " + profile.name);
            applyRuntime(app);
            return true;
        } catch (Throwable t) {
            LogStore.add(app, "profile apply failed: " + t);
            return false;
        }
    }

    private static void refreshWidgets(Context app) {
        try {
            WidgetUpdateService.sync(app);
        } catch (Throwable ignored) {
        }
        try {
            OverlayWidgetService.requestUpdate(app);
        } catch (Throwable ignored) {
        }
    }

    private static void applyRuntime(final Context app) {
        try {
            AppSync.sync(app);
        } catch (Throwable t) {
            LogStore.add(app, "profile sync failed: " + t);
        }
        try {
            AppSync.applySystemToggles(app);
        } catch (Throwable t) {
            LogStore.add(app, "profile system toggles failed: " + t);
        }
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                int mode = Prefs.themeMode(app);
                AppCompatDelegate.setDefaultNightMode(mode == 1
                        ? AppCompatDelegate.MODE_NIGHT_NO
                        : mode == 2 ? AppCompatDelegate.MODE_NIGHT_YES
                        : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            } catch (Throwable t) {
                LogStore.add(app, "profile theme apply failed: " + t);
            }
            try {
                OverlayWidgetService.restart(app);
            } catch (Throwable t) {
                LogStore.add(app, "profile overlay restart failed: " + t);
            }
            try {
                WidgetUpdateService.sync(app);
            } catch (Throwable ignored) {
            }
        });
    }
}
