package com.ex2tools.date;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.View;
import android.widget.TextClock;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * EX2ToolsIV top-bar date (single format: day number + month name).
 *
 * Loaded inside SystemUI through the patched GeelyAutoSystemUIPlugin. The app
 * toggles it via Settings.System ("ex2_status_date_enabled") and broadcasts
 * "com.ex2tools.iv.action.DATE_CONFIG". A small main-thread poll also checks
 * the setting/date every second, so the date applies reliably even if the
 * broadcast is missed and rolls over at midnight.
 */
public final class Ex2Date {
    public static final String ACTION = "com.ex2tools.iv.action.DATE_CONFIG";
    public static final String SETTING = "ex2_status_date_enabled";
    private static final String TAG = "Ex2Date";
    private static final String GAP = "  ";
    private static final String SKELETON = "ddMMMM";
    private static final int FORMAT_12 = 537856001;
    private static final int FORMAT_24 = 537856002;
    private static final long POLL_MS = 1000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable POLL = new Runnable() {
        @Override
        public void run() {
            try {
                Object obj = layout == null ? null : layout.get();
                if (obj != null) {
                    String expected = enabled(obj) ? dateText() : "";
                    if (!expected.equals(applied)) {
                        apply(obj);
                    } else {
                        // TextClock updates its text asynchronously after
                        // setFormat*(), so the width measured inside apply()
                        // can still be the old time-only width. Re-measure now
                        // that the clock shows the date and widen the icon.
                        syncWidths(obj, false);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "poll failed", t);
            }
            MAIN.postDelayed(this, POLL_MS);
        }
    };

    private static WeakReference<Object> layout;
    private static volatile Boolean override;
    private static String applied;
    private static boolean listening;
    private static boolean polling;

    private Ex2Date() {
    }

    public static void attach(Object obj) {
        if (obj == null) return;
        layout = new WeakReference<>(obj);
        applied = null;
        ensureListener(obj);
        startPolling();
        apply(obj);
    }

    public static int width(Object obj, int format) {
        try {
            boolean on = enabled(obj);
            String expected = on ? dateText() : "";
            if (!expected.equals(applied)) {
                final Object target = obj;
                ((View) obj).post(() -> apply(target));
            }
            if (on || (applied != null && !applied.isEmpty())) {
                return measureWidth(obj, format);
            }
            return -1;
        } catch (Throwable t) {
            Log.w(TAG, "width failed", t);
            return -1;
        }
    }

    private static void startPolling() {
        if (polling) return;
        polling = true;
        MAIN.postDelayed(POLL, POLL_MS);
    }

    private static void ensureListener(Object obj) {
        if (listening) return;
        try {
            Context context = ((View) obj).getContext();
            Context app = context.getApplicationContext();
            if (app != null) context = app;
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (intent != null && intent.hasExtra("enabled")) {
                        override = intent.getBooleanExtra("enabled", false);
                    }
                    Object current = layout == null ? null : layout.get();
                    if (current != null) apply(current);
                }
            };
            context.registerReceiver(receiver, new IntentFilter(ACTION),
                    "android.permission.INSTALL_PACKAGES",
                    new Handler(Looper.getMainLooper()));
            listening = true;
        } catch (Throwable t) {
            Log.w(TAG, "listener failed", t);
        }
    }

    private static boolean enabled(Object obj) {
        Boolean forced = override;
        if (forced != null) return forced;
        try {
            Context context = ((View) obj).getContext();
            return Settings.System.getInt(context.getContentResolver(), SETTING, 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void apply(Object obj) {
        try {
            boolean on = enabled(obj);
            String date = on ? dateText() : "";
            if (date.equals(applied)) {
                syncWidths(obj, false);
                return;
            }
            if (applied == null && date.isEmpty()) {
                applied = "";
                return;
            }
            TextView clock12 = clock(obj, "mTime12TextView");
            TextView clock24 = clock(obj, "mTime24TextView");
            if (clock12 == null && clock24 == null) {
                throw new IllegalStateException("clock views missing");
            }
            String prefix = date.isEmpty() ? "" : quote(date) + GAP;
            String features = date.isEmpty() ? null : "tnum";
            if (clock12 != null) clock12.setFontFeatureSettings(features);
            if (clock24 != null) clock24.setFontFeatureSettings(features);
            if (clock12 instanceof TextClock) {
                TextClock textClock = (TextClock) clock12;
                textClock.setFormat12Hour(prefix + "h:mm");
                textClock.setFormat24Hour(prefix + "h:mm");
            }
            if (clock24 instanceof TextClock) {
                TextClock textClock = (TextClock) clock24;
                textClock.setFormat12Hour(prefix + "HH:mm");
                textClock.setFormat24Hour(prefix + "HH:mm");
            }
            applied = date;
            Log.i(TAG, "top date: " + (date.isEmpty() ? "off" : "\"" + date + "\""));
            refreshIconWidth(obj);
            if (obj instanceof View) {
                final View view = (View) obj;
                view.post(() -> refreshIconWidth(view));
            }
        } catch (Throwable t) {
            Log.w(TAG, "apply failed", t);
        }
    }

    /**
     * The stock layout caches its clock width (mCurrent12Width /
     * mCurrent24Width) when setInfo() runs. Adding the date changes the text
     * length, so recalculate those fields and let the plugin update the icon
     * width/background; otherwise the longer text is clipped to the old
     * time-only width (the centered clock then only shows its right-hand time
     * part).
     */
    private static void refreshIconWidth(Object obj) {
        try {
            if (!(obj instanceof View)) return;
            syncWidths(obj, true);
            ((View) obj).requestLayout();
        } catch (Throwable t) {
            Log.w(TAG, "width refresh failed", t);
        }
    }

    private static void syncWidths(Object obj, boolean forceUpdate) {
        try {
            if (!(obj instanceof View)) return;
            Class<?> cls = obj.getClass();
            int w24 = measureWidth(obj, FORMAT_24);
            int w12 = measureWidth(obj, FORMAT_12);
            int old24 = intField(obj, "mCurrent24Width");
            int old12 = intField(obj, "mCurrent12Width");
            boolean changed = false;
            if (w24 >= 0 && w24 != old24) {
                setIntField(cls, obj, "mCurrent24Width", w24);
                changed = true;
            }
            if (w12 >= 0 && w12 != old12) {
                setIntField(cls, obj, "mCurrent12Width", w12);
                changed = true;
            }
            if (!changed && !forceUpdate) return;
            try {
                Method update = cls.getDeclaredMethod("updateStatusIconWidthIfNeed");
                update.setAccessible(true);
                update.invoke(obj);
            } catch (Throwable t) {
                Log.w(TAG, "width update failed", t);
            }
            ((View) obj).requestLayout();
        } catch (Throwable t) {
            Log.w(TAG, "width sync failed", t);
        }
    }

    private static void setIntField(Class<?> cls, Object obj, String name, int value)
            throws ReflectiveOperationException {
        Field field = cls.getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(obj, value);
    }

    private static int measureWidth(Object obj, int format) {
        try {
            if (format == FORMAT_24) {
                TextView clock = clock(obj, "mTime24TextView");
                if (clock == null) return -1;
                return ((int) Math.ceil(steady(clock, displayText(obj, clock)))) + intField(obj, "mSpace");
            }
            if (format == FORMAT_12) {
                TextView clock12 = clock(obj, "mTime12TextView");
                TextView flag = clock(obj, "mTimeFlagTextView");
                if (clock12 != null && flag != null) {
                    return ((int) Math.ceil(steady(clock12, displayText(obj, clock12))
                            + flag.getPaint().measureText(flag.getText().toString())))
                            + intField(obj, "mSpace");
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "measure width failed", t);
        }
        return -1;
    }

    /**
     * Width of the text the clock is showing (or is about to show right after
     * a format change, before TextClock refreshes its text).
     */
    private static String displayText(Object obj, TextView clock) {
        CharSequence current = clock.getText();
        String value = current == null ? "" : current.toString();
        try {
            if (!enabled(obj)) return value;
            String date = dateText();
            if (value.startsWith(date)) return value;
            return date + GAP + "00:00";
        } catch (Throwable t) {
            return value;
        }
    }

    private static String dateText() {
        Locale locale = Locale.getDefault();
        String pattern = DateFormat.getBestDateTimePattern(locale, SKELETON);
        String value = new SimpleDateFormat(pattern, locale).format(new Date());
        if (value.isEmpty()) return value;
        int first = value.offsetByCodePoints(0, 1);
        return value.substring(0, first).toUpperCase(locale) + value.substring(first);
    }

    private static float steady(TextView view, String value) {
        TextPaint paint = view.getPaint();
        float widest = 0f;
        char widestDigit = '0';
        for (char digit = '0'; digit <= '9'; digit++) {
            float width = paint.measureText(String.valueOf(digit));
            if (width > widest) {
                widest = width;
                widestDigit = digit;
            }
        }
        StringBuilder text = new StringBuilder(value == null ? "" : value);
        for (int i = 0; i < text.length(); i++) {
            if (Character.isDigit(text.charAt(i))) {
                text.setCharAt(i, widestDigit);
            }
        }
        return paint.measureText(text.toString());
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static TextView clock(Object obj, String name) throws ReflectiveOperationException {
        Field field = obj.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (TextView) field.get(obj);
    }

    private static int intField(Object obj, String name) throws ReflectiveOperationException {
        Field field = obj.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(obj);
    }
}
