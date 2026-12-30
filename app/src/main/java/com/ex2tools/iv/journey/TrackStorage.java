package com.ex2tools.iv.journey;

import android.content.Context;

import com.ex2tools.iv.LogStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Файлы GPS-треков: files/routes/<startMs>.txt (ASCII, ≤64 КБ). */
public final class TrackStorage {

    private static final int MAX_BYTES = 65536;

    private TrackStorage() {
    }

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "routes");
        if (!d.exists()) {
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        }
        return d;
    }

    public static File file(Context c, long id) {
        return new File(dir(c), id + ".txt");
    }

    public static boolean save(Context c, long id, String encoded) {
        if (id <= 0L || encoded == null || encoded.isEmpty()) return false;
        byte[] data = encoded.getBytes(StandardCharsets.US_ASCII);
        if (data.length > MAX_BYTES) return false;
        File target = file(c, id);
        File tmp = new File(dir(c), id + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        } catch (Throwable t) {
            LogStore.add(c, "journey: save route failed: " + t);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
        return true;
    }

    public static String read(Context c, long id) {
        if (id <= 0L) return "";
        File f = file(c, id);
        if (!f.isFile() || f.length() <= 0L || f.length() > MAX_BYTES) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
            return new String(data, 0, off, StandardCharsets.US_ASCII);
        } catch (Throwable t) {
            LogStore.add(c, "journey: read route failed: " + t);
            return "";
        }
    }

    public static boolean exists(Context c, long id) {
        return id > 0L && file(c, id).isFile();
    }

    /** Удаляет все треки, кроме перечисленных в keep. */
    public static void keepOnly(Context c, Set<Long> keep) {
        File d = dir(c);
        File[] files = d.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".txt")) continue;
            long id;
            try {
                id = Long.parseLong(name.substring(0, name.length() - 4));
            } catch (NumberFormatException e) {
                id = -1L;
            }
            if (id <= 0L || keep == null || !keep.contains(id)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    public static void deleteAll(Context c) {
        keepOnly(c, null);
    }
}
