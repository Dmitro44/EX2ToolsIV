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
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.body.BodyController;
import com.ex2tools.iv.car.CarConnection;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.RvcBlackBackground;
import com.ex2tools.iv.starapps.StarAppsManager;

/** Автомобиль → Комфорт: автоблокировки, стеклоочистители, окна, камера заднего хода. */
public final class CarComfortFragment extends Fragment {

    private FlymeSegmentedGroup autoLockTimeGroup;
    private FlymeSwitchRow switchSpeedAutoLock;
    private FlymeSwitchRow switchRvcBlack;
    private FlymeSwitchRow switchAutoLock;
    private FlymeSwitchRow switchLockStatusBar;
    private FlymeSwitchRow switchLockBottomBar;
    private FlymeSwitchRow switchLockMusicTitle;
    private FlymeSwitchRow switchWipersOnLock;
    private FlymeSwitchRow switchStarAacp;
    private FlymeSwitchRow switchStarViper;
    private FlymeSwitchRow switchComfort;
    private FlymeSwitchRow switchWindowFollow;
    private View windowFollowOptions;
    private TextView windowFollowPercentRow;
    private FlymeSwitchRow switchWindowFollowOpposite;
    private FlymeSwitchRow switchWindowFollowFrontOnly;
    private com.google.android.material.button.MaterialButton settingsAutoLockApps;

    private Dialog rvcProgress;
    private boolean rvcBusy;
    private Dialog starProgress;
    private boolean starBusy;
    private boolean binding;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (sharedPreferences, key) -> {
                if (!isAdded()) return;
                if (key != null && key.startsWith("sensor_")) return;
                if ("climate_target".equals(key) || "climate_trim".equals(key)
                        || "climate_action_at".equals(key)) return;
                updateFromPrefs();
            };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_car_comfort, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();
        autoLockTimeGroup = view.findViewById(R.id.autoLockTimeGroup);
        switchSpeedAutoLock = view.findViewById(R.id.switchSpeedAutoLock);
        switchRvcBlack = view.findViewById(R.id.switchRvcBlack);
        switchAutoLock = view.findViewById(R.id.switchAutoLock);
        switchLockStatusBar = view.findViewById(R.id.switchLockStatusBar);
        switchLockBottomBar = view.findViewById(R.id.switchLockBottomBar);
        switchLockMusicTitle = view.findViewById(R.id.switchLockMusicTitle);
        switchWipersOnLock = view.findViewById(R.id.switchWipersOnLock);
        switchComfort = view.findViewById(R.id.switchComfort);
        switchWindowFollow = view.findViewById(R.id.switchWindowFollow);
        windowFollowOptions = view.findViewById(R.id.windowFollowOptions);
        windowFollowPercentRow = view.findViewById(R.id.windowFollowPercentRow);
        switchWindowFollowOpposite = view.findViewById(R.id.switchWindowFollowOpposite);
        switchWindowFollowFrontOnly = view.findViewById(R.id.switchWindowFollowFrontOnly);
        settingsAutoLockApps = view.findViewById(R.id.settingsAutoLockApps);
        switchStarAacp = view.findViewById(R.id.switchStarAacp);
        switchStarViper = view.findViewById(R.id.switchStarViper);

