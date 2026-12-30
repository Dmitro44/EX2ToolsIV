package com.ex2tools.plugin;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewParent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Inject-класс SystemUI-плагина: цифровая температура вместо ползунка в нижней панели.
 *
 * <p>Хук ставится в {@code hvacapi.widget.TemperatureView} и
 * {@code hvacapi.widget.DockOSDTemperatureView}: {@code setTemperatureToItem(int)}
 * запоминает температуру для View, {@code onDraw(Canvas)} рисует «22°» вместо
 * ползунка и возвращает true (штатная отрисовка тогда пропускается).
 * Включается через {@code Settings.Global "ex2_hvac_digital" = 1} (тумблер
 * «Цифровая температура» в приложении). Только android.* API.</p>
 */
public final class Ex2TempBar {

    public static final String KEY = "ex2_hvac_digital";
    private static final String TAG = "Ex2TempBar";

    private static Field currentTempField;
    private static boolean currentTempLooked;
    private static boolean observing;
    private static final Map<View, Integer> TEMPS = new WeakHashMap<>();
    private static final Paint PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static volatile int enabled = -1;

    private Ex2TempBar() {
    }

    public static void setTemp(View view, int temp) {
        if (view == null) return;
        try {
            synchronized (TEMPS) {
                TEMPS.put(view, temp);
            }
            watch(view.getContext());
            view.invalidate();
        } catch (Throwable t) {
            Log.w(TAG, "setTemp", t);
        }
    }

    /** Рисует цифры поверх TemperatureView. true — штатный onDraw не нужен. */
    public static boolean draw(View view, Canvas canvas) {
        if (view == null || canvas == null) return false;
        try {
            Context context = view.getContext();
            watch(context);
            if (!isEnabled(context)) return false;
            String text = text(view);
            if (text == null) return false;
            style(view);
            Paint.FontMetrics fm = PAINT.getFontMetrics();
            float x = view.getWidth() / 2.0f;
            float y = view.getHeight() / 2.0f - (fm.ascent + fm.descent) / 2.0f;
            canvas.drawText(text, x, y, PAINT);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "draw", t);
            return false;
        }
    }

    private static String text(View view) {
        float precise = precise(view);
        if (precise < 10.0f || precise > 40.0f) {
            Integer value;
            synchronized (TEMPS) {
                value = TEMPS.get(view);
            }
            if (value == null) return null;
            precise = value;
        } else {
            // Если точное значение из mCurrentTemp есть, а setTemperatureToItem
            // ещё не вызывался — без записи в TEMPS тоже показываем.
        }
        if (precise < 10.0f || precise > 40.0f) return null;
        int tenths = Math.round(precise * 10.0f);
        int frac = tenths % 10;
        return frac == 0 ? (tenths / 10) + "°"
                : (tenths / 10) + "." + Math.abs(frac) + "°";
    }

    /** Ищет float-поле mCurrentTemp (точная уставка) у View и его родителей. */
    private static float precise(View view) {
        int depth = 0;
        for (ViewParent parent = view.getParent(); depth < 4 && parent != null;
             parent = parent.getParent(), depth++) {
            try {
                Field field = field(parent);
                if (field != null) return field.getFloat(parent);
            } catch (Throwable ignored) {
            }
        }
        return Float.NaN;
    }

    private static Field field(Object obj) {
        if (currentTempLooked && currentTempField != null) {
            if (currentTempField.getDeclaringClass().isInstance(obj)) return currentTempField;
            return null;
        }
        for (Class<?> cls = obj.getClass(); cls != null && cls != Object.class;
             cls = cls.getSuperclass()) {
            try {
                Field f = cls.getDeclaredField("mCurrentTemp");
                if (f.getType() == float.class) {
                    f.setAccessible(true);
                    currentTempField = f;
                    currentTempLooked = true;
                    return f;
                }
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static void style(View view) {
        Context context = view.getContext();
        Resources res = context.getResources();
        String pkg = context.getPackageName();
        int id = res.getIdentifier("font_px_36", "dimen", pkg);
        float size = id != 0 ? res.getDimension(id) : 36.0f;
        if (view.getHeight() > 0) {
            size = Math.min(size, view.getHeight() * 0.9f);
        }
        int color = 0xFFFFFFFF;
        int attr = res.getIdentifier("colorLabelLevel1", "attr", pkg);
        TypedValue tv = new TypedValue();
        if (attr != 0 && context.getTheme().resolveAttribute(attr, tv, true)) {
            if (tv.resourceId != 0) {
                color = context.getColor(tv.resourceId);
            } else {
                color = tv.data;
            }
        }
        PAINT.setColor(color);
        PAINT.setTextSize(Math.max(8.0f, size));
        PAINT.setTextAlign(Paint.Align.CENTER);
        PAINT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private static boolean isEnabled(Context context) {
        int value = enabled;
        if (value < 0) {
            int on = 0;
            try {
                on = Settings.Global.getInt(context.getContentResolver(), KEY, 0);
            } catch (Throwable ignored) {
            }
            value = on == 1 ? 1 : 0;
            enabled = value;
        }
        return value == 1;
    }

    private static synchronized void watch(Context context) {
        if (observing || context == null) return;
        observing = true;
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        ContentResolver resolver = app.getContentResolver();
        resolver.registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new Changed(new Handler(Looper.getMainLooper()), resolver));
        Log.i(TAG, "digital temperature bar ready");
    }

    private static final class Changed extends ContentObserver {
        private final ContentResolver resolver;

        Changed(Handler handler, ContentResolver resolver) {
            super(handler);
            this.resolver = resolver;
        }

        @Override
        public void onChange(boolean selfChange) {
            try {
                int on = Settings.Global.getInt(resolver, KEY, 0);
                enabled = on == 1 ? 1 : 0;
                ArrayList<View> views;
                synchronized (TEMPS) {
                    views = new ArrayList<>(TEMPS.keySet());
                }
                for (View view : views) {
                    if (view != null) view.invalidate();
                }
            } catch (Throwable t) {
                Log.w(TAG, "onChange", t);
            }
        }
    }
}
