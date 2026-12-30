package com.ex2tools.iv.car;

import android.content.Context;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Optional third-party video driver (vcodec642).
 *
 * <p>The driver is copied to /data/local/ex2-video and bind-mounted over
 * /vendor/lib/libvcodecdrv.so, then mediacodec is restarted. /vendor is not
 * modified; disabling unmounts the file again and a reboot also restores the
 * stock driver. This mirrors the Star Optimizer approach.</p>
 */
public final class VideoDriver {

    public static final String ASSET = "vcodec642.so";
    public static final String MD5 = "84fc8f9d2f2ba44a4a15a04d7259f6b7";
    private static final String STAGE_DIR = "/data/local/ex2-video";
    private static final String STAGE = STAGE_DIR + "/vcodec642.so";
    private static final String TARGET = "/vendor/lib/libvcodecdrv.so";
    private static final AtomicBoolean RETRYING = new AtomicBoolean(false);
    private static volatile String lastMessage = "";

    private VideoDriver() {
    }

    public static synchronized boolean apply(Context context, boolean enable) {
        File staged = prepare(context);
        if (staged == null) return false;
        String script = enable ? enableScript(staged.getAbsolutePath()) : disableScript();
        String marker = enable ? "VIDEO_DRIVER_OK" : "VIDEO_DRIVER_REMOVED";
        String out = PrivilegedShell.runBest(script, marker, 45000);
        boolean ok = out != null && out.contains(marker);
        lastMessage = shortOutput(out);
        LogStore.add(context, "video driver " + (enable ? "apply" : "remove")
                + ": " + (ok ? "ok" : "fail") + " " + lastMessage);
        return ok;
    }

    /** Returns true when our staged copy is currently mounted over the vendor driver. */
    public static boolean isApplied(Context context) {
        String script = "STAGE=" + q(STAGE) + "\n"
                + "DST=" + q(TARGET) + "\n"
                + "[ -f \"$STAGE\" ] && [ \"$(stat -c %i \"$DST\" 2>/dev/null)\" "
                + "= \"$(stat -c %i \"$STAGE\" 2>/dev/null)\" ] "
                + "&& echo VIDEO_DRIVER_BOUND || echo VIDEO_DRIVER_NOT_BOUND\n";
        String out = PrivilegedShell.runBest(script, "VIDEO_DRIVER_BOUND", 15000);
        return out != null && out.contains("VIDEO_DRIVER_BOUND");
    }

