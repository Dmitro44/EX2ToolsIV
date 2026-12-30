package com.ex2tools.iv.split;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.IBinder;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.apps.AppsRepository;
import com.ex2tools.iv.apps.InstalledApp;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Android 9 split-screen glue: talks to IActivityManager through reflection.
 * All blocking methods must be called from a worker thread.
 */
public final class SplitScreenController {

    public static final int WINDOWING_MODE_FULLSCREEN = 1;
    public static final int WINDOWING_MODE_SPLIT_PRIMARY = 3;
    public static final int WINDOWING_MODE_SPLIT_SECONDARY = 4;
    private static final int ACTIVITY_TYPE_STANDARD = 1;
    private static final int ACTIVITY_TYPE_HOME = 2;

    private static final Object LOCK = new Object();
    private static final Object IAM_LOCK = new Object();
    private static Object sIam;

    public static volatile boolean isActiveCached;

    private SplitScreenController() {
    }

    public static final class Result {
        public final boolean ok;
        public final String message;

        private Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message == null ? "" : message;
        }

        static Result success() {
            return new Result(true, "");
        }

        public static Result failure(String message) {
            return new Result(false, message);
        }
    }

    public static final class State {
        public int primaryStackId = -1;
        public int secondaryStackId = -1;
        public int leftTaskId = -1;
        public int rightTaskId = -1;
        public String leftPackage = "";
        public String rightPackage = "";
        public final Rect leftBounds = new Rect();
        public final Rect rightBounds = new Rect();
        public boolean active;

        public boolean hasSplitStacks() {
            return primaryStackId >= 0 || secondaryStackId >= 0;
        }
    }

    private static final class Stack {
        int id = -1;
        int mode = 0;
        int activityType = 0;
        boolean visible;
        boolean hasTask;
        int topTaskId = -1;
        String topPackage = "";
        final Rect bounds = new Rect();
        int[] taskIds = new int[0];
    }

    private static Object iam() throws Exception {
        synchronized (IAM_LOCK) {
            if (sIam != null) return sIam;
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class)
                    .invoke(null, "activity");
            if (binder == null) throw new IllegalStateException("activity service unavailable");
            Class<?> stub = Class.forName("android.app.IActivityManager$Stub");
            sIam = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
            return sIam;
        }
    }

    private static Object callIam(String name, Class<?>[] sig, Object... args) throws Exception {
        Object iam = iam();
        Class<?> iface = Class.forName("android.app.IActivityManager");
        Method method = iface.getMethod(name, sig);
        return method.invoke(iam, args);
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable t) {
                try {
                    Field f = c.getField(name);
                    f.setAccessible(true);
                    return f;
                } catch (Throwable ignored2) {
                }
            }
        }
        return null;
    }

    private static Object field(Object obj, String name) {
        if (obj == null) return null;
        try {
            Field f = findField(obj.getClass(), name);
            return f == null ? null : f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int intField(Object obj, String name, int fallback) {
        Object v = field(obj, name);
        return v instanceof Integer ? (Integer) v : fallback;
    }

    private static boolean boolField(Object obj, String name) {
        Object v = field(obj, name);
        return v instanceof Boolean && (Boolean) v;
    }

    private static int[] intArrayField(Object obj, String name) {
        Object v = field(obj, name);
        return v instanceof int[] ? (int[]) v : new int[0];
    }

    private static Stack readStack(Object info) {
        Stack s = new Stack();
        s.id = intField(info, "stackId", -1);
        Object bounds = field(info, "bounds");
        if (bounds instanceof Rect) s.bounds.set((Rect) bounds);
        s.visible = boolField(info, "visible");
        s.taskIds = intArrayField(info, "taskIds");
        if (s.taskIds != null && s.taskIds.length > 0) {
            s.hasTask = true;
            s.topTaskId = s.taskIds[0];
        }
        Object top = field(info, "topActivity");
        if (top instanceof ComponentName) {
            String pkg = ((ComponentName) top).getPackageName();
            s.topPackage = pkg == null ? "" : pkg;
            if (s.topTaskId < 0) s.hasTask = true;
        }
        Object config = field(info, "configuration");
        if (config != null) {
            try {
                Object wc = config.getClass().getField("windowConfiguration").get(config);
                if (wc != null) {
                    s.mode = (Integer) wc.getClass().getMethod("getWindowingMode").invoke(wc);
                    s.activityType = (Integer) wc.getClass().getMethod("getActivityType").invoke(wc);
                }
            } catch (Throwable ignored) {
            }
        }
        return s;
    }

    public static State readState() {
        State state = new State();
        try {
            Object raw = callIam("getAllStackInfos", new Class<?>[0]);
            if (raw instanceof List) {
                Stack primary = null;
                Stack secondary = null;
                for (Object info : (List<?>) raw) {
                    if (info == null) continue;
                    Stack s = readStack(info);
                    if (s.id < 0) continue;
                    if (s.mode == WINDOWING_MODE_SPLIT_PRIMARY) {
                        if (primary == null || (s.visible && !primary.visible)) primary = s;
                    } else if (s.mode == WINDOWING_MODE_SPLIT_SECONDARY
                            && s.activityType == ACTIVITY_TYPE_STANDARD && s.visible) {
                        if (secondary == null || s.hasTask) secondary = s;
                    }
                }
                if (primary != null) {
                    state.primaryStackId = primary.id;
                    state.leftTaskId = primary.topTaskId;
                    state.leftPackage = primary.topPackage;
                    state.leftBounds.set(primary.bounds);
                }
                if (secondary != null) {
                    state.secondaryStackId = secondary.id;
                    state.rightTaskId = secondary.topTaskId;
                    state.rightPackage = secondary.topPackage;
                    state.rightBounds.set(secondary.bounds);
                }
                state.active = primary != null && secondary != null
                        && primary.hasTask && secondary.hasTask
                        && !state.leftPackage.isEmpty()
                        && !state.rightPackage.isEmpty()
                        && primary.visible && secondary.visible;
            }
        } catch (Throwable ignored) {
        }
        isActiveCached = state.active;
        return state;
    }

    public static boolean isSplitActive(Context c) {
        try {
            State state = readState();
            return state.active;
        } catch (Throwable t) {
            return isActiveCached;
        }
    }

    private static List<?> getTasks() throws Exception {
        Object raw = callIam("getTasks", new Class<?>[]{int.class}, 100);
        return raw instanceof List ? (List<?>) raw : new ArrayList<>();
    }

    private static int taskIdOf(Object taskInfo) {
        int id = intField(taskInfo, "id", Integer.MIN_VALUE);
        if (id == Integer.MIN_VALUE) id = intField(taskInfo, "taskId", -1);
        return id;
    }

    private static int findTaskForPackage(Context c, String pkg) {
        try {
            for (Object task : getTasks()) {
                if (task == null) continue;
                Object top = field(task, "topActivity");
                Object base = field(task, "baseActivity");
                String topPkg = top instanceof ComponentName ? ((ComponentName) top).getPackageName() : "";
                String basePkg = base instanceof ComponentName ? ((ComponentName) base).getPackageName() : "";
                if (pkg.equals(topPkg) || pkg.equals(basePkg)) {
                    int id = taskIdOf(task);
                    if (id >= 0) return id;
                }
            }
        } catch (Throwable t) {
            LogStore.add(c, "split: findTask failed: " + t);
        }
        return -1;
    }

    private static int waitForTask(Context c, String pkg, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            int id = findTaskForPackage(c, pkg);
            if (id >= 0) return id;
            sleep(120);
        }
        return -1;
    }

    private static int waitForNoSplit(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            State st = readState();
            if (st.primaryStackId < 0 && st.secondaryStackId < 0) return 0;
            sleep(100);
        }
        return -1;
    }

    public static Intent launchIntent(Context c, String pkg) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return null;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return i;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void startWithWindowingMode(Context c, Intent intent, int mode) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ActivityOptions options = ActivityOptions.makeBasic();
            ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class)
                    .invoke(options, mode);
            c.startActivity(intent, options.toBundle());
            return;
        } catch (Throwable t) {
            LogStore.add(c, "split: ActivityOptions windowingMode failed: " + t);
        }
        Bundle bundle = new Bundle();
        bundle.putInt("android.activity.windowingMode", mode);
        c.startActivity(intent, bundle);
    }

    public static Result openPair(Context context, String leftPkg, String rightPkg) {
        synchronized (LOCK) {
            Context c = context.getApplicationContext();
            if (leftPkg == null || rightPkg == null || leftPkg.isEmpty() || rightPkg.isEmpty()) {
                return Result.failure("empty package");
            }
            if (leftPkg.equals(rightPkg)) {
                return Result.failure("same package");
            }
            if (launchIntent(c, leftPkg) == null || launchIntent(c, rightPkg) == null) {
                return Result.failure("launcher intent unavailable");
            }
            collapseInternal(c);
            sleep(250);

            Intent leftIntent = launchIntent(c, leftPkg);
            try {
                c.startActivity(leftIntent);
            } catch (Throwable t) {
                LogStore.add(c, "split: start left failed: " + t);
                return Result.failure("start left: " + t);
            }
            int leftTask = waitForTask(c, leftPkg, 4000L);
            if (leftTask < 0) leftTask = waitForTask(c, leftPkg, 1500L);
            if (leftTask < 0) {
                LogStore.add(c, "split: left task not found for " + leftPkg);
                return Result.failure("left task not found");
            }

            // Put the left task into split-screen-primary without asking
            // SystemUI recents to open (this ROM has no Recents/Divider service).
            int primaryStack = -1;
            try {
                callIam("setTaskWindowingModeSplitScreenPrimary",
                        new Class<?>[]{int.class, int.class, boolean.class,
                                boolean.class, Rect.class, boolean.class},
                        leftTask, 0, true, true, null, false);
            } catch (Throwable t) {
                LogStore.add(c, "split: setTaskWindowingModeSplitScreenPrimary failed: " + t);
            }
            long deadline = System.currentTimeMillis() + 2500L;
            while (System.currentTimeMillis() < deadline) {
                State st = readState();
                if (st.primaryStackId >= 0) {
                    primaryStack = st.primaryStackId;
                    break;
                }
                sleep(120);
            }
            if (primaryStack < 0) {
                // Fallback: start the right app with preferred primary mode, which
                // creates the split stacks, then move the left task into primary.
                LogStore.add(c, "split: direct split failed, trying windowingMode fallback");
                try {
                    startWithWindowingMode(c, launchIntent(c, rightPkg),
                            WINDOWING_MODE_SPLIT_PRIMARY);
                } catch (Throwable t) {
                    LogStore.add(c, "split: fallback start right failed: " + t);
                }
                deadline = System.currentTimeMillis() + 4500L;
                while (System.currentTimeMillis() < deadline) {
                    State st = readState();
                    if (st.primaryStackId >= 0) {
                        primaryStack = st.primaryStackId;
                        break;
                    }
                    sleep(120);
                }
                if (primaryStack >= 0) {
                    try {
                        callIam("moveTaskToStack",
                                new Class<?>[]{int.class, int.class, boolean.class},
                                leftTask, primaryStack, true);
                    } catch (Throwable t) {
                        LogStore.add(c, "split: fallback move left failed: " + t);
                    }
                }
            }
            if (primaryStack < 0) {
                LogStore.add(c, "split: primary split stack not created");
                return Result.failure("primary stack not created");
            }

            // Launch the right app into the secondary half.
            try {
                startWithWindowingMode(c, launchIntent(c, rightPkg),
                        WINDOWING_MODE_SPLIT_SECONDARY);
            } catch (Throwable t) {
                LogStore.add(c, "split: start right failed: " + t);
                return Result.failure("start right: " + t);
            }

            State st = readState();
            deadline = System.currentTimeMillis() + 5000L;
            boolean retriedRight = false;
            while (System.currentTimeMillis() < deadline) {
                st = readState();
                if (st.active && leftPkg.equals(st.leftPackage)
                        && rightPkg.equals(st.rightPackage)) break;
                if (!retriedRight && System.currentTimeMillis() > deadline - 3000L) {
                    retriedRight = true;
                    try {
                        startWithWindowingMode(c, launchIntent(c, rightPkg),
                                WINDOWING_MODE_SPLIT_SECONDARY);
                    } catch (Throwable ignored) {
                    }
                }
                sleep(150);
            }
            st = readState();
            if (st.active && leftPkg.equals(st.leftPackage) && rightPkg.equals(st.rightPackage)) {
                LogStore.add(c, "split: opened " + leftPkg + " | " + rightPkg
                        + " primary=" + st.primaryStackId + " secondary=" + st.secondaryStackId);
                return Result.success();
            }
            LogStore.add(c, "split: open result active=" + st.active + " left=" + st.leftPackage
                    + " right=" + st.rightPackage + " primary=" + st.primaryStackId
                    + " secondary=" + st.secondaryStackId);
            return Result.failure("split state mismatch L=" + st.leftPackage + " R=" + st.rightPackage);
        }
    }

    private static boolean movePrimaryOut(Context c, State st) {
        if (st.primaryStackId < 0) return false;
        try {
            Object raw = callIam("getAllStackInfos", new Class<?>[0]);
            if (!(raw instanceof List)) return false;
            int fullscreenStack = -1;
            for (Object info : (List<?>) raw) {
                if (info == null) continue;
                Stack s = readStack(info);
                if (s.mode == WINDOWING_MODE_FULLSCREEN
                        && s.activityType == ACTIVITY_TYPE_STANDARD && s.id >= 0) {
                    fullscreenStack = s.id;
                    break;
                }
            }
            if (fullscreenStack < 0) return false;
            Object rawTasks = callIam("getTasks", new Class<?>[]{int.class}, 100);
            if (!(rawTasks instanceof List)) return false;
            List<Integer> toMove = new ArrayList<>();
            for (Object task : (List<?>) rawTasks) {
                if (task == null) continue;
                int stackId = intField(task, "stackId", -2);
                if (stackId == st.primaryStackId) {
                    int id = taskIdOf(task);
                    if (id >= 0) toMove.add(id);
                }
            }
            if (toMove.isEmpty()) return false;
            for (int taskId : toMove) {
                callIam("moveTaskToStack", new Class<?>[]{int.class, int.class, boolean.class},
                        taskId, fullscreenStack, true);
            }
            return true;
        } catch (Throwable t) {
            LogStore.add(c, "split: move primary out failed: " + t);
            return false;
        }
    }

    private static void collapseInternal(Context c) {
        State st = readState();
        if (!st.hasSplitStacks() && !st.active) return;
        try {
            callIam("dismissSplitScreenMode", new Class<?>[]{boolean.class}, false);
        } catch (Throwable t) {
            LogStore.add(c, "split: dismissSplitScreenMode failed: " + t);
        }
        long deadline = System.currentTimeMillis() + 900L;
        while (System.currentTimeMillis() < deadline) {
            State now = readState();
            if (now.primaryStackId < 0 && now.secondaryStackId < 0) return;
            sleep(100);
        }
        State now = readState();
        if (now.primaryStackId >= 0) movePrimaryOut(c, now);
        deadline = System.currentTimeMillis() + 900L;
        while (System.currentTimeMillis() < deadline) {
            State cur = readState();
            if (cur.primaryStackId < 0 && cur.secondaryStackId < 0) return;
            sleep(100);
        }
        LogStore.add(c, "split: collapse still has stacks " + readState().primaryStackId
                + "/" + readState().secondaryStackId);
    }

    public static Result collapse(Context context) {
        synchronized (LOCK) {
            Context c = context.getApplicationContext();
            collapseInternal(c);
            isActiveCached = false;
            return Result.success();
        }
    }

    public static Result collapseToHome(Context context) {
        synchronized (LOCK) {
            Context c = context.getApplicationContext();
            collapseInternal(c);
            isActiveCached = false;
            try {
                Intent home = new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(home);
            } catch (Throwable t) {
                LogStore.add(c, "split: go home failed: " + t);
            }
            return Result.success();
        }
    }

    public static void resizePrimary(Context context, int primaryStackId, int dividerX, int height) {
        if (primaryStackId < 0 || dividerX <= 0 || height <= 0) return;
        try {
            Rect bounds = new Rect(0, 0, dividerX, height);
            callIam("resizeStack", new Class<?>[]{int.class, Rect.class, boolean.class,
                            boolean.class, boolean.class, int.class},
                    primaryStackId, bounds, false, false, false, -1);
        } catch (Throwable t) {
            LogStore.add(context, "split: resize failed: " + t);
        }
    }

    public static int screenHeight(Context c) {
        return c.getResources().getDisplayMetrics().heightPixels;
    }

    public static int screenWidth(Context c) {
        return c.getResources().getDisplayMetrics().widthPixels;
    }

    public static boolean isResizeable(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(pkg);
            ResolveInfo ri = pm.resolveActivity(main, 0);
            if (ri == null || ri.activityInfo == null) return true;
            Field f = findField(ActivityInfo.class, "resizeMode");
            if (f == null) return true;
            int mode = f.getInt(ri.activityInfo);
            return mode != 0;
        } catch (Throwable t) {
            return true;
        }
    }

    public static List<InstalledApp> loadSplitApps(Context context) {
        Context c = context.getApplicationContext();
        List<InstalledApp> all = AppsRepository.loadLaunchable(c);
        List<InstalledApp> out = new ArrayList<>();
        String home = homePackage(c);
        for (InstalledApp app : all) {
            if (app.packageName == null || app.packageName.isEmpty()) continue;
            if (app.packageName.equals(home)) continue;
            if (!isResizeable(c, app.packageName)) continue;
            out.add(app);
        }
        return out;
    }

    public static String homePackage(Context c) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = c.getPackageManager().resolveActivity(home,
                    PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) return ri.activityInfo.packageName;
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static boolean isHomeForeground(Context c) {
        String home = homePackage(c);
        if (home.isEmpty()) return false;
        try {
            Object raw = callIam("getTasks", new Class<?>[]{int.class}, 1);
            if (raw instanceof List && !((List<?>) raw).isEmpty()) {
                Object task = ((List<?>) raw).get(0);
                Object top = field(task, "topActivity");
                if (top instanceof ComponentName) {
                    return home.equals(((ComponentName) top).getPackageName());
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static String labelFor(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    public static Drawable iconFor(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        try {
            return c.getPackageManager().getApplicationIcon(pkg);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
