package com.ex2tools.iv.car;

import android.content.Context;
import android.os.Build;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Black/yellow reverse-camera theme, adapted from the StarApps Star UI
 * approach:
 *
 * <p>The whole stock {@code evsapp/rvc} directory is copied into the app's
 * device-protected storage (one copy per firmware fingerprint), the known
 * background/obstacle PNGs in that copy are replaced, and the copy directory
 * is bind-mounted over the stock directory. A single directory mount means
 * new/renamed files in another firmware keep working; the mount is removed
 * on toggle-off, reboot, update or self-uninstall. /system is never modified.
 */
public final class RvcBlackBackground {

    public static final String TARGET_BG =
            "/system/etc/automotive/evsapp/rvc/rvc_left_bg.png";
    public static final String TARGET_DIR =
            "/system/etc/automotive/evsapp/rvc";

    private static final String[] CANDIDATE_DIRS = {
            "/system/etc/automotive/evsapp/rvc",
            "/vendor/etc/automotive/evsapp/rvc",
            "/product/etc/automotive/evsapp/rvc",
            "/odm/etc/automotive/evsapp/rvc"
    };
    private static final String[] BG_NAMES = {
            "rvc_left_bg.png",
            "rvc_right_bg.png",
            "rvc_bg.png",
            "rvc_background.png"
    };
    private static final String[] YELLOW = {
            "avm_obstacle_distance_cm.png",
            "avm_obstacle_distance_num0.png",
            "avm_obstacle_distance_num1.png",
            "avm_obstacle_distance_num2.png",
            "avm_obstacle_distance_num3.png",
            "avm_obstacle_distance_num4.png",
            "avm_obstacle_distance_num5.png",
            "avm_obstacle_distance_num6.png",
            "avm_obstacle_distance_num7.png",
            "avm_obstacle_distance_num8.png",
            "avm_obstacle_distance_num9.png"
    };
    private static final String SERVICE = "evsapp";
    private static final String STAGE_ROOT = "rvc-overlay";
    private static final String COMPLETE = ".complete";

    private static volatile String lastMessage = "";
    private static final AtomicBoolean RETRYING = new AtomicBoolean(false);

    private RvcBlackBackground() {
    }

    public static synchronized boolean apply(Context c) {
        try {
            List<String> dirs = discoverDirs(c);
            if (dirs.isEmpty()) {
                lastMessage = "TARGET_MISSING";
                LogStore.add(c, "rvc black target missing (no evsapp/rvc directory)");
                return false;
            }
            List<String[]> prepared = new ArrayList<>();
            for (String stock : dirs) {
                File stage = prepareStage(c, stock);
                if (stage != null) prepared.add(new String[]{stock, stage.getAbsolutePath()});
            }
            if (prepared.isEmpty()) {
                if (lastMessage == null || lastMessage.isEmpty()) {
                    lastMessage = "STAGE_FAIL";
                }
                return false;
            }
            String out = PrivilegedShell.runBest(buildApplyScript(prepared),
                    "RVC_BIND_OK", 90000);
            lastMessage = shortOutput(out);
            boolean ok = out.contains("RVC_BIND_OK");
            LogStore.add(c, "rvc black apply " + prepared.size() + " dir(s): "
                    + lastMessage);
            return ok;
        } catch (Throwable t) {
            lastMessage = String.valueOf(t);
            LogStore.add(c, "rvc black apply error: " + t);
            return false;
        }
    }

    /**
     * Boot-safe entry point: a running directory mount survives an app update,
     * so reuse it instead of restarting the camera service a second time.
     */
    public static synchronized boolean applyIfNeeded(Context c) {
        if (isApplied(c)) {
            LogStore.add(c, "rvc black boot: already mounted");
            lastMessage = "ALREADY_MOUNTED";
            return true;
        }
        return apply(c);
    }

