package com.ex2tools.iv.webui;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

/** Foreground-сервис локального веб-интерфейса (PWA) EX2ToolsIV. */
public final class WebUiService extends Service {

    public static final String ACTION_STOP = "com.ex2tools.iv.webui.STOP";
    public static final String ACTION_REFRESH = "com.ex2tools.iv.webui.REFRESH";

    private static volatile boolean running;
    private static volatile int runningPort = -1;

    private LocalWebServer server;

    public static void sync(Context context) {
        if (context == null) return;
        if (Prefs.webUiEnabled(context)) start(context);
        else stop(context);
    }

    public static void start(Context context) {
        if (context == null) return;
        try {
            Context app = context.getApplicationContext();
            ContextCompat.startForegroundService(app, new Intent(app, WebUiService.class));
        } catch (Throwable t) {
            LogStore.add(context, "web ui start failed: " + t);
        }
    }

    public static void stop(Context context) {
        if (context == null) return;
        try {
            Context app = context.getApplicationContext();
            app.stopService(new Intent(app, WebUiService.class));
        } catch (Throwable t) {
            LogStore.add(context, "web ui stop failed: " + t);
        }
    }

    public static boolean isRunning() {
        return running;
    }

    public static int runningPort() {
        return runningPort;
    }

    /** Текущий IPv4-адрес ГУ в локальной сети (Wi-Fi/AP/ethernet), либо null. */
    public static String localIpv4() {
        String best = null;
        int bestScore = -1;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (ni == null || !ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() == null ? "" : ni.getName();
                int score = name.startsWith("ap") ? 4
                        : name.startsWith("wlan") ? 3
                        : name.startsWith("eth") ? 2 : 1;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress address = ia.getAddress();
                    if (!(address instanceof Inet4Address)) continue;
                    if (address.isLoopbackAddress() || address.isLinkLocalAddress()) continue;
                    String host = address.getHostAddress();
                    if (host == null || host.isEmpty()) continue;
                    int s = score + (address.isSiteLocalAddress() ? 10 : 0);
                    if (s > bestScore) {
                        bestScore = s;
                        best = host;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return best;
    }

    /** URL для телефона: http://ip:port/#pair=token (или null, если нет сети). */
    public static String phoneUrl(Context context) {
        if (context == null) return null;
        String ip = localIpv4();
        int port = runningPort > 0 ? runningPort : Prefs.webUiPort(context);
        if (ip == null) return null;
        return "http://" + ip + ":" + port + "/#pair=" + Prefs.webUiToken(context);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        server = new LocalWebServer(this);
        running = true;
        runningPort = -1;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            Prefs.setWebUiEnabled(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!Prefs.webUiEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NotificationHelper.ID_WEBUI,
                        NotificationHelper.webUi(this, getString(com.ex2tools.iv.R.string.web_ui_starting)),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NotificationHelper.ID_WEBUI,
                        NotificationHelper.webUi(this, getString(com.ex2tools.iv.R.string.web_ui_starting)));
            }
        } catch (Throwable t) {
            LogStore.add(this, "web ui foreground failed: " + t);
        }
        ensureStarted();
        return START_STICKY;
    }

    private void ensureStarted() {
        if (server == null || server.isRunning()) {
            updateNotification();
            return;
        }
        new Thread(() -> {
            try {
                int port = server.start(Prefs.webUiPort(this));
                if (port != Prefs.webUiPort(this)) Prefs.setWebUiPort(this, port);
                runningPort = port;
                updateNotification();
            } catch (Throwable t) {
                LogStore.add(this, "web ui server failed: " + t);
                try {
                    NotificationManager nm =
                            (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) nm.cancel(NotificationHelper.ID_WEBUI);
                } catch (Throwable ignored) {
                }
                stopSelf();
            }
        }, "ex2-webui-start").start();
    }

    private void updateNotification() {
        if (!running) return;
        int port = runningPort > 0 ? runningPort : Prefs.webUiPort(this);
        String ip = localIpv4();
        String text;
        if (ip == null) {
            text = getString(com.ex2tools.iv.R.string.web_ui_no_network, port);
        } else {
            text = "http://" + ip + ":" + port + "/";
        }
        try {
            NotificationManagerCompat.from(this).notify(NotificationHelper.ID_WEBUI,
                    NotificationHelper.webUi(this, text));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        runningPort = -1;
        if (server != null) {
            try {
                server.stop();
            } catch (Throwable ignored) {
            }
        }
        LogStore.add(this, "web ui service stopped");
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
