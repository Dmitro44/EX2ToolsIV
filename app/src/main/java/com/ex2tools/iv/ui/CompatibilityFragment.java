package com.ex2tools.iv.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.Ttl65;
import com.ex2tools.iv.car.VideoDriver;
import com.ex2tools.iv.service.NavFixService;

/** Система → Совместимость и доработки: TTL 65, видеодрайвер, фикс навигаторов. */
public final class CompatibilityFragment extends Fragment {

    private FlymeSwitchRow switchTtl65;
    private FlymeSwitchRow switchVideoDriver;
    private FlymeSwitchRow switchNavFix;

    private Dialog ttlProgress;
    private Dialog videoProgress;
    private boolean ttlBusy;
    private boolean videoBusy;
    private boolean binding;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (sharedPreferences, key) -> {
                if (!isAdded()) return;
                updateFromPrefs();
            };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_compatibility, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();
        switchTtl65 = view.findViewById(R.id.switchTtl65);
        switchVideoDriver = view.findViewById(R.id.switchVideoDriver);
        switchNavFix = view.findViewById(R.id.switchNavFix);

        switchTtl65.setChecked(Prefs.ttl65(c));
        switchTtl65.setOnCheckedChangeListener((b, checked) -> {
            if (binding || ttlBusy) return;
            beginTtl65(checked);
        });

        switchVideoDriver.setChecked(Prefs.videoDriver(c));
        switchVideoDriver.setOnCheckedChangeListener((b, checked) -> {
            if (binding || videoBusy) return;
            if (checked) {
                binding = true;
                switchVideoDriver.setChecked(false);
                binding = false;
                Dialog confirm = FlymeDialog.showConfirm(c,
                        getString(R.string.video_driver_confirm_title),
                        getString(R.string.video_driver_confirm_message),
                        getString(R.string.confirm_yes), getString(R.string.cancel),
                        () -> beginVideoDriver(true));
                if (confirm != null) {
                    confirm.setOnDismissListener(d -> {
                        if (videoBusy) return;
                        binding = true;
                        switchVideoDriver.setChecked(false);
                        binding = false;
                    });
                }
            } else {
                beginVideoDriver(false);
            }
        });

        switchNavFix.setChecked(Prefs.navFix(c));
        switchNavFix.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setNavFix(c, checked);
            if (checked) {
                NavFixService.start(c);
                Toast.makeText(c, R.string.navfix_enabled, Toast.LENGTH_SHORT).show();
            } else {
                NavFixService.stop(c);
                FlymeDialog.showMessage(c,
                        getString(R.string.navfix_disable_title),
                        getString(R.string.navfix_disable_message),
                        getString(R.string.ok), null);
            }
        });
        updateFromPrefs();
    }

    private void updateFromPrefs() {
        if (!isAdded() || switchTtl65 == null) return;
        Context c = requireContext();
        binding = true;
        if (!ttlBusy) switchTtl65.setChecked(Prefs.ttl65(c));
        if (!videoBusy) switchVideoDriver.setChecked(Prefs.videoDriver(c));
        switchNavFix.setChecked(Prefs.navFix(c));
        binding = false;
    }

    private void beginTtl65(final boolean enable) {
        final Context app = requireContext().getApplicationContext();
        ttlBusy = true;
        final Dialog progress = showProgress(enable,
                R.string.ttl65_applying, R.string.ttl65_removing,
                R.string.ttl65_progress_message);
        ttlProgress = progress;
        new Thread(() -> {
            boolean ok;
            try {
                ok = Ttl65.apply(app, enable);
            } catch (Throwable t) {
                LogStore.add(app, "ttl65 failed: " + t);
                ok = false;
            }
            boolean result = ok;
            new Handler(Looper.getMainLooper()).post(() -> finishTtl65(enable, result, app, progress));
        }, "ttl65").start();
    }

    private void finishTtl65(boolean enable, boolean ok, Context app, Dialog progress) {
        ttlBusy = false;
        dismissProgress(progress);
        if (ttlProgress == progress) ttlProgress = null;
        if (ok) Prefs.setTtl65(app, enable);
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        switchTtl65.setChecked(ok ? enable : !enable);
        binding = false;
        if (ok) {
            Toast.makeText(c, enable ? R.string.ttl65_enabled
                    : R.string.ttl65_disabled, Toast.LENGTH_SHORT).show();
        } else {
            FlymeDialog.showMessage(c, getString(R.string.ttl65_title),
                    getString(R.string.ttl65_failed), getString(R.string.ok), null);
        }
    }

    private void beginVideoDriver(final boolean enable) {
        final Context app = requireContext().getApplicationContext();
        videoBusy = true;
        final Dialog progress = showProgress(enable,
                R.string.video_driver_applying, R.string.video_driver_removing,
                R.string.video_driver_progress_message);
        videoProgress = progress;
        new Thread(() -> {
            boolean ok;
            try {
                ok = VideoDriver.apply(app, enable);
            } catch (Throwable t) {
                LogStore.add(app, "video driver failed: " + t);
                ok = false;
            }
            boolean result = ok;
            new Handler(Looper.getMainLooper()).post(() -> finishVideoDriver(enable, result, app, progress));
        }, "video-driver").start();
    }

    private void finishVideoDriver(boolean enable, boolean ok, Context app, Dialog progress) {
        videoBusy = false;
        dismissProgress(progress);
        if (videoProgress == progress) videoProgress = null;
        if (ok) Prefs.setVideoDriver(app, enable);
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        switchVideoDriver.setChecked(ok ? enable : !enable);
        binding = false;
        if (ok) {
            Toast.makeText(c, enable ? R.string.video_driver_enabled
                    : R.string.video_driver_disabled, Toast.LENGTH_SHORT).show();
        } else {
            String message = getString(R.string.video_driver_failed);
            String detail = VideoDriver.lastMessage();
            if (detail != null && !detail.isEmpty()) message += "\n\n" + detail;
            FlymeDialog.showMessage(c, getString(R.string.video_driver_title), message,
                    getString(R.string.ok), null);
        }
    }

    private Dialog showProgress(boolean enable, int applying, int removing, int message) {
        Context c = requireContext();
        Dialog d = new Dialog(c, R.style.Theme_EX2ToolsIV_Dialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(R.layout.dialog_rvc_progress);
        d.setCanceledOnTouchOutside(false);
        d.setCancelable(false);
        TextView title = d.findViewById(R.id.progressTitle);
        TextView msg = d.findViewById(R.id.progressMessage);
        ProgressBar bar = d.findViewById(R.id.progressBar);
        title.setText(enable ? applying : removing);
        msg.setText(message);
        bar.setIndeterminate(true);
        Window window = d.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.52f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        d.show();
        return d;
    }

    private void dismissProgress(Dialog progress) {
        if (progress == null) return;
        try {
            progress.dismiss();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        Prefs.get(requireContext()).registerOnSharedPreferenceChangeListener(prefListener);
        updateFromPrefs();
    }

    @Override
    public void onPause() {
        Prefs.get(requireContext()).unregisterOnSharedPreferenceChangeListener(prefListener);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        for (Dialog d : new Dialog[]{ttlProgress, videoProgress}) {
            if (d != null) {
                try { d.dismiss(); } catch (Throwable ignored) {}
            }
        }
        ttlProgress = null;
        videoProgress = null;
        super.onDestroyView();
    }
}
