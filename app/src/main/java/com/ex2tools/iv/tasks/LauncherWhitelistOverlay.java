package com.ex2tools.iv.tasks;

import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.util.Base64;

import androidx.core.content.ContextCompat;

import com.android.apksig.ApkSigner;
import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.plugin.SystemUiPluginKeys;
import com.ex2tools.iv.plugin.SystemUiPluginPatcher;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * RRO-оверлей для com.flyme.auto.launcher: добавляет приложения в
 * recent_performance_whitelist / recent_performance_whitelist_DAB, чтобы
 * лаунчер не выгружал их из памяти при уходе с экрана.
 *
 * Оверлей собирается и подписывается на устройстве platform-ключом
 * (assets/plugin/platform.pk8) и ставится через PackageInstaller.
 * Состав: заводские базовые списки + стандартный набор музыкальных плееров +
 * приложения, защищённые в таск-менеджере (Prefs.lockedApps).
 */
public final class LauncherWhitelistOverlay {

    public static final String OVERLAY_PKG = "com.ex2tools.iv.appwhitelist";
    private static final String TARGET_PKG = "com.flyme.auto.launcher";
    private static final String ASSET_LISTS = "overlay/launcher_whitelist.txt";
    private static final String ASSET_MANIFEST = "overlay/whitelist_manifest.bin";
    private static final String ARRAY_MAIN = "recent_performance_whitelist";
    private static final String ARRAY_DAB = "recent_performance_whitelist_DAB";
    private static final String[] ARRAYS = {ARRAY_MAIN, ARRAY_DAB};
    private static final String[] BASE_SECTIONS = {
            "recent_performance_whitelist", "recent_performance_whitelist_DAB", "DAB"
    };
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private LauncherWhitelistOverlay() {
    }