    /**
     * adbd and the camera service are not always ready when BOOT_COMPLETED is
     * delivered, so retry with increasing delays instead of failing once.
     */
    public static void scheduleBootRetries(Context context) {
        if (!Prefs.rvcBlackBackground(context) || !RETRYING.compareAndSet(false, true)) {
            return;
        }
        Context app = context.getApplicationContext();
        new Thread(() -> {
            long[] delays = {15_000L, 30_000L, 60_000L, 120_000L};
            long waited = 0L;
            try {
                for (long delay : delays) {
                    long sleep = delay - waited;
                    if (sleep > 0) Thread.sleep(sleep);
                    waited = delay;
                    if (!Prefs.rvcBlackBackground(app)) return;
                    if (applyIfNeeded(app)) {
                        LogStore.add(app, "rvc black retry: applied after " + delay + " ms");
                        return;
                    }
                }
                LogStore.add(app, "rvc black retry: gave up, last=" + lastMessage);
            } catch (InterruptedException ignored) {
            } finally {
                RETRYING.set(false);
            }
        }, "rvc-black-retry").start();
    }

    public static synchronized boolean remove(Context c) {
        try {
            String out = PrivilegedShell.runBest(buildRemoveScript(c),
                    "RVC_FREE", 90000);
            lastMessage = shortOutput(out);
            boolean ok = out.contains("RVC_FREE");
            LogStore.add(c, "rvc black remove " + (ok ? "ok: " : "failed: ") + lastMessage);
            return ok;
        } catch (Throwable t) {
            lastMessage = String.valueOf(t);
            LogStore.add(c, "rvc black remove error: " + t);
            return false;
        }
    }

    /** True only for a directory-level mount made from protected app storage. */
    public static boolean isApplied(Context c) {
        String script = "grep -E '^/data/[^ ]+ /(system|vendor|product|odm)/etc/automotive/evsapp/rvc ' "
                + "/proc/mounts >/dev/null 2>&1 && echo Y || echo N\n";
        String out = PrivilegedShell.runBest(script, "Y", 30_000);
        return out.trim().endsWith("Y");
    }

    public static String lastMessage() {
        return lastMessage == null ? "" : lastMessage;
    }

    // ---------------------------------------------------------------- discovery

    private static List<String> discoverDirs(Context c) {
        Set<String> out = new LinkedHashSet<>();
        for (String dir : CANDIDATE_DIRS) {
            File f = new File(dir);
            if (f.isDirectory()) out.add(dir);
        }
        if (out.isEmpty()) {
            // Some builds put the RVC resources under a different automotive
            // subtree; ask the privileged shell to locate directories named rvc.
            String script = "for root in /system/etc/automotive /vendor/etc/automotive "
                    + "/product/etc/automotive /odm/etc/automotive; do "
                    + "[ -d \"$root\" ] || continue; "
                    + "find \"$root\" -maxdepth 4 -type d -name rvc 2>/dev/null; done; "
                    + "echo RVC_DIRS_DONE\n";
            String outText = PrivilegedShell.runBest(script, "RVC_DIRS_DONE", 30_000);
            for (String line : outText.split("\\r?\\n")) {
                String p = line.trim();
                if (p.startsWith("/") && p.endsWith("/rvc")) out.add(p);
            }
        }
        return new ArrayList<>(out);
    }

    // ------------------------------------------------------------------ staging

