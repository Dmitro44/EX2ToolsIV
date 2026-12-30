package com.ex2tools.iv.diag;

import android.app.Application;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;

import com.ex2tools.iv.LogStore;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Опциональная фоновая запись системного logcat в файл (переживает перезагрузку ГУ).
 * Работает только при включённом тумблере «Запись системного лога» и только в основном
 * процессе приложения (в процессе :navfix запись не ведётся).
 *
 * Файлы именуются по номеру загрузки (Settings.Global.BOOT_COUNT):
 * logcat_boot_&lt;N&gt;.txt — текущая загрузка, logcat_boot_&lt;N-1&gt;.txt — предыдущая.
 * Рестарт процесса внутри одной загрузки дописывает текущий файл, не затирая прошлую.
 */
public final class SystemLogRecorder {

    private static final String PREFS = "diag";
    private static final String KEY_ENABLED = "system_log";
    private static final long MAX_BYTES = 8L * 1024 * 1024;
    private static final String PREFIX = "logcat_boot_";
    private static final Object LOCK = new Object();

    private static Thread thread;
    private static volatile Process process;
    private static volatile boolean running;

    private SystemLogRecorder() {
    }

    private static SharedPreferences prefs(Context c) {
        Context ctx = c.getApplicationContext();
        try {
            ctx = ctx.createDeviceProtectedStorageContext();
        } catch (Throwable ignored) {
        }
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context c, boolean enabled) {
        prefs(c).edit().putBoolean(KEY_ENABLED, enabled).apply();
        sync(c);
    }

    public static boolean isRecording() {
        return running;
    }

    private static boolean isMainProcess(Context c) {
        try {
            String proc = Application.getProcessName();
            if (proc != null) return proc.equals(c.getPackageName());
        } catch (Throwable ignored) {
        }
        return true;
    }

    /** Запускает/останавливает запись по текущему значению настройки. */
    public static void sync(Context c) {
        if (c == null || !isMainProcess(c)) return;
        if (isEnabled(c)) start(c);
        else stop();
    }

    public static void start(Context c) {
        if (c == null || !isMainProcess(c)) return;
        synchronized (LOCK) {
            if (running) return;
            final Context app = c.getApplicationContext();
            running = true;
            thread = new Thread(() -> runLoop(app), "ex2-logcat");
            thread.setDaemon(true);
            thread.start();
        }
    }

