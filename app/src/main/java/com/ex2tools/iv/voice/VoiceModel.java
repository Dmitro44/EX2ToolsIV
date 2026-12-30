package com.ex2tools.iv.voice;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;

/**
 * Unpacks tinyasr model files from assets into filesDir/voice-model/tinyasr.
 * The repo keeps *.gz assets; Android Gradle unpacks them during asset merge,
 * so at runtime either "name.gz" or "name" may be present in the APK.
 * Replaces the old Vosk model (assets/model-ru); any leftover Vosk directory is removed.
 */
public final class VoiceModel {

    private static final String TAG = "VoiceModel";
    private static final String ASSET_DIR = "tinyasr";
    public static final String ASR_FILE = "en-ru-uk.tzf";
    public static final String VAD_FILE = "silero_vad.onnx";

    private VoiceModel() {
    }

    public static File dir(Context context) {
        return new File(context.getFilesDir(), "voice-model/tinyasr");
    }

    public static File asrFile(Context context) {
        return new File(dir(context), ASR_FILE);
    }

    public static File vadFile(Context context) {
        return new File(dir(context), VAD_FILE);
    }

    public static synchronized File ensure(Context context) throws IOException {
        File dir = dir(context);
        File asr = new File(dir, ASR_FILE);
        File vad = new File(dir, VAD_FILE);
        if (asr.isFile() && asr.length() > 0 && vad.isFile() && vad.length() > 0) {
            return dir;
        }
        File parent = dir.getParentFile();
        if (parent != null && parent.exists()) {
            // removes incomplete tinyasr files and the legacy Vosk model-ru
            delete(parent);
        }
        if (parent != null && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("mkdirs " + parent);
        }
        if (!dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("mkdirs " + dir);
        }
        Log.i(TAG, "unpacking tinyasr model to " + dir);
        unpack(context.getAssets(), ASR_FILE, asr);
        unpack(context.getAssets(), VAD_FILE, vad);
        if (!asr.isFile() || asr.length() == 0 || !vad.isFile() || vad.length() == 0) {
            throw new IOException("tinyasr model not found in assets");
        }
        return dir;
    }

    private static boolean hasAsset(AssetManager assets, String name) {
        try {
            String[] list = assets.list(ASSET_DIR);
            if (list != null) {
                for (String s : list) {
                    if (s.equals(name)) return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void unpack(AssetManager assets, String baseName, File target) throws IOException {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        String gzName = baseName + ".gz";
        boolean gz = hasAsset(assets, gzName);
        boolean plain = hasAsset(assets, baseName);
        if (!gz && !plain) {
            throw new IOException("asset not found: " + ASSET_DIR + "/" + baseName);
        }
        try (InputStream raw = assets.open(ASSET_DIR + "/" + (gz ? gzName : baseName));
             InputStream in = gz ? new GZIPInputStream(raw, 65536) : raw;
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
            try {
                out.getFD().sync();
            } catch (Throwable ignored) {
            }
        }
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        if (!tmp.renameTo(target)) {
            try (InputStream in = new FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        if (!target.isFile() || target.length() == 0) {
            throw new IOException("unpack failed: " + target);
        }
    }

    private static void delete(File file) {
        File[] list = file.isDirectory() ? file.listFiles() : null;
        if (list != null) {
            for (File child : list) {
                delete(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