    /** Re-applies the persisted choice after reboot (bind mounts do not survive). */
    public static void scheduleBootRetries(Context context) {
        if (!Prefs.videoDriver(context) || !RETRYING.compareAndSet(false, true)) return;
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            long[] delays = {15_000L, 30_000L, 60_000L, 120_000L};
            long waited = 0L;
            try {
                for (long delay : delays) {
                    long sleep = delay - waited;
                    if (sleep > 0) Thread.sleep(sleep);
                    waited = delay;
                    if (!Prefs.videoDriver(app)) return;
                    if (isApplied(app)) {
                        LogStore.add(app, "video driver boot: already mounted");
                        return;
                    }
                    if (apply(app, true)) {
                        LogStore.add(app, "video driver boot: applied after " + delay + " ms");
                        return;
                    }
                }
                LogStore.add(app, "video driver boot: gave up, last=" + lastMessage);
            } catch (InterruptedException ignored) {
            } finally {
                RETRYING.set(false);
            }
        }, "video-driver-boot").start();
    }

    public static String lastMessage() {
        return lastMessage == null ? "" : lastMessage;
    }

    private static String enableScript(String source) {
        StringBuilder sh = new StringBuilder();
        sh.append("SRC=").append(q(source)).append("\n");
        sh.append("DIR=").append(q(STAGE_DIR)).append("\n");
        sh.append("STAGE=").append(q(STAGE)).append("\n");
        sh.append("DST=").append(q(TARGET)).append("\n");
        sh.append("mkdir -p \"$DIR\" 2>&1 || { echo VIDEO_DRIVER_MKDIR_FAIL; exit 1; }\n");
        sh.append("chmod 755 \"$DIR\" 2>&1 || true\n");
        sh.append("cp -f \"$SRC\" \"$STAGE.new\" 2>&1 || { echo VIDEO_DRIVER_CP_FAIL; exit 1; }\n");
        sh.append("chown 0:0 \"$STAGE.new\" 2>&1 || true\n");
        sh.append("chmod 644 \"$STAGE.new\" 2>&1 || true\n");
        sh.append("chcon u:object_r:vendor_file:s0 \"$STAGE.new\" 2>&1 "
                + "|| { echo VIDEO_DRIVER_CHCON_FAIL; rm -f \"$STAGE.new\"; exit 1; }\n");
        sh.append("mv -f \"$STAGE.new\" \"$STAGE\" 2>&1 || { echo VIDEO_DRIVER_MV_FAIL; exit 1; }\n");
        sh.append("M=$(md5sum \"$STAGE\" 2>/dev/null | awk '{print $1}')\n");
        sh.append("if [ \"$M\" != \"").append(MD5)
                .append("\" ]; then echo \"VIDEO_DRIVER_BAD_ASSET=$M\"; exit 1; fi\n");
        sh.append("if [ ! -f \"$DST\" ]; then echo VIDEO_DRIVER_NO_TARGET; exit 1; fi\n");
        sh.append("SINODE=$(stat -c %i \"$STAGE\" 2>/dev/null)\n");
        sh.append("_n=0\n");
        sh.append("while [ \"$_n\" -lt 12 ] && [ \"$(stat -c %i \"$DST\" 2>/dev/null)\" "
                + "= \"$SINODE\" ]; do\n");
        sh.append("  umount \"$DST\" 2>/dev/null || umount -l \"$DST\" 2>/dev/null || break\n");
        sh.append("  _n=$((_n+1))\n");
        sh.append("done\n");
        sh.append("mount --bind \"$STAGE\" \"$DST\" 2>&1 || { echo VIDEO_DRIVER_MOUNT_FAIL; exit 1; }\n");
        sh.append("setprop ctl.restart mediacodec 2>/dev/null || true\n");
        sh.append("M2=$(md5sum \"$DST\" 2>/dev/null | awk '{print $1}')\n");
        sh.append("TINODE=$(stat -c %i \"$DST\" 2>/dev/null)\n");
        sh.append("if [ \"$M2\" = \"").append(MD5).append("\" ] && [ \"$TINODE\" = \"$SINODE\" ]; "
                + "then echo VIDEO_DRIVER_OK; else echo \"VIDEO_DRIVER_VERIFY_FAIL=$M2\"; fi\n");
        return sh.toString();
    }

    private static String disableScript() {
        StringBuilder sh = new StringBuilder();
        sh.append("STAGE=").append(q(STAGE)).append("\n");
        sh.append("DST=").append(q(TARGET)).append("\n");
        sh.append("SINODE=$(stat -c %i \"$STAGE\" 2>/dev/null)\n");
        sh.append("_n=0\n");
        sh.append("while [ \"$_n\" -lt 12 ] && [ -n \"$SINODE\" ] && "
                + "[ \"$(stat -c %i \"$DST\" 2>/dev/null)\" = \"$SINODE\" ]; do\n");
        sh.append("  umount \"$DST\" 2>/dev/null || umount -l \"$DST\" 2>/dev/null || break\n");
        sh.append("  _n=$((_n+1))\n");
        sh.append("done\n");
        sh.append("setprop ctl.restart mediacodec 2>/dev/null || true\n");
        sh.append("TINODE=$(stat -c %i \"$DST\" 2>/dev/null)\n");
        sh.append("if [ -z \"$SINODE\" ] || [ \"$TINODE\" != \"$SINODE\" ]; "
                + "then echo VIDEO_DRIVER_REMOVED; else echo VIDEO_DRIVER_REMOVE_FAIL; fi\n");
        return sh.toString();
    }

    private static File prepare(Context context) {
        File target = new File(context.getCacheDir(), "vcodec642.stage.so");
        try {
            if (target.isFile() && MD5.equals(md5(target))) return target;
            try (InputStream in = context.getAssets().open(ASSET);
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            }
            if (MD5.equals(md5(target))) return target;
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            lastMessage = "ASSET_MD5_FAIL";
        } catch (Throwable t) {
            lastMessage = "ASSET_FAIL: " + t;
            LogStore.add(context, "video driver asset: " + t);
        }
        return null;
    }

    private static String md5(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("MD5");
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) > 0) digest.update(buffer, 0, read);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) {
            hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return hex.toString();
    }

    private static String q(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String shortOutput(String out) {
        if (out == null) return "";
        String value = out.replace('\n', ' ').trim();
        return value.length() > 600 ? value.substring(0, 600) : value;
    }
}
