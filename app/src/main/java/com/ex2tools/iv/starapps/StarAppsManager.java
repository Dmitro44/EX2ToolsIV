package com.ex2tools.iv.starapps;

import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.Process;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Installs and removes the StarApps APKs bundled in assets/starapps.
 * Runs on a worker thread: PackageInstaller callbacks are awaited with a latch.
 */
public final class StarAppsManager {

    public static final String PKG_AACP = "br.com.starapps.staraacp";
    public static final String PKG_VIPER = "br.com.starapps.viper";

    private static final String ASSET_AACP = "starapps/star-aacp-1.58.apk";
    private static final String ASSET_VIPER = "starapps/star-viper-1.2.apk";
    private static final String SHA_AACP =
            "f429dcb409b85f15b066a36d0ef6efa190c08f988423c1b969d660cb6ec79933";
    private static final String SHA_VIPER =
            "9a7c940fa5bd39e610624bb0d6f8083f37334381a1696afc971783773794a1b6";
    private static final long VERSION_AACP = 68000L;
    private static final long VERSION_VIPER = 10020L;

    private static final String ACTION_PREFIX = "com.ex2tools.iv.STARAPPS_RESULT_";
    private static final AtomicInteger REQUEST = new AtomicInteger(4200);
    private static final Object LOCK = new Object();

    private StarAppsManager() {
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

        static Result failure(String message) {
            return new Result(false, message);
        }
    }

    private static final class Spec {
        final String asset;
        final String sha256;
        final long versionCode;

        Spec(String asset, String sha256, long versionCode) {
            this.asset = asset;
            this.sha256 = sha256;
            this.versionCode = versionCode;
        }
    }

    private static Spec specFor(String packageName) {
        if (PKG_AACP.equals(packageName)) return new Spec(ASSET_AACP, SHA_AACP, VERSION_AACP);
        if (PKG_VIPER.equals(packageName)) return new Spec(ASSET_VIPER, SHA_VIPER, VERSION_VIPER);
        return null;
    }

    public static boolean isInstalled(Context context, String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Installs the bundled APK if the package is not installed yet. Worker thread only. */
    public static Result install(Context context, String packageName) {
        synchronized (LOCK) {
            Context c = context.getApplicationContext();
            Spec spec = specFor(packageName);
            if (spec == null) return Result.failure("unknown package " + packageName);
            if (isInstalled(c, packageName)) return Result.success();

            File apk = null;
            int sessionId = -1;
            boolean committed = false;
            boolean receiverRegistered = false;
            BroadcastReceiver receiver = null;
            try {
                File dir = new File(c.getCacheDir(), "starapps");
                if (!dir.exists() && !dir.mkdirs()) {
                    return Result.failure("cache directory unavailable");
                }
                apk = new File(dir, packageName + ".apk");
                copyAsset(c, spec.asset, apk);

                String hash = sha256(apk);
                if (!spec.sha256.equalsIgnoreCase(hash)) {
                    LogStore.add(c, "starapps: " + packageName + " sha256 mismatch: " + hash);
                    return Result.failure("sha256 mismatch");
                }
                PackageInfo archive = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
                if (archive == null || !packageName.equals(archive.packageName)
                        || archive.getLongVersionCode() != spec.versionCode) {
                    LogStore.add(c, "starapps: " + packageName + " archive check failed");
                    return Result.failure("package archive mismatch");
                }

                PackageInstaller installer = c.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setSize(apk.length());
                params.setAppPackageName(packageName);
                try {
                    params.getClass().getMethod("setInstallLocation", int.class)
                            .invoke(params, 1);
                } catch (Throwable ignored) {
                }
                // Same flags Star Store uses: INSTALL_ALLOW_TEST | INSTALL_GRANT_RUNTIME_PERMISSIONS.
                setInstallFlags(params, 260);

                sessionId = installer.createSession(params);
                final CountDownLatch latch = new CountDownLatch(1);
                final int[] status = {Integer.MIN_VALUE};
                final String[] message = {""};
                receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        status[0] = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                                Integer.MIN_VALUE);
                        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                        message[0] = msg == null ? "" : msg;
                        latch.countDown();
                    }
                };

                try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                    try (InputStream in = new FileInputStream(apk);
                         OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                        byte[] buffer = new byte[64 * 1024];
                        int read;
                        while ((read = in.read(buffer)) >= 0) {
                            out.write(buffer, 0, read);
                        }
                        out.flush();
                        session.fsync(out);
                    }
                    String action = ACTION_PREFIX + "I." + packageName + "." + System.nanoTime();
                    ContextCompat.registerReceiver(c, receiver, new IntentFilter(action),
                            ContextCompat.RECEIVER_NOT_EXPORTED);
                    receiverRegistered = true;
                    PendingIntent pending = PendingIntent.getBroadcast(c, REQUEST.incrementAndGet(),
                            new Intent(action).setPackage(c.getPackageName()), mutableFlags());
                    session.commit(pending.getIntentSender());
                    committed = true;
                }