    /** Асинхронно приводит оверлей в соответствие с настройками и списком защищённых. */
    public static void syncAsync(Context c, String reason) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> sync(app, reason), "ex2-whitelist").start();
    }

    /** Откат при удалении приложения: выключить и удалить оверлей. */
    public static boolean rollback(Context c) {
        Context app = c.getApplicationContext();
        try {
            disableAndUninstall(app, "uninstall");
            if (isInstalled(app, OVERLAY_PKG)) {
                restartLauncher(app);
                return false;
            }
            return true;
        } catch (Throwable t) {
            LogStore.add(app, "whitelist: rollback failed: " + t);
            return false;
        }
    }

    public static boolean isOverlayEnabled(Context c, String pkg) {
        try {
            Object om = overlayManager();
            if (om == null) return false;
            Object info = om.getClass().getMethod("getOverlayInfo", String.class, int.class)
                    .invoke(om, pkg, 0);
            if (info == null) return false;
            Object enabled = info.getClass().getMethod("isEnabled").invoke(info);
            return Boolean.TRUE.equals(enabled);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean sync(Context c, String reason) {
        if (c == null) return false;
        Context app = c.getApplicationContext();
        if (!BUSY.compareAndSet(false, true)) {
            LogStore.add(app, "whitelist: busy, skip (" + reason + ")");
            return false;
        }
        try {
            if (!Prefs.keepMusicApps(app)) {
                boolean changed = disableAndUninstall(app, reason);
                if (changed) restartLauncher(app);
                return changed;
            }
            if (!isInstalled(app, TARGET_PKG)) {
                LogStore.add(app, "whitelist: launcher not found, skip");
                return false;
            }
            Map<String, List<String>> map = buildLists(app);
            String digest = digest(map);
            boolean installed = isInstalled(app, OVERLAY_PKG);
            boolean enabled = installed && isOverlayEnabled(app, OVERLAY_PKG);
            String stored = Prefs.launcherWhitelistDigest(app);
            if (installed && enabled && digest.equals(stored)) {
                LogStore.add(app, "whitelist: up to date (" + reason + ")");
                return false;
            }
            if (!(installed && digest.equals(stored))) {
                int currentVersion = installed ? versionOf(app, OVERLAY_PKG) : 0;
                int newVersion = Math.max(currentVersion, 1) + 1;
                byte[] apk = buildSignedOverlay(app, map, newVersion);
                installOverlay(app, apk);
                Prefs.setLauncherWhitelistDigest(app, digest);
            }
            if (!setOverlayEnabled(app, OVERLAY_PKG, true)) {
                LogStore.add(app, "whitelist: failed to enable " + OVERLAY_PKG);
                return false;
            }
            restartLauncher(app);
            LogStore.add(app, "whitelist: applied (" + reason + "), main="
                    + map.get(ARRAY_MAIN).size() + ", dab=" + map.get(ARRAY_DAB).size());
            return true;
        } catch (Throwable t) {
            LogStore.add(app, "whitelist: sync failed (" + reason + "): " + t);
            return false;
        } finally {
            BUSY.set(false);
        }
    }

    private static boolean disableAndUninstall(Context app, String reason) {
        boolean changed = false;
        try {
            if (isInstalled(app, OVERLAY_PKG)) {
                if (isOverlayEnabled(app, OVERLAY_PKG)) {
                    setOverlayEnabled(app, OVERLAY_PKG, false);
                }
                uninstallOverlay(app);
                changed = true;
            }
        } catch (Throwable t) {
            LogStore.add(app, "whitelist: disable failed: " + t);
        }
        String stored = Prefs.launcherWhitelistDigest(app);
        if (!stored.isEmpty()) Prefs.setLauncherWhitelistDigest(app, "");
        LogStore.add(app, "whitelist: disabled (" + reason + ") changed=" + changed);
        return changed;
    }

    // ------------------------------------------------------------- lists

    private static Map<String, List<String>> buildLists(Context app) throws Exception {
        String text = new String(readAsset(app, ASSET_LISTS), StandardCharsets.UTF_8);
        Map<String, List<String>> sections = new LinkedHashMap<>();
        List<String> current = null;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                String name = line.substring(1, line.length() - 1).trim();
                current = sections.computeIfAbsent(name, k -> new ArrayList<>());
            } else if (current != null) {
                current.add(line);
            }
        }
        List<String> factoryMain = new ArrayList<>();
        for (String sec : new String[]{"recent_performance_whitelist", "DAB"}) {
            List<String> list = sections.get(sec);
            if (list != null) factoryMain.addAll(list);
        }
        List<String> factoryDab = new ArrayList<>();
        for (String sec : new String[]{"recent_performance_whitelist_DAB", "DAB"}) {
            List<String> list = sections.get(sec);
            if (list != null) factoryDab.addAll(list);
        }
        List<String> music = sections.getOrDefault("music", Collections.emptyList());
        Set<String> extra = new TreeSet<>(Prefs.lockedApps(app));
        Map<String, List<String>> out = new LinkedHashMap<>();
        out.put(ARRAY_MAIN, merge(factoryMain, music, extra));
        out.put(ARRAY_DAB, merge(factoryDab, music, extra));
        return out;
    }

    private static List<String> merge(List<String> base, List<String> music, Set<String> extra) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String s : base) if (valid(s)) set.add(s);
        for (String s : music) if (valid(s)) set.add(s);
        for (String s : extra) if (valid(s)) set.add(s);
        return new ArrayList<>(set);
    }

    private static boolean valid(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        for (int i = 0; i < pkg.length(); i++) {
            char ch = pkg.charAt(i);
            if (Character.isLetterOrDigit(ch) || ch == '.' || ch == '_') continue;
            return false;
        }
        return true;
    }

    private static String digest(Map<String, List<String>> map) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        for (String key : ARRAYS) {
            md.update(("[" + key + "]\n").getBytes(StandardCharsets.UTF_8));
            List<String> list = map.get(key);
            if (list != null) {
                for (String s : list) {
                    md.update((s + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        }
        return Base64.encodeToString(md.digest(), Base64.NO_WRAP);
    }

    // ------------------------------------------------------------ overlay apk

    private static byte[] buildSignedOverlay(Context app, Map<String, List<String>> map,
                                             int versionCode) throws Exception {
        byte[] manifest = readAsset(app, ASSET_MANIFEST);
        manifest = SystemUiPluginPatcher.patchManifestVersionCode(manifest, versionCode);
        byte[] arsc = buildArsc(map, OVERLAY_PKG);
        File dir = new File(app.getCacheDir(), "whitelist");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no cache dir");
        File unsigned = new File(dir, "overlay-unsigned.apk");
        File signed = new File(dir, "overlay-signed.apk");
        //noinspection ResultOfMethodCallIgnored
        unsigned.delete();
        //noinspection ResultOfMethodCallIgnored
        signed.delete();

        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(unsigned))) {
            putStored(zos, "AndroidManifest.xml", manifest);
            putStored(zos, "resources.arsc", arsc);
        }
        PrivateKey key = SystemUiPluginKeys.privateKey(app);
        X509Certificate cert = SystemUiPluginKeys.certificate(app);
        new ApkSigner.Builder(Collections.singletonList(
                new ApkSigner.SignerConfig.Builder("PLATFORM", key,
                        Collections.singletonList(cert)).build()))
                .setInputApk(unsigned)
                .setOutputApk(signed)
                .setMinSdkVersion(28)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(false)
                .setAlignmentPreserved(false)
                .build()
                .sign();
        byte[] out = readFile(signed);
        //noinspection ResultOfMethodCallIgnored
        unsigned.delete();
        //noinspection ResultOfMethodCallIgnored
        signed.delete();
        return out;
    }

    private static void putStored(ZipOutputStream zos, String name, byte[] data) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(347155200000L);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(data.length);
        entry.setCompressedSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data);
        entry.setCrc(crc.getValue());
        zos.putNextEntry(entry);
        zos.write(data);
        zos.closeEntry();
    }

    // ------------------------------------------------ resources.arsc (2 arrays)

    private static byte[] buildArsc(Map<String, List<String>> map, String pkgName) {
        LinkedHashMap<String, Integer> stringIndex = new LinkedHashMap<>();
        List<String> unique = new ArrayList<>();
        for (List<String> values : map.values()) {
            for (String s : values) {
                if (!stringIndex.containsKey(s)) {
                    stringIndex.put(s, unique.size());
                    unique.add(s);
                }
            }
        }
        List<String> names = new ArrayList<>(map.keySet());
        int count = names.size();
        Le entries = new Le();
        int[] offsets = new int[count];
        for (int i = 0; i < count; i++) {
            offsets[i] = entries.size();
            List<String> vals = map.get(names.get(i));
            entries.u16(16).u16(1).u32(i).u32(0).u32(vals.size());
            for (int j = 0; j < vals.size(); j++) {
                entries.u32(0x02000000L + j).u16(8).u8(0).u8(3)
                        .u32(stringIndex.get(vals.get(j)));
            }
        }
        int entriesStart = count * 4 + 84;
        Le type = new Le();
        type.u16(513).u16(84).u32(entries.size() + entriesStart)
                .u8(1).u8(0).u16(0).u32(count).u32(entriesStart)
                .u32(64).zeros(60);
        for (int off : offsets) type.u32(off);
        type.bytes(entries.toByteArray());

        Le spec = new Le();
        spec.u16(514).u16(16).u32((count * 4) + 16)
                .u8(1).u8(0).u16(0).u32(count);
        for (int i = 0; i < count; i++) spec.u32(0);

        byte[] typeStrings = stringPool(Collections.singletonList("array"));
        byte[] keyStrings = stringPool(names);

        int packageSize = typeStrings.length + 288 + keyStrings.length
                + spec.size() + type.size();
        Le pkg = new Le();
        pkg.u16(512).u16(288).u32(packageSize).u32(0x7f);
        byte[] nameBytes = new byte[256];
        byte[] utf16 = pkgName.getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(utf16, 0, nameBytes, 0, Math.min(utf16.length, 254));
        pkg.bytes(nameBytes)
                .u32(288).u32(0)
                .u32(288 + typeStrings.length).u32(0)
                .u32(0)
                .bytes(typeStrings).bytes(keyStrings)
                .bytes(spec.toByteArray()).bytes(type.toByteArray());

        byte[] globalPool = stringPool(unique);
        Le table = new Le();
        table.u16(2).u16(12).u32(12 + globalPool.length + pkg.size()).u32(1)
                .bytes(globalPool).bytes(pkg.toByteArray());
        return table.toByteArray();
    }

    private static byte[] stringPool(List<String> items) {
        Le data = new Le();
        int[] offsets = new int[items.size()];
        for (int i = 0; i < items.size(); i++) {
            offsets[i] = data.size();
            String s = items.get(i);
            byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
            len8(data, s.length());
            len8(data, utf8.length);
            data.bytes(utf8).u8(0);
        }
        while (data.size() % 4 != 0) data.u8(0);
        int stringsStart = 28 + items.size() * 4;
        Le header = new Le();
        header.u16(1).u16(28).u32(stringsStart + data.size())
                .u32(items.size()).u32(0).u32(256)
                .u32(stringsStart).u32(0);
        for (int off : offsets) header.u32(off);
        header.bytes(data.toByteArray());
        return header.toByteArray();
    }

    private static void len8(Le le, int length) {
        if (length > 127) le.u8(((length >> 8) & 0x7f) | 0x80);
        le.u8(length & 0xff);
    }

    private static final class Le {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Le u8(int v) {
            out.write(v & 0xff);
            return this;
        }

        Le u16(int v) {
            out.write(v & 0xff);
            out.write((v >> 8) & 0xff);
            return this;
        }

        Le u32(long v) {
            for (int i = 0; i < 4; i++) out.write((int) (v >> (i * 8)) & 0xff);
            return this;
        }

        Le zeros(int n) {
            for (int i = 0; i < n; i++) out.write(0);
            return this;
        }

        Le bytes(byte[] b) {
            out.write(b, 0, b.length);
            return this;
        }

        int size() {
            return out.size();
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }
    }

    // --------------------------------------------------------------- install

    private static void installOverlay(Context c, byte[] apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(OVERLAY_PKG);
        params.setSize(apk.length);
        int sessionId = pi.createSession(params);
        try {
            String action = c.getPackageName() + ".WHITELIST_INSTALL_" + System.nanoTime();
            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicInteger status = new AtomicInteger(Integer.MIN_VALUE);
            final AtomicReference<String> message = new AtomicReference<>("");
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    status.set(intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE));
                    message.set(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                    latch.countDown();
                }
            };
            ContextCompat.registerReceiver(c, receiver, new IntentFilter(action),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            try {
                try (PackageInstaller.Session session = pi.openSession(sessionId)) {
                    try (OutputStream out = session.openWrite("base.apk", 0, apk.length)) {
                        out.write(apk);
                        session.fsync(out);
                    }
                    PendingIntent pending = PendingIntent.getBroadcast(c, sessionId,
                            new Intent(action).setPackage(c.getPackageName()),
                            mutableFlags());
                    session.commit(pending.getIntentSender());
                    if (!latch.await(60L, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("install timeout");
                    }
                }
            } finally {
                try {
                    c.unregisterReceiver(receiver);
                } catch (Throwable ignored) {
                }
            }
            int st = status.get();
            if (st != PackageInstaller.STATUS_SUCCESS) {
                throw new IllegalStateException("install status=" + st + " " + message.get());
            }
        } catch (Throwable t) {
            try {
                pi.abandonSession(sessionId);
            } catch (Throwable ignored) {
            }
            throw t;
        }
    }

    private static boolean uninstallOverlay(Context c) {
        try {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            String action = c.getPackageName() + ".WHITELIST_UNINSTALL_" + System.nanoTime();
            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicInteger status = new AtomicInteger(Integer.MIN_VALUE);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    status.set(intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE));
                    latch.countDown();
                }
            };
            ContextCompat.registerReceiver(c, receiver, new IntentFilter(action),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            try {
                PendingIntent pending = PendingIntent.getBroadcast(c, 0,
                        new Intent(action).setPackage(c.getPackageName()), mutableFlags());
                pi.uninstall(OVERLAY_PKG, pending.getIntentSender());
                latch.await(30L, TimeUnit.SECONDS);
            } finally {
                try {
                    c.unregisterReceiver(receiver);
                } catch (Throwable ignored) {
                }
            }
            int st = status.get();
            boolean ok = st == PackageInstaller.STATUS_SUCCESS
                    || !isInstalled(c, OVERLAY_PKG);
            if (!ok) LogStore.add(c, "whitelist: uninstall status=" + st);
            return ok;
        } catch (Throwable t) {
            LogStore.add(c, "whitelist: uninstall failed: " + t);
            return false;
        }
    }

    private static int mutableFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
        return flags;
    }

    // ------------------------------------------------------- overlay manager

    private static Object overlayManager() throws Exception {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "overlay");
        if (binder == null) return null;
        return Class.forName("android.content.om.IOverlayManager$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    private static boolean setOverlayEnabled(Context c, String pkg, boolean enabled) {
        for (int attempt = 0; attempt < 8; attempt++) {
            try {
                Object om = overlayManager();
                if (om != null) {
                    Object ret = om.getClass()
                            .getMethod("setEnabled", String.class, boolean.class, int.class)
                            .invoke(om, pkg, enabled, 0);
                    if (Boolean.TRUE.equals(ret) || isOverlayEnabled(c, pkg) == enabled) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                Process p = new ProcessBuilder("sh", "-c",
                        "cmd overlay " + (enabled ? "enable" : "disable")
                                + " --user 0 " + pkg).redirectErrorStream(true).start();
                p.waitFor(5, TimeUnit.SECONDS);
                if (isOverlayEnabled(c, pkg) == enabled) return true;
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(400L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private static void restartLauncher(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                am.getClass().getMethod("forceStopPackage", String.class)
                        .invoke(am, TARGET_PKG);
                LogStore.add(c, "whitelist: launcher restarted");
            }
        } catch (Throwable t) {
            LogStore.add(c, "whitelist: launcher restart failed: " + t);
        }
    }

    // --------------------------------------------------------------- helpers

    private static boolean isInstalled(Context c, String pkg) {
        return versionOf(c, pkg) >= 0;
    }

    private static int versionOf(Context c, String pkg) {
        try {
            PackageInfo info = c.getPackageManager().getPackageInfo(pkg, 0);
            return info.versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static byte[] readAsset(Context c, String name) throws IOException {
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static byte[] readFile(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
