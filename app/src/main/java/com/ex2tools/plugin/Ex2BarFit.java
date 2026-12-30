package com.ex2tools.plugin;

import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Подгонка размеров/drag-контейнера дока под число слотов (порт TafiBarFit).
 * Inject-класс для SystemUI-плагина: только android/java.
 */
public final class Ex2BarFit {

    public static final int MIN_ONE = 76;
    private static final String TAG = "Ex2BarFit";
    private static final int WIDE_PART = 22;
    private static final int WIDE_WHOLE = 23;
    private static final Map<View, Integer> SPANS = new WeakHashMap<>();
    private static final Map<View, Integer> PADDINGS = new WeakHashMap<>();
    private static final Map<View, Boolean> FITTED = new WeakHashMap<>();

    private Ex2BarFit() {
    }

    public static final class Load {
        public int fixed;
        public int margin;
        public int room;
        public int singles;
        public int size;
        public int temperature;
        public int wideCells;
        public int wideWidth;
        public int wides;

        int units() {
            return singles + wides + (temperature > 0 ? 1 : 0);
        }
    }

    public static int[] plan(Load load) {
        int max = Math.max(1, load.units() - 1);
        int floorDiv = Math.floorDiv(((load.room - (load.singles * load.size))
                - load.wideWidth) - load.temperature, max);
        int margin = load.margin * 2;
        if (floorDiv >= 0) {
            if ((((load.room - (load.singles * load.size)) - load.wideWidth)
                    - load.temperature) - (max * (load.margin * 2)) < load.margin) {
                margin = Math.min(floorDiv & (-2), margin - 2);
            }
            return new int[]{margin, load.size, 0};
        }
        int narrowRoom = (load.room - narrow(load.wideWidth)) - load.temperature;
        if (load.singles == 0) {
            return new int[]{0, load.size, 1};
        }
        int size = Math.max(MIN_ONE, Math.min(load.size, narrowRoom / load.singles));
        return new int[]{Math.max(0, (narrowRoom - (load.singles * size)) / max) & (-2), size, 1};
    }

    public static int moreCells(Load load) {
        int narrowRoom = ((load.room - load.temperature) - narrow(load.wideWidth))
                - (load.singles * MIN_ONE);
        if (narrowRoom >= narrow((load.size * 2) + (load.margin * 2))) {
            return narrowRoom / MIN_ONE;
        }
        return narrowRoom >= MIN_ONE ? 1 : 0;
    }

    private static int narrow(int i) {
        return ((i * WIDE_PART) + WIDE_WHOLE - 1) / WIDE_WHOLE;
    }

    public static boolean overflows(Load load) {
        return ((load.singles * MIN_ONE) + narrow(load.wideWidth)) + load.temperature > load.room;
    }

    static boolean overflows(ViewGroup viewGroup) {
        Load load = load(viewGroup);
        return load != null && (overflows(load)
                || (load.singles - load.fixed) + load.wideCells > Ex2DockBar.maxItems());
    }

    static int mostCells(ViewGroup viewGroup) {
        Load load = load(viewGroup);
        if (load == null) return -1;
        return moreCells(load) + (load.singles - load.fixed) + load.wideCells;
    }