        switchSpeedAutoLock.setChecked(Prefs.speedAutoLock(c));
        switchSpeedAutoLock.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            if (!checked) {
                binding = true;
                switchSpeedAutoLock.setChecked(true);
                binding = false;
                FlymeDialog.showConfirm(c,
                        getString(R.string.speed_auto_lock_disable_title),
                        getString(R.string.speed_auto_lock_disable_message),
                        getString(R.string.yes), getString(R.string.cancel),
                        () -> applySpeedAutoLock(false));
            } else {
                applySpeedAutoLock(true);
            }
        });

        switchRvcBlack.setChecked(Prefs.rvcBlackBackground(c));
        switchRvcBlack.setOnCheckedChangeListener((b, checked) -> {
            if (binding || rvcBusy) return;
            if (checked) {
                binding = true;
                switchRvcBlack.setChecked(false);
                binding = false;
                Dialog confirm = FlymeDialog.showConfirm(c,
                        getString(R.string.rvc_black_confirm_title),
                        getString(R.string.rvc_black_confirm_message),
                        getString(R.string.confirm_yes), getString(R.string.cancel),
                        () -> beginRvcBlack(true));
                if (confirm != null) {
                    confirm.setOnDismissListener(d -> {
                        binding = true;
                        switchRvcBlack.setChecked(false);
                        binding = false;
                    });
                }
            } else {
                beginRvcBlack(false);
            }
        });

        switchStarAacp.setChecked(StarAppsManager.isInstalled(c, StarAppsManager.PKG_AACP));
        switchStarAacp.setOnCheckedChangeListener((b, checked) -> {
            if (binding || starBusy) return;
            applyStarApp(StarAppsManager.PKG_AACP, checked, R.string.star_aacp_title);
        });
        switchStarViper.setChecked(StarAppsManager.isInstalled(c, StarAppsManager.PKG_VIPER));
        switchStarViper.setOnCheckedChangeListener((b, checked) -> {
            if (binding || starBusy) return;
            applyStarApp(StarAppsManager.PKG_VIPER, checked, R.string.star_viper_title);
        });

        switchAutoLock.setChecked(Prefs.autoLock(c));
        autoLockTimeGroup.check(autoLockButton(Prefs.autoLockTimeoutSec(c)));
        updateAutoLockTimeVisibility(Prefs.autoLock(c));
        settingsAutoLockApps.setOnClickListener(v ->
                AutoLockAppsDialog.show(requireContext(), this::updateAutoLockAppsButton));
        updateAutoLockAppsButton();
        switchAutoLock.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setAutoLock(requireContext(), checked);
            updateAutoLockTimeVisibility(checked);
            com.ex2tools.iv.lock.AutoLockService.sync(requireContext());
            Toast.makeText(requireContext(),
                    checked ? R.string.settings_auto_lock_on : R.string.settings_auto_lock_off,
                    Toast.LENGTH_SHORT).show();
        });
        autoLockTimeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            int sec = checkedId == R.id.autoLock30 ? 30 : checkedId == R.id.autoLock300 ? 300 : 60;
            Prefs.setAutoLockTimeoutSec(requireContext(), sec);
        });

        switchWipersOnLock.setChecked(Prefs.wipersOnLock(c));
        switchWipersOnLock.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setWipersOnLock(c, checked);
            com.ex2tools.iv.body.WipersOnLockService.sync(c);
        });

        switchLockStatusBar.setChecked(Prefs.lockStatusBar(c));
        switchLockStatusBar.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setLockStatusBar(requireContext(), checked);
        });

        switchLockBottomBar.setChecked(Prefs.lockBottomBar(c));
        switchLockBottomBar.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setLockBottomBar(requireContext(), checked);
        });

        switchLockMusicTitle.setChecked(Prefs.lockMusicTitle(c));
        switchLockMusicTitle.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setLockMusicTitle(requireContext(), checked);
        });

        switchWindowFollow.setChecked(Prefs.windowFollowDoor(c));
        switchWindowFollow.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setWindowFollowDoor(requireContext(), checked);
            updateWindowFollowUi(c);
            if (checked) com.ex2tools.iv.service.WindowFollowService.startIfEnabled(c);
            else com.ex2tools.iv.service.WindowFollowService.stop(c);
        });
        FlymePress.bind(windowFollowPercentRow);
        windowFollowPercentRow.setOnClickListener(v -> showWindowFollowPercentDialog());
        switchWindowFollowOpposite.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setWindowFollowOpposite(requireContext(), checked);
        });
        switchWindowFollowFrontOnly.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setWindowFollowFrontOnly(requireContext(), checked);
        });

        switchComfort.setChecked(Prefs.comfortRestore(c));
        switchComfort.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setComfortRestore(requireContext(), checked);
            com.ex2tools.iv.service.ComfortRestoreService.sync(c);
        });

        updateFromPrefs();
    }

    private void updateFromPrefs() {
        if (!isAdded() || switchComfort == null) return;
        Context c = requireContext();
        binding = true;
        switchSpeedAutoLock.setChecked(Prefs.speedAutoLock(c));
        switchRvcBlack.setChecked(Prefs.rvcBlackBackground(c));
        switchWipersOnLock.setChecked(Prefs.wipersOnLock(c));
        switchLockStatusBar.setChecked(Prefs.lockStatusBar(c));
        switchLockBottomBar.setChecked(Prefs.lockBottomBar(c));
        switchLockMusicTitle.setChecked(Prefs.lockMusicTitle(c));
        switchComfort.setChecked(Prefs.comfortRestore(c));
        switchWindowFollow.setChecked(Prefs.windowFollowDoor(c));
        if (!starBusy) {
            switchStarAacp.setChecked(StarAppsManager.isInstalled(c, StarAppsManager.PKG_AACP));
            switchStarViper.setChecked(StarAppsManager.isInstalled(c, StarAppsManager.PKG_VIPER));
        }
        switchStarAacp.setEnabled(!starBusy);
        switchStarViper.setEnabled(!starBusy);
        updateWindowFollowUi(c);
        boolean autoLock = Prefs.autoLock(c);
        switchAutoLock.setChecked(autoLock);
        autoLockTimeGroup.check(autoLockButton(Prefs.autoLockTimeoutSec(c)));
        updateAutoLockTimeVisibility(autoLock);
        binding = false;
    }

    private void updateWindowFollowUi(Context c) {
        if (windowFollowOptions == null) return;
        boolean enabled = Prefs.windowFollowDoor(c);
        windowFollowOptions.setVisibility(enabled ? View.VISIBLE : View.GONE);
        boolean old = binding;
        binding = true;
        switchWindowFollowOpposite.setChecked(Prefs.windowFollowOpposite(c));
        switchWindowFollowFrontOnly.setChecked(Prefs.windowFollowFrontOnly(c));
        binding = old;
        windowFollowPercentRow.setText(getString(R.string.window_follow_percent_value,
                Prefs.windowFollowPercent(c)));
    }

    private void showWindowFollowPercentDialog() {
        if (!isAdded()) return;
        final Context c = requireContext();
        int current = Prefs.windowFollowPercent(c);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), 0);
        TextView value = new TextView(c);
        value.setText(getString(R.string.window_follow_percent_value, current));
        value.setTextColor(c.getColor(R.color.flyme_label_level1));
        value.setTextSize(22f);
        box.addView(value);
        SeekBar seek = new SeekBar(c);
        seek.setMax(99);
        seek.setProgress(Math.max(0, Math.min(99, current - 1)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(getString(R.string.window_follow_percent_value, progress + 1));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        seekParams.topMargin = dp(c, 12);
        box.addView(seek, seekParams);
        new FlymeDialogBuilder(c)
                .setTitle(R.string.window_follow_percent_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    Prefs.setWindowFollowPercent(c, seek.getProgress() + 1);
                    updateWindowFollowUi(c);
                })
                .show();
    }

    private static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    private void applySpeedAutoLock(boolean enabled) {
        Context c = requireContext();
        Prefs.setSpeedAutoLock(c, enabled);
        new Thread(() -> {
            com.ex2tools.iv.vehicle.CommandDispatcher.Result result =
                    BodyController.get().setSpeedAutoLock(enabled);
            final boolean ok = result != null && result.ok();
            LogStore.add(c, "speed auto lock " + (enabled ? "on" : "off") + ": " + ok
                    + (result == null ? "" : " " + result.status));
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded()) return;
                if (!ok) {
                    binding = true;
                    switchSpeedAutoLock.setChecked(!enabled);
                    binding = false;
                    Toast.makeText(c, R.string.speed_auto_lock_error, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(c, enabled ? R.string.speed_auto_lock_on
                            : R.string.speed_auto_lock_off, Toast.LENGTH_SHORT).show();
                }
            });
        }, "speed-auto-lock").start();
    }

    private void refreshSpeedAutoLock() {
        Context c = getContext();
        if (c == null) return;
        new Thread(() -> {
            CarConnection cc = CarConnection.get();
            if (!cc.ensure(c)) return;
            int value = cc.readInt(CarProps.SPEED_AUTO_LOCK, 0);
            if (value == Integer.MIN_VALUE) return;
            boolean actual;
            if (value == 1) actual = false;
            else if (value == 2 || value == 3) actual = true;
            else return;
            Prefs.setSpeedAutoLock(c, actual);
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded() || switchSpeedAutoLock == null) return;
                binding = true;
                switchSpeedAutoLock.setChecked(actual);
                binding = false;
            });
        }, "speed-auto-lock-read").start();
    }

    private void beginRvcBlack(final boolean enable) {
        final Context app = requireContext().getApplicationContext();
        rvcBusy = true;
        final Dialog progress = showProgress(enable,
                R.string.rvc_black_applying, R.string.rvc_black_removing,
                R.string.rvc_black_confirm_message);
        rvcProgress = progress;
        new Thread(() -> {
            boolean ok = enable ? RvcBlackBackground.apply(app) : RvcBlackBackground.remove(app);
            new Handler(Looper.getMainLooper()).post(() -> finishRvcBlack(enable, ok, app, progress));
        }, "rvc-black").start();
    }

    private void finishRvcBlack(boolean enable, boolean ok, Context app, Dialog progress) {
        rvcBusy = false;
        dismissProgress(progress);
        if (rvcProgress == progress) rvcProgress = null;
        if (ok) Prefs.setRvcBlackBackground(app, enable);
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        switchRvcBlack.setChecked(ok ? enable : !enable);
        binding = false;
        if (ok) {
            Toast.makeText(c, enable ? R.string.rvc_black_enabled
                    : R.string.rvc_black_disabled, Toast.LENGTH_SHORT).show();
        } else {
            String message = getString(R.string.rvc_black_failed);
            String detail = RvcBlackBackground.lastMessage();
            if (detail != null && !detail.isEmpty()) message += "\n\n" + detail;
            FlymeDialog.showMessage(c, getString(R.string.rvc_black_title), message,
                    getString(R.string.ok), null);
        }
    }

    private void applyStarApp(String packageName, boolean install, int titleRes) {
        if (!isAdded()) return;
        final Context app = requireContext().getApplicationContext();
        starBusy = true;
        binding = true;
        switchStarAacp.setEnabled(false);
        switchStarViper.setEnabled(false);
        binding = false;
        final Dialog progress = showProgress(
                install ? R.string.star_installing : R.string.star_removing,
                install ? R.string.star_install_message : R.string.star_remove_message);
        starProgress = progress;
        new Thread(() -> {
            StarAppsManager.Result result = install
                    ? StarAppsManager.install(app, packageName)
                    : StarAppsManager.uninstall(app, packageName);
            new Handler(Looper.getMainLooper()).post(() ->
                    finishStarApp(install, titleRes, result, progress));
        }, "star-apps").start();
    }

    private void finishStarApp(boolean install, int titleRes, StarAppsManager.Result result,
                               Dialog progress) {
        starBusy = false;
        dismissProgress(progress);
        if (starProgress == progress) starProgress = null;
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        switchStarAacp.setEnabled(true);
        switchStarViper.setEnabled(true);
        switchStarAacp.setChecked(StarAppsManager.isInstalled(c, StarAppsManager.PKG_AACP));
        switchStarViper.setChecked(StarAppsManager.isInstalled(c, StarAppsManager.PKG_VIPER));
        binding = false;
        if (result != null && result.ok) {
            Toast.makeText(c, install
                            ? getString(R.string.star_installed, getString(titleRes))
                            : getString(R.string.star_removed, getString(titleRes)),
                    Toast.LENGTH_SHORT).show();
        } else {
            String message = getString(install
                    ? R.string.star_install_failed : R.string.star_remove_failed,
                    getString(titleRes));
            if (result != null && result.message != null && !result.message.isEmpty()) {
                message += "\n\n" + result.message;
            }
            FlymeDialog.showMessage(c, getString(titleRes), message, getString(R.string.ok), null);
        }
    }

    private Dialog showProgress(boolean enable, int applying, int removing, int message) {
        return showProgress(enable ? applying : removing, message);
    }

    private Dialog showProgress(int titleRes, int messageRes) {
        Context c = requireContext();
        Dialog d = new Dialog(c, R.style.Theme_EX2ToolsIV_Dialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(R.layout.dialog_rvc_progress);
        d.setCanceledOnTouchOutside(false);
        d.setCancelable(false);
        TextView title = d.findViewById(R.id.progressTitle);
        TextView msg = d.findViewById(R.id.progressMessage);
        ProgressBar bar = d.findViewById(R.id.progressBar);
        title.setText(titleRes);
        msg.setText(messageRes);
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

    private void updateAutoLockTimeVisibility(boolean enabled) {
        if (autoLockTimeGroup != null) {
            autoLockTimeGroup.setVisibility(enabled ? View.VISIBLE : View.GONE);
        }
        if (settingsAutoLockApps != null) {
            settingsAutoLockApps.setVisibility(enabled ? View.VISIBLE : View.GONE);
        }
    }

    private void updateAutoLockAppsButton() {
        if (settingsAutoLockApps == null || !isAdded()) return;
        int count = Prefs.autoLockExcludedApps(requireContext()).size();
        settingsAutoLockApps.setText(count > 0
                ? getString(R.string.settings_auto_lock_apps_count, count)
                : getString(R.string.settings_auto_lock_apps));
    }

    private static int autoLockButton(int seconds) {
        if (seconds <= 30) return R.id.autoLock30;
        if (seconds >= 300) return R.id.autoLock300;
        return R.id.autoLock60;
    }

    @Override
    public void onResume() {
        super.onResume();
        Prefs.get(requireContext()).registerOnSharedPreferenceChangeListener(prefListener);
        updateFromPrefs();
        refreshSpeedAutoLock();
    }

    @Override
    public void onPause() {
        Prefs.get(requireContext()).unregisterOnSharedPreferenceChangeListener(prefListener);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (rvcProgress != null) {
            try { rvcProgress.dismiss(); } catch (Throwable ignored) {}
        }
        rvcProgress = null;
        if (starProgress != null) {
            try { starProgress.dismiss(); } catch (Throwable ignored) {}
        }
        starProgress = null;
        super.onDestroyView();
    }
}