                if (!latch.await(120L, TimeUnit.SECONDS)) {
                    LogStore.add(c, "starapps: install timeout " + packageName);
                    return Result.failure("timeout");
                }
                int st = status[0];
                if (st != PackageInstaller.STATUS_SUCCESS) {
                    String msg = message[0].isEmpty() ? ("status " + st) : message[0];
                    LogStore.add(c, "starapps: install failed " + packageName + " " + msg);
                    return Result.failure(msg);
                }

                clearStopped(c, packageName);
                grantAll(c, packageName);
                sendBoot(c, packageName);
                LogStore.add(c, "starapps: installed " + packageName);
                return Result.success();
            } catch (Throwable t) {
                LogStore.add(c, "starapps: install error " + packageName + ": " + t);
                return Result.failure(String.valueOf(t));
            } finally {
                if (receiverRegistered && receiver != null) {
                    try {
                        c.unregisterReceiver(receiver);
                    } catch (Throwable ignored) {
                    }
                }
                if (!committed && sessionId >= 0) {
                    try {
                        c.getPackageManager().getPackageInstaller().abandonSession(sessionId);
                    } catch (Throwable ignored) {
                    }
                }
                if (apk != null && apk.exists()) apk.delete();
            }
        }
    }

    /** Uninstalls the package if it is installed. Worker thread only. */
    public static Result uninstall(Context context, String packageName) {
        synchronized (LOCK) {
            Context c = context.getApplicationContext();
            if (!isInstalled(c, packageName)) return Result.success();

            boolean receiverRegistered = false;
            BroadcastReceiver receiver = null;
            try {
                String action = ACTION_PREFIX + "U." + packageName + "." + System.nanoTime();
                final CountDownLatch latch = new CountDownLatch(1);
                final int[] status = {Integer.MIN_VALUE};
                final String[] message = {""};
                receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        status[0] = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                                Integer.MIN_VALUE);
                        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                        message[0] = msg == null ? "" : msg;
                        latch.countDown();
                    }
                };
                ContextCompat.registerReceiver(c, receiver, new IntentFilter(action),
                        ContextCompat.RECEIVER_NOT_EXPORTED);
                receiverRegistered = true;
                PendingIntent pending = PendingIntent.getBroadcast(c, REQUEST.incrementAndGet(),
                        new Intent(action).setPackage(c.getPackageName()), mutableFlags());
                c.getPackageManager().getPackageInstaller()
                        .uninstall(packageName, pending.getIntentSender());

                if (!latch.await(90L, TimeUnit.SECONDS)) {
                    LogStore.add(c, "starapps: uninstall timeout " + packageName);
                    return Result.failure("timeout");
                }
                int st = status[0];
                if (st == PackageInstaller.STATUS_SUCCESS || !isInstalled(c, packageName)) {
                    LogStore.add(c, "starapps: uninstalled " + packageName);
                    return Result.success();
                }
                String msg = message[0].isEmpty() ? ("status " + st) : message[0];
                LogStore.add(c, "starapps: uninstall failed " + packageName + " " + msg);
                return Result.failure(msg);
            } catch (Throwable t) {
                LogStore.add(c, "starapps: uninstall error " + packageName + ": " + t);
                return Result.failure(String.valueOf(t));
            } finally {
                if (receiverRegistered && receiver != null) {
                    try {
                        c.unregisterReceiver(receiver);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private static void setInstallFlags(PackageInstaller.SessionParams params, int extraFlags) {
        try {
            java.lang.reflect.Field field = params.getClass().getDeclaredField("installFlags");
            field.setAccessible(true);
            field.setInt(params, field.getInt(params) | extraFlags);
            return;
        } catch (Throwable ignored) {
        }
        try {
            java.lang.reflect.Field field = params.getClass().getField("installFlags");
            field.setInt(params, field.getInt(params) | extraFlags);
        } catch (Throwable ignored) {
        }
    }

    private static void copyAsset(Context c, String asset, File dest) throws Exception {
        AssetManager assets = c.getAssets();
        try (InputStream in = assets.open(asset);
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            out.flush();
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                md.update(buffer, 0, read);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static void clearStopped(Context c, String pkg) {
        try {
            Object pm = Class.forName("android.app.AppGlobals")
                    .getMethod("getPackageManager").invoke(null);
            pm.getClass().getMethod("setPackageStoppedState",
                    String.class, boolean.class, int.class).invoke(pm, pkg, false, 0);
        } catch (Throwable t) {
            LogStore.add(c, "starapps: clear stopped " + pkg + ": " + t);
        }
    }

    private static void sendBoot(Context c, String pkg) {
        try {
            // Same broadcast and flags as Star Store after the first install.
            c.sendBroadcast(new Intent(Intent.ACTION_BOOT_COMPLETED)
                    .setPackage(pkg)
                    .addFlags(0x10000020));
        } catch (Throwable t) {
            LogStore.add(c, "starapps: boot broadcast " + pkg + ": " + t);
        }
    }

    private static void grantAll(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            String[] requested = info.requestedPermissions;
            if (requested != null) {
                for (String perm : requested) {
                    try {
                        PermissionInfo pi = pm.getPermissionInfo(perm, 0);
                        int base = pi.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE;
                        if (base != PermissionInfo.PROTECTION_DANGEROUS) continue;
                        if (pm.checkPermission(perm, pkg) != PackageManager.PERMISSION_GRANTED) {
                            PackageManager.class.getMethod("grantRuntimePermission",
                                            String.class, String.class, android.os.UserHandle.class)
                                    .invoke(pm, pkg, perm, Process.myUserHandle());
                        }
                    } catch (Throwable t) {
                        LogStore.add(c, "starapps: grant " + perm + " to " + pkg + ": " + t);
                    }
                }
            }
            if (info.applicationInfo != null) {
                int uid = info.applicationInfo.uid;
                setAppOp(c, "android:system_alert_window", uid, pkg);
                setAppOp(c, "android:write_settings", uid, pkg);
                setAppOp(c, "android:request_install_packages", uid, pkg);
                setAppOp(c, "android:get_usage_stats", uid, pkg);
                setAppOp(c, "android:run_in_background", uid, pkg);
            }
        } catch (Throwable t) {
            LogStore.add(c, "starapps: grantAll " + pkg + ": " + t);
        }
    }

    private static void setAppOp(Context c, String opName, int uid, String pkg) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return;
            int op = (Integer) AppOpsManager.class
                    .getMethod("strOpToOp", String.class).invoke(null, opName);
            AppOpsManager.class
                    .getMethod("setMode", int.class, int.class, String.class, int.class)
                    .invoke(ops, op, uid, pkg, AppOpsManager.MODE_ALLOWED);
        } catch (Throwable ignored) {
        }
    }

    private static int mutableFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
        return flags;
    }
}