    static void watch(final ViewGroup viewGroup) {
        final ViewGroup drag = (ViewGroup) find(viewGroup, "drag_layout");
        if (drag == null) return;
        drag.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                Ex2BarFit.apply(viewGroup);
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
                Ex2BarFit.apply(viewGroup);
            }
        });
        viewGroup.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol) return;
            viewGroup.post(() -> Ex2BarFit.apply(viewGroup));
        });
    }

    static void apply(ViewGroup viewGroup) {
        try {
            Load load = load(viewGroup);
            if (load == null) return;
            int[] plan = plan(load);
            if (plan[0] < load.margin * 2) {
                FITTED.put(viewGroup, true);
            } else if (!FITTED.containsKey(viewGroup)) {
                return;
            }
            int margin = plan[0];
            int size = plan[1];
            int half = margin / 2;
            boolean full = margin == load.margin * 2;
            View gridNav = find(viewGroup, "grid_nav");
            View carSettings = find(viewGroup, "car_settings");
            button(gridNav, size, load.size);
            button(carSettings, size, load.size);
            start(carSettings, margin);
            start(find(viewGroup, "hvac_temp_level"), margin);
            ViewGroup drag = (ViewGroup) find(viewGroup, "drag_layout");
            int padLeft = full ? dimen(viewGroup, "bottom_bar_hvac_temp_left_margin") : half;
            if (drag != null) {
                if (drag.getPaddingLeft() != padLeft) {
                    drag.setPadding(padLeft, drag.getPaddingTop(),
                            drag.getPaddingRight(), drag.getPaddingBottom());
                }
                for (int i = 0; i < drag.getChildCount(); i++) {
                    View child = drag.getChildAt(i);
                    ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) child.getLayoutParams();
                    int span = span(child, load.size, load.margin);
                    int width = span == 1 ? size
                            : (plan[2] == 1 ? narrow(wide(span, load)) : wide(span, load));
                    if (lp.width != width || lp.leftMargin != half || lp.rightMargin != half) {
                        lp.width = width;
                        lp.leftMargin = half;
                        lp.rightMargin = half;
                        child.setLayoutParams(lp);
                    }
                    if (span == 1 && child instanceof ViewGroup) {
                        padding(((ViewGroup) child).getChildAt(0), size, load.size);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "apply", t);
        }
    }

    private static Load load(ViewGroup viewGroup) {
        try {
            ViewGroup drag = (ViewGroup) find(viewGroup, "drag_layout");
            View center = find(viewGroup, "center_region");
            View right = find(viewGroup, "right_region");
            Load load = new Load();
            load.size = dimen(viewGroup, "shortcut_item_size");
            load.margin = dimen(viewGroup, "shortcut_item_margin");
            if (drag != null && center != null && right != null
                    && viewGroup.getWidth() > 0 && load.size > 0) {
                load.room = (viewGroup.getWidth() - center.getPaddingStart())
                        - ((ViewGroup.MarginLayoutParams) right.getLayoutParams()).getMarginEnd();
                if (visible(find(viewGroup, "grid_nav"))) load.singles++;
                if (visible(find(viewGroup, "car_settings"))) load.singles++;
                load.fixed = load.singles;
                View temp = find(viewGroup, "hvac_temp_level");
                if (visible(temp)) {
                    load.temperature = Math.max(0, temp.getLayoutParams().width);
                }
                for (int i = 0; i < drag.getChildCount(); i++) {
                    int span = span(drag.getChildAt(i), load.size, load.margin);
                    if (span == 1) {
                        load.singles++;
                    } else {
                        load.wides++;
                        load.wideCells += span;
                        load.wideWidth += wide(span, load);
                    }
                }
                return load;
            }
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "load", t);
            return null;
        }
    }

    private static int span(View view, int size, int margin) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        Integer cached = SPANS.get(view);
        int gap = margin * 2;
        int unit = size + gap;
        int count = (lp.width + gap) / unit;
        boolean standard = lp.leftMargin == margin && count >= 1
                && (lp.width + gap) % unit == 0;
        if (cached != null && !standard) return cached;
        int value = Math.max(1, count);
        SPANS.put(view, value);
        return value;
    }

    private static int wide(int span, Load load) {
        return (load.size * span) + ((span - 1) * 2 * load.margin);
    }

    private static void button(View view, int width, int size) {
        if (view == null) return;
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp.width != width) {
            lp.width = width;
            view.setLayoutParams(lp);
        }
        padding(view, width, size);
    }

    private static void padding(View view, int width, int size) {
        if (view == null || !view.getClass().getName().endsWith("CarSystemBarButton")) return;
        Integer original = PADDINGS.get(view);
        if (original == null) {
            original = view.getPaddingLeft();
            PADDINGS.put(view, original);
        }
        int pad = Math.max(0, original - (((size - width) + 1) / 2));
        if (view.getPaddingLeft() == pad && view.getPaddingRight() == pad) return;
        view.setPadding(pad, view.getPaddingTop(), pad, view.getPaddingBottom());
    }

    private static void start(View view, int margin) {
        if (view == null) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        if (lp.getMarginStart() == margin) return;
        lp.setMarginStart(margin);
        view.setLayoutParams(lp);
    }

    private static boolean visible(View view) {
        return view != null && view.getVisibility() == View.VISIBLE;
    }

    static View find(View view, String name) {
        int id = id(view, name, "id");
        return id == 0 ? null : view.findViewById(id);
    }

    private static int dimen(View view, String name) {
        int id = id(view, name, "dimen");
        return id == 0 ? 0 : view.getResources().getDimensionPixelSize(id);
    }

    private static int id(View view, String name, String type) {
        return view.getResources().getIdentifier(name, type, view.getContext().getPackageName());
    }
}