    private static File prepareStage(Context c, String stockDir) {
        try {
            File stock = new File(stockDir);
            File[] files = stock.listFiles();
            if (files == null || files.length == 0) {
                lastMessage = "TARGET_EMPTY:" + stockDir;
                return null;
            }
            Context de = c.createDeviceProtectedStorageContext();
            File root = new File(de.getFilesDir(), STAGE_ROOT);
            String tag = fwTag(c, stockDir);
            File stage = new File(root, tag);
            if (new File(stage, COMPLETE).isFile() && stage.isDirectory()) {
                return stage;
            }
            deleteTree(stage);
            if (!stage.mkdirs() && !stage.isDirectory()) {
                lastMessage = "STAGE_MKDIR_FAIL";
                return null;
            }
            int copied = 0;
            for (File f : files) {
                if (f.isFile()) {
                    copyFile(f, new File(stage, f.getName()));
                    copied++;
                }
            }
            if (copied == 0) {
                lastMessage = "TARGET_EMPTY:" + stockDir;
                deleteTree(stage);
                return null;
            }

            byte[] blackData;
            try (InputStream black = c.getAssets().open("rvc_black_bg.png")) {
                blackData = readAll(black);
            } catch (Throwable t) {
                lastMessage = "SRC_FAIL";
                deleteTree(stage);
                return null;
            }
            int replacedBg = 0;
            for (File f : files) {
                if (!f.isFile() || !isBackgroundName(f.getName())) continue;
                writeBytes(new File(stage, f.getName()), blackData);
                replacedBg++;
            }
            if (replacedBg == 0) {
                lastMessage = "NO_BG_FILE:" + stockDir;
                deleteTree(stage);
                return null;
            }

            int replacedYellow = 0;
            for (String name : filesInStock(stock)) {
                if (!isYellowName(name)) continue;
                InputStream in = null;
                try {
                    in = c.getAssets().open("rvc_yellow/" + name);
                    writeStream(in, new File(stage, name));
                    replacedYellow++;
                } catch (Throwable ignored) {
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) { }
                }
            }
            makeReadable(stage);
            if (!new File(stage, COMPLETE).createNewFile()) {
                if (!new File(stage, COMPLETE).isFile()) {
                    lastMessage = "STAGE_MARKER_FAIL";
                    deleteTree(stage);
                    return null;
                }
            }
            LogStore.add(c, "rvc black stage " + stockDir + " -> " + stage
                    + " files=" + copied + " bg=" + replacedBg
                    + " yellow=" + replacedYellow);
            return stage;
        } catch (Throwable t) {
            lastMessage = "SRC_FAIL:" + t;
            LogStore.add(c, "rvc black stage error: " + t);
            return null;
        }
    }

    private static List<String> filesInStock(File stock) {
        List<String> out = new ArrayList<>();
        String[] names = stock.list();
        if (names != null) Arrays.sort(names);
        if (names != null) out.addAll(Arrays.asList(names));
        return out;
    }

    private static boolean isBackgroundName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".png")) return false;
        for (String n : BG_NAMES) if (n.equalsIgnoreCase(name)) return true;
        return lower.contains("_bg");
    }

    private static boolean isYellowName(String name) {
        if (name == null) return false;
        for (String n : YELLOW) if (n.equals(name)) return true;
        return name.matches("avm_obstacle_distance_(num\\d|cm)\\.png");
    }

    private static void copyFile(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from);
             OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) >= 0) {
            if (n > 0) out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void writeBytes(File to, byte[] data) throws IOException {
        try (OutputStream out = new FileOutputStream(to)) {
            out.write(data);
        }
    }

    private static void writeStream(InputStream in, File to) throws IOException {
        try (OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
        }
    }

    private static void makeReadable(File dir) {
        File[] list = dir.listFiles();
        if (list != null) {
            for (File f : list) {
                f.setReadable(true, false);
                if (f.isDirectory()) makeReadable(f);
                else f.setExecutable(false, false);
            }
        }
        dir.setReadable(true, false);
        dir.setExecutable(true, false);
    }

    private static String fwTag(Context c, String stockDir) {
        String raw = Build.FINGERPRINT + "|" + Build.DISPLAY + "|"
                + Build.VERSION.INCREMENTAL + "|" + stockDir;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("rvc-");
            for (int i = 0; i < 6; i++) sb.append(String.format(Locale.ROOT, "%02x", digest[i]));
            return sb.toString();
        } catch (Throwable t) {
            return "rvc-" + Integer.toHexString(raw.hashCode());
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] list = file.listFiles();
            if (list != null) for (File f : list) deleteTree(f);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    // ------------------------------------------------------------------- shell

    private static String buildApplyScript(List<String[]> prepared) {
        StringBuilder sh = new StringBuilder();
        sh.append("setenforce 0 2>/dev/null || true\n");
        sh.append("OK=0\n");
        for (String[] pair : prepared) {
            String dst = pair[0];
            String src = pair[1];
            appendUnmountLegacy(sh, dst);
            appendUnmountDir(sh, dst);
            sh.append("chcon -R u:object_r:system_file:s0 ").append(q(src))
                    .append(" 2>/dev/null || true\n");
            sh.append("chmod 755 ").append(q(src)).append(" 2>/dev/null || true\n");
            sh.append("chmod 644 ").append(q(src)).append("/* 2>/dev/null || true\n");
            sh.append("if mount --bind ").append(q(src)).append(' ').append(q(dst))
                    .append(" 2>&1; then\n");
            sh.append("  if grep -F ' ").append(dst)
                    .append(" ' /proc/mounts >/dev/null 2>&1; then\n");
            sh.append("    OK=$((OK+1)); echo BOUND:").append(dst).append("\n");
            sh.append("  else echo FAILBIND:").append(dst).append("; fi\n");
            sh.append("else echo FAILBIND:").append(dst).append("; fi\n");
        }
        sh.append("setprop ctl.restart ").append(SERVICE).append(" 2>/dev/null || true\n");
        sh.append("if [ \"$OK\" -gt 0 ]; then echo RVC_BIND_OK; else echo RVC_BIND_FAIL; fi\n");
        return sh.toString();
    }

    private static String buildRemoveScript(Context c) {
        StringBuilder sh = new StringBuilder();
        sh.append("for d in");
        for (String d : CANDIDATE_DIRS) sh.append(' ').append(q(d));
        // Include any extra dirs found by discovery so remove also works on
        // firmwares with a non-standard evsapp/rvc location.
        for (String d : discoverDirs(c)) sh.append(' ').append(q(d));
        sh.append("; do\n");
        sh.append("  [ -d \"$d\" ] || continue\n");
        sh.append("  for n in");
        for (String n : BG_NAMES) sh.append(' ').append(q(n));
        for (String n : YELLOW) sh.append(' ').append(q(n));
        sh.append("; do\n");
        sh.append("    _n=0; while grep -F \" $d/$n \" /proc/mounts >/dev/null 2>&1 ")
                .append("&& [ $_n -lt 12 ]; do umount \"$d/$n\" 2>/dev/null || ")
                .append("umount -l \"$d/$n\" 2>/dev/null || break; _n=$((_n+1)); done\n");
        sh.append("  done\n");
        sh.append("  _n=0; while grep -F \" $d \" /proc/mounts >/dev/null 2>&1 ")
                .append("&& [ $_n -lt 12 ]; do umount \"$d\" 2>/dev/null || ")
                .append("umount -l \"$d\" 2>/dev/null || break; _n=$((_n+1)); done\n");
        sh.append("done\n");
        sh.append("setprop ctl.restart ").append(SERVICE).append(" 2>/dev/null || true\n");
        sh.append("if grep -E ' /(system|vendor|product|odm)/etc/automotive/evsapp/rvc(/[^ ]*)? ' ")
                .append("/proc/mounts >/dev/null 2>&1; then echo RVC_STILL_MOUNTED; ")
                .append("else echo RVC_FREE; fi\n");
        return sh.toString();
    }

    private static void appendUnmountLegacy(StringBuilder sh, String dst) {
        sh.append("for n in");
        for (String n : BG_NAMES) sh.append(' ').append(q(n));
        for (String n : YELLOW) sh.append(' ').append(q(n));
        sh.append("; do _n=0; while grep -F \" ").append(dst)
                .append("/$n \" /proc/mounts >/dev/null 2>&1 && [ $_n -lt 12 ]; do ")
                .append("umount \"").append(dst).append("/$n\" 2>/dev/null || ")
                .append("umount -l \"").append(dst).append("/$n\" 2>/dev/null || break; ")
                .append("_n=$((_n+1)); done; done\n");
    }

    private static void appendUnmountDir(StringBuilder sh, String dst) {
        sh.append("_n=0; while grep -F \" ").append(dst)
                .append(" \" /proc/mounts >/dev/null 2>&1 && [ $_n -lt 12 ]; do ")
                .append("umount ").append(q(dst)).append(" 2>/dev/null || ")
                .append("umount -l ").append(q(dst)).append(" 2>/dev/null || break; ")
                .append("_n=$((_n+1)); done\n");
    }

    private static String q(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String shortOutput(String out) {
        if (out == null) return "";
        String value = out.replace('\n', ' ').trim();
        return value.length() > 700 ? value.substring(0, 700) : value;
    }
}
