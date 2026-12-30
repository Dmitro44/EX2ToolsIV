package com.ex2tools.iv.car;

import com.ex2tools.iv.LogStore;

/** Миграция: снимает старый bind-mount plugin-fallback перед runtime-патчем. */
public final class LegacyPluginCleanup {

    private static volatile String lastMessage = "";

    private LegacyPluginCleanup() {
    }

    public static String lastMessage() {
        return lastMessage;
    }

    public static boolean removeBindMounts(android.content.Context c) {
        String script = "set +e\n"
                + "for DST in /system/app/GeelyAutoSystemUIPlugin/GeelyAutoSystemUIPlugin.apk "
                + "$(pm path com.flyme.auto.systemuiplugin 2>/dev/null | head -n1 | sed 's/^package://'); do\n"
                + "  [ -n \"$DST\" ] || continue\n"
                + "  _n=0; while grep -F \" $DST \" /proc/mounts >/dev/null 2>&1 && [ $_n -lt 12 ]; do "
                + "umount \"$DST\" 2>/dev/null || umount -l \"$DST\" 2>/dev/null || break; _n=$((_n+1)); done\n"
                + "  OAT=${DST%/*}/oat\n"
                + "  _n=0; while grep -F \" $OAT \" /proc/mounts >/dev/null 2>&1 && [ $_n -lt 12 ]; do "
                + "umount \"$OAT\" 2>/dev/null || umount -l \"$OAT\" 2>/dev/null || break; _n=$((_n+1)); done\n"
                + "  restorecon -v \"$DST\" 2>/dev/null || true\n"
                + "  restorecon -v \"$OAT\" 2>/dev/null || true\n"
                + "done\n"
                + "rm -f /data/local/hvac-digital/systemui-target.apk 2>/dev/null\n"
                + "echo EX2_PLUGIN_CLEANUP_DONE\n";
        try {
            String out = PrivilegedShell.runBest(script, "EX2_PLUGIN_CLEANUP_DONE", 120000);
            lastMessage = out == null ? "" : out.trim();
            boolean ok = out != null && out.contains("EX2_PLUGIN_CLEANUP_DONE");
            if (!ok) LogStore.add(c, "plugin cleanup failed: " + lastMessage);
            return ok;
        } catch (Throwable t) {
            lastMessage = String.valueOf(t);
            LogStore.add(c, "plugin cleanup error: " + t);
            return false;
        }
    }
}
