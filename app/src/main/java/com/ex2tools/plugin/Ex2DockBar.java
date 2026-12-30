package com.ex2tools.plugin;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Inject-класс дока SystemUI-плагина: слоты 4..12 и прозрачность (alpha 0..100).
 * Настройки читаются из Settings.System (ex2_status_dock_enabled,
 * ex2_status_dock_slots, ex2_status_bar_alpha). Только android/java.
 */
public final class Ex2DockBar {

    public static final String KEY_ENABLED = "ex2_status_dock_enabled";
    public static final String KEY_SLOTS = "ex2_status_dock_slots";
    public static final String KEY_ALPHA = "ex2_status_bar_alpha";
    private static final String TAG = "Ex2DockBar";
    private static final int STOCK_SLOTS = 4;
    private static final int MAX_SLOTS = 12;
    private static final String[] KEYS = {KEY_ENABLED, KEY_SLOTS, KEY_ALPHA};

    private static volatile Context cachedApp;
    private static volatile WeakReference<ViewGroup> container = new WeakReference<>(null);
    private static volatile ContentObserver observer;
    private static final Map<View, Drawable> ORIGINALS = new WeakHashMap<>();
    private static final Map<View, Drawable> OURS = new WeakHashMap<>();

    private Ex2DockBar() {
    }

    private static Context app(Context context) {
        if (context == null) return cachedApp;
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        return app;
    }

    private static int getInt(Context context, String key, int def) {
        try {
            return Settings.System.getInt(context.getContentResolver(), key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean isEnabled(Context context) {
        return context != null && getInt(context, KEY_ENABLED, 0) != 0;
    }

    public static int maxItems() {
        return maxSlots();
    }

    public static int maxSlots() {
        try {
            Context context = cachedApp;
            if (context == null) return STOCK_SLOTS;
            if (!isEnabled(context)) return STOCK_SLOTS;
            int chosen = Math.max(STOCK_SLOTS, Math.min(MAX_SLOTS,
                    getInt(context, KEY_SLOTS, STOCK_SLOTS)));
            ViewGroup view = container.get();
            if (view != null) {
                int most = Ex2BarFit.mostCells(view);
                if (most >= 0) chosen = Math.min(chosen, most);
            }
            return chosen;
        } catch (Throwable t) {
            Log.w(TAG, "maxSlots", t);
            return STOCK_SLOTS;
        }
    }

    public static int restSpan(int used) {
        return Math.max(0, maxSlots() - used);
    }

    public static void onDrag(Object dragLayout) {
        try {
            Object item = declared(dragLayout, "mDraggedItem").get(dragLayout);
            if (item == null) return;
            Field width = declared(item, "width");
            Field viewField = declared(item, "view");
            View view = (View) viewField.get(item);
            if (width.getInt(item) <= 0 && view != null && view.getWidth() > 0) {
                declared(item, "startLeft").setInt(item, view.getLeft());
                width.setInt(item, view.getWidth());
            }
        } catch (Throwable t) {
            Log.w(TAG, "onDrag", t);
        }
    }

    private static Field declared(Object obj, String name) throws Exception {
        Field f = obj.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    public static void attachContainer(final ViewGroup viewGroup) {
        if (viewGroup == null) return;
        try {
            Context context = app(viewGroup.getContext());
            if (context == null) return;
            cachedApp = context;
            container = new WeakReference<>(viewGroup);
            applyContainerState(context, viewGroup);
            Ex2BarFit.watch(viewGroup);
            final ContentResolver resolver = context.getContentResolver();
            final Handler main = new Handler(Looper.getMainLooper());
            final ContentObserver obs = new ContentObserver(main) {
                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    Context app = cachedApp;
                    if (app != null) applyContainerState(app, viewGroup);
                }

                @Override
                public void onChange(boolean selfChange) {
                    onChange(selfChange, null);
                }
            };
            final boolean[] registered = {false};
            final Runnable register = new Runnable() {
                @Override
                public void run() {
                    if (registered[0]) return;
                    try {
                        for (String key : KEYS) {
                            resolver.registerContentObserver(
                                    Settings.System.getUriFor(key), false, obs);
                        }
                        registered[0] = true;
                        observer = obs;
                    } catch (Throwable t) {
                        Log.w(TAG, "observer register", t);
                    }
                }
            };
            register.run();
            viewGroup.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    register.run();
                    Context app = cachedApp;
                    if (app != null) applyContainerState(app, viewGroup);
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    if (!registered[0]) return;
                    try {
                        resolver.unregisterContentObserver(obs);
                    } catch (Throwable ignored) {
                    }
                    registered[0] = false;
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "attachContainer", t);
        }
    }

    static void applyContainerState(Context context, ViewGroup viewGroup) {
        try {
            boolean enabled = isEnabled(context);
            int alpha = 100;
            if (enabled) {
                alpha = getInt(context, KEY_ALPHA, 100);
                if (alpha < 0) alpha = 0;
                if (alpha > 100) alpha = 100;
            }
            applyAlpha(viewGroup, alpha);
            Ex2BarFit.apply(viewGroup);
        } catch (Throwable t) {
            Log.w(TAG, "applyContainerState", t);
        }
    }

    private static void applyAlpha(ViewGroup viewGroup, int alpha) {
        ViewParent parent = viewGroup.getParent();
        if (!(parent instanceof ViewGroup)) return;
        ViewGroup parentGroup = (ViewGroup) parent;
        boolean restore = alpha >= 100;
        paint(parentGroup, restore, alpha, 0);
        for (int i = 0; i < parentGroup.getChildCount(); i++) {
            View child = parentGroup.getChildAt(i);
            if (child != viewGroup) paint(child, restore, alpha, 0);
        }
        for (ViewParent p = parentGroup.getParent(); p instanceof View; p = p.getParent()) {
            paint((View) p, restore, 0, 0);
        }
        if (!restore) allowSeeThrough(viewGroup);
    }

    private static void paint(View view, boolean restore, int alphaPct, int colorOverride) {
        Drawable background = view.getBackground();
        if (background != null && background != OURS.get(view)) {
            ORIGINALS.put(view, background);
        }
        Drawable original = ORIGINALS.get(view);
        if (original == null) return;
        if (restore) {
            if (background != original) view.setBackground(original);
            ORIGINALS.remove(view);
            OURS.remove(view);
            return;
        }
        Drawable replacement;
        if (colorOverride != 0 || original instanceof ColorDrawable) {
            int color = colorOverride != 0 ? colorOverride : ((ColorDrawable) original).getColor();
            replacement = new ColorDrawable(
                    (((Color.alpha(color) * alphaPct) / 100) << 24) | (color & 0xFFFFFF));
        } else {
            if (original.getConstantState() == null) return;
            replacement = original.getConstantState().newDrawable(view.getResources()).mutate();
            replacement.setAlpha((alphaPct * 255) / 100);
        }
        OURS.put(view, replacement);
        view.setBackground(replacement);
    }

    private static void allowSeeThrough(View view) {
        try {
            View root = view.getRootView();
            if (!(root.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) root.getLayoutParams();
            if (PixelFormat.formatHasAlpha(lp.format)) return;
            lp.format = PixelFormat.TRANSLUCENT;
            WindowManager wm = (WindowManager) view.getContext().getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) wm.updateViewLayout(root, lp);
        } catch (Throwable t) {
            Log.w(TAG, "allowSeeThrough", t);
        }
    }
}
