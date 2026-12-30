package com.ex2tools.iv.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.apps.QrCode;
import com.ex2tools.iv.webui.WebUiService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Скрытый диалог локального веб-интерфейса (PWA): тумблер, QR, адрес.
 * Сделан на обычном {@link Dialog} с темой приложения (как остальные диалоги EX2ToolsIV),
 * без framework AlertDialog/SwitchCompat — надёжнее на ГУ.
 */
public final class WebUiDialog {

    private WebUiDialog() {
    }

    private static int dp(Context c, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                value, c.getResources().getDisplayMetrics()));
    }

    public static void show(Context context) {
        final Context c = context.getApplicationContext();
        final Dialog dialog = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_web_ui);
        dialog.setCanceledOnTouchOutside(true);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int width = Math.min((int) (dm.widthPixels * 0.78f), dp(c, 920));
            window.setLayout(Math.max(dp(c, 320), width), WindowManager.LayoutParams.WRAP_CONTENT);
        }

        final FlymeSwitch toggle = dialog.findViewById(R.id.webUiToggle);
        final View toggleRow = dialog.findViewById(R.id.webUiToggleRow);
        final ImageView qr = dialog.findViewById(R.id.webUiQr);
        final TextView urlView = dialog.findViewById(R.id.webUiUrl);
        final TextView hint = dialog.findViewById(R.id.webUiHint);
        final View newQr = dialog.findViewById(R.id.webUiNewToken);
        final View close = dialog.findViewById(R.id.webUiClose);
        if (toggle == null || qr == null || urlView == null || hint == null
                || newQr == null || close == null) {
            LogStore.add(c, "web ui dialog: layout views missing");
            dialog.dismiss();
            return;
        }

        final Handler main = new Handler(Looper.getMainLooper());
        final ExecutorService qrExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ex2-webui-qr");
            t.setDaemon(true);
            return t;
        });

        final boolean[] binding = {false};
        final boolean[] alive = {true};
        final String[] lastUrl = {null};
        final Runnable[] refresh = new Runnable[1];

        final Runnable update = () -> {
            try {
                boolean enabled = Prefs.webUiEnabled(c);
                binding[0] = true;
                toggle.setChecked(enabled);
                binding[0] = false;
                newQr.setEnabled(enabled);
                newQr.setAlpha(enabled ? 1f : 0.45f);
                if (!enabled) {
                    lastUrl[0] = null;
                    qr.setVisibility(View.GONE);
                    urlView.setText("");
                    hint.setText(R.string.web_ui_off_hint);
                    return;
                }
                if (!WebUiService.isRunning()) {
                    lastUrl[0] = null;
                    qr.setVisibility(View.GONE);
                    urlView.setText("");
                    hint.setText(R.string.web_ui_starting_short);
                    return;
                }
                String url = WebUiService.phoneUrl(c);
                if (url == null) {
                    lastUrl[0] = null;
                    qr.setVisibility(View.GONE);
                    urlView.setText("");
                    hint.setText(R.string.web_ui_no_network_short);
                    return;
                }
                int hash = url.indexOf('#');
                String base = hash >= 0 ? url.substring(0, hash) : url;
                urlView.setText(c.getString(R.string.web_ui_url, base));
                hint.setText(R.string.web_ui_scan_hint);
                if (url.equals(lastUrl[0])) return;
                lastUrl[0] = url;
                qr.setVisibility(View.VISIBLE);
                qr.setImageBitmap(null);
                final String target = url;
                try {
                    qrExecutor.execute(() -> {
                        try {
                            Bitmap bmp = QrCode.encode(target, 520);
                            main.post(() -> {
                                if (alive[0] && target.equals(lastUrl[0])) qr.setImageBitmap(bmp);
                            });
                        } catch (Throwable t) {
                            main.post(() -> {
                                if (alive[0]) {
                                    hint.setText(c.getString(R.string.web_ui_qr_error, String.valueOf(t)));
                                }
                            });
                        }
                    });
                } catch (Throwable t) {
                    LogStore.add(c, "web ui qr queue failed: " + t);
                }
            } catch (Throwable t) {
                LogStore.add(c, "web ui dialog update failed: " + android.util.Log.getStackTraceString(t));
            }
        };

        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (binding[0]) return;
            LogStore.add(c, "web ui toggle: " + checked);
            Prefs.setWebUiEnabled(c, checked);
            try {
                if (checked) WebUiService.start(c);
                else WebUiService.stop(c);
            } catch (Throwable t) {
                LogStore.add(c, "web ui toggle failed: " + android.util.Log.getStackTraceString(t));
            }
            lastUrl[0] = null;
            update.run();
        });
        if (toggleRow != null) {
            toggleRow.setOnClickListener(v -> toggle.toggle());
        }
        newQr.setOnClickListener(v -> {
            if (!v.isEnabled()) return;
            Prefs.regenerateWebUiToken(c);
            lastUrl[0] = null;
            update.run();
        });
        close.setOnClickListener(v -> dialog.dismiss());

        refresh[0] = () -> {
            if (!alive[0]) return;
            update.run();
            main.postDelayed(refresh[0], 700L);
        };

        dialog.setOnShowListener(d -> {
            update.run();
            main.postDelayed(refresh[0], 700L);
        });
        dialog.setOnDismissListener(d -> {
            alive[0] = false;
            main.removeCallbacks(refresh[0]);
            qrExecutor.shutdownNow();
        });
        dialog.show();
    }
}