    public static void stop() {
        synchronized (LOCK) {
            running = false;
            Process p = process;
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            process = null;
            Thread t = thread;
            thread = null;
            if (t != null && t != Thread.currentThread()) {
                try {
                    t.join(600L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private static File diagDir(Context c) {
        Context ctx = c;
        try {
            ctx = c.createDeviceProtectedStorageContext();
        } catch (Throwable ignored) {
        }
        File dir = new File(ctx.getFilesDir(), "diag");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static int bootCount(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static File bootFile(File dir, int boot) {
        return new File(dir, PREFIX + boot + ".txt");
    }

    private static File bootOldFile(File dir, int boot) {
        return new File(dir, PREFIX + boot + "_old.txt");
    }

    public static File currentFile(Context c) {
        return bootFile(diagDir(c), bootCount(c));
    }

    private static void cleanup(File dir, int boot) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                String name = f.getName();
                if (!name.startsWith("logcat_")) continue;
                if (name.startsWith(PREFIX)) {
                    int start = PREFIX.length();
                    int end = start;
                    while (end < name.length() && Character.isDigit(name.charAt(end))) end++;
                    if (end > start) {
                        try {
                            int n = Integer.parseInt(name.substring(start, end));
                            if (n < boot - 1 || n > boot + 1) {
                                f.delete();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                } else if (name.equals("logcat_current.txt") || name.equals("logcat_prev.txt")) {
                    // старый формат test8
                    f.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static BufferedWriter open(File file, boolean append) throws IOException {
        return new BufferedWriter(new FileWriter(file, append));
    }

    private static void writeHeader(BufferedWriter w, String what, int boot) throws IOException {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        w.write("===== EX2ToolsIV " + what + " " + ts + " =====");
        w.newLine();
        w.write("boot=" + boot + " device=" + Build.MANUFACTURER + " " + Build.MODEL
                + " android=" + Build.VERSION.RELEASE + " uptimeMs=" + SystemClock.elapsedRealtime());
        w.newLine();
        w.flush();
    }

    private static void runLoop(Context app) {
        File dir = diagDir(app);
        int boot = bootCount(app);
        cleanup(dir, boot);
        File cur = bootFile(dir, boot);
        File old = bootOldFile(dir, boot);
        boolean append = cur.exists() && cur.length() > 0;
        BufferedWriter writer = null;
        long written = append ? cur.length() : 0L;
        try {
            writer = open(cur, append);
            writeHeader(writer, append ? "logcat capture resumed" : "logcat capture started", boot);
        } catch (Throwable ignored) {
        }
        try {
            while (running) {
                Process p = null;
                try {
                    p = new ProcessBuilder("/system/bin/logcat", "-b", "all", "-v", "threadtime")
                            .redirectErrorStream(true)
                            .start();
                    process = p;
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                    String line;
                    while (running && (line = reader.readLine()) != null) {
                        if (writer == null) {
                            append = cur.exists() && cur.length() > 0;
                            writer = open(cur, append);
                            writeHeader(writer, append ? "logcat capture resumed"
                                    : "logcat capture started", boot);
                            written = cur.length();
                        }
                        if (written > MAX_BYTES) {
                            try {
                                writer.flush();
                                writer.close();
                            } catch (Throwable ignored) {
                            }
                            writer = null;
                            if (old.exists()) old.delete();
                            cur.renameTo(old);
                            writer = open(cur, false);
                            writeHeader(writer, "logcat capture continued", boot);
                            written = 0L;
                        }
                        writer.write(line);
                        writer.newLine();
                        writer.flush();
                        written += line.length() + 1;
                    }
                } catch (Throwable t) {
                    // logcat недоступен/процесс убит — попробуем перезапустить чуть позже
                } finally {
                    process = null;
                    if (p != null) {
                        try {
                            p.destroy();
                        } catch (Throwable ignored) {
                        }
                    }
                }
                if (!running) break;
                try {
                    Thread.sleep(700L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } finally {
            if (writer != null) {
                try {
                    writer.flush();
                    writer.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Очищает записанные системные логи и журнал приложения. Если запись включена — начинает с чистого файла. */
    public static void clearAll(Context c) {
        synchronized (LOCK) {
            stop();
            File dir = diagDir(c);
            try {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.getName().startsWith("logcat_")) f.delete();
                    }
                }
            } catch (Throwable ignored) {
            }
            LogStore.clear(c);
            try {
                new File(c.getFilesDir(), "last_crash.txt").delete();
            } catch (Throwable ignored) {
            }
            try {
                File ext = c.getExternalFilesDir(null);
                if (ext != null) new File(ext, "last_crash.txt").delete();
            } catch (Throwable ignored) {
            }
            if (isEnabled(c)) start(c);
        }
    }

    /**
     * Упаковывает логи (текущей и предыдущей загрузки, журнал приложения, сведения об устройстве)
     * в zip и сохраняет в Download/EX2ToolsIV.
     *
     * @return путь для показа пользователю или null при ошибке.
     */
    public static String saveZip(Context c) {
        try {
            Context app = c.getApplicationContext();
            File dir = diagDir(app);
            String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            String name = "ex2-logs-" + ts + ".zip";
            byte[] zip = buildZip(app, dir);

            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                cv.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/EX2ToolsIV");
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = app.getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = app.getContentResolver().openOutputStream(uri)) {
                        if (os != null) os.write(zip);
                    }
                    cv.clear();
                    cv.put(MediaStore.Downloads.IS_PENDING, 0);
                    app.getContentResolver().update(uri, cv, null, null);
                    return Environment.DIRECTORY_DOWNLOADS + "/EX2ToolsIV/" + name;
                }
            }
            File outDir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "EX2ToolsIV");
            if (!outDir.exists()) outDir.mkdirs();
            File out = new File(outDir, name);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(zip);
            }
            return out.getAbsolutePath();
        } catch (Throwable t) {
            LogStore.add(c, "diag save failed: " + t);
            return null;
        }
    }

    private static byte[] buildZip(Context c, File dir) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ZipOutputStream zos = new ZipOutputStream(bos);
        List<File> logs = new ArrayList<>();
        try {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && f.getName().startsWith(PREFIX)
                            && f.getName().endsWith(".txt")) {
                        logs.add(f);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        Collections.sort(logs, (a, b) -> {
            int na = bootNumberOf(a, Integer.MAX_VALUE);
            int nb = bootNumberOf(b, Integer.MAX_VALUE);
            if (na != nb) return Integer.compare(na, nb);
            return a.getName().compareTo(b.getName());
        });
        // не больше 4 файлов (текущая загрузка + предыдущая + части ротации)
        int from = Math.max(0, logs.size() - 4);
        for (int i = from; i < logs.size(); i++) {
            File f = logs.get(i);
            addEntry(zos, f.getName(), readText(f));
        }
        addEntry(zos, "app_log.txt", LogStore.readAll(c));
        addEntry(zos, "last_crash.txt", readCrash(c));
        addEntry(zos, "info.txt", buildInfo(c));
        zos.finish();
        zos.close();
        return bos.toByteArray();
    }

    private static int bootNumberOf(File f, int def) {
        String name = f.getName();
        if (!name.startsWith(PREFIX)) return def;
        int start = PREFIX.length();
        int end = start;
        while (end < name.length() && Character.isDigit(name.charAt(end))) end++;
        try {
            return Integer.parseInt(name.substring(start, end));
        } catch (Throwable t) {
            return def;
        }
    }

    private static void addEntry(ZipOutputStream zos, String name, String text) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        if (text == null) text = "";
        zos.write(text.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String readText(File f) {
        if (f == null || !f.exists()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String readCrash(Context c) {
        String s = readText(new File(c.getFilesDir(), "last_crash.txt"));
        if (!s.isEmpty()) return s;
        try {
            File ext = c.getExternalFilesDir(null);
            if (ext != null) s = readText(new File(ext, "last_crash.txt"));
        } catch (Throwable ignored) {
        }
        return s;
    }

    private static String buildInfo(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("time=").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date())).append('\n');
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0);
            sb.append("app=").append(pi.versionName).append(" (").append(pi.versionCode).append(")\n");
        } catch (Throwable ignored) {
        }
        sb.append("device=").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("android=").append(Build.VERSION.RELEASE).append(" (sdk ")
                .append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("display=").append(Build.DISPLAY).append('\n');
        sb.append("bootCount=").append(bootCount(c)).append('\n');
        sb.append("uptimeMs=").append(SystemClock.elapsedRealtime()).append('\n');
        sb.append("recording=").append(isEnabled(c)).append('\n');
        sb.append("bootreason=").append(getProp("ro.boot.bootreason")).append('\n');
        sb.append("bootloader=").append(getProp("ro.bootloader")).append('\n');
        return sb.toString();
    }

    private static String getProp(String name) {
        try {
            Process p = new ProcessBuilder("/system/bin/getprop", name)
                    .redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line = r.readLine();
            p.waitFor();
            return line == null ? "" : line.trim();
        } catch (Throwable t) {
            return "";
        }
    }
}
