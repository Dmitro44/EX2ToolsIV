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
import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.body.BodyController;
import com.ex2tools.iv.car.CarConnection;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.RvcBlackBackground;
import com.ex2tools.iv.car.Ttl65;
import com.ex2tools.iv.car.VideoDriver;
import com.ex2tools.iv.drive.DriveController;
import com.ex2tools.iv.service.DriveRegenWatchService;
import com.ex2tools.iv.service.NavFixService;
import com.ex2tools.iv.widgets.StockLauncherCards;
import com.google.android.material.button.MaterialButton;

public final class CarFragment extends Fragment {

    private static final int REQ_LOCATION = 43;

    private View panelDrive;
    private View panelOptimize;
    private FlymeSegmentedGroup tabs;
    private FlymeSegmentedGroup driveGroup;
    private FlymeSegmentedGroup regenGroup;
    private FlymeSegmentedGroup autoLockTimeGroup;
    private FlymeSwitchRow autoApply;
    private FlymeSwitchRow switchSpeedAutoLock;
    private FlymeSwitchRow switchRvcBlack;
    private FlymeSwitchRow switchTtl65;
    private FlymeSwitchRow switchVideoDriver;
    private FlymeSwitchRow switchAutoLock;
    private FlymeSwitchRow switchLockStatusBar;
    private FlymeSwitchRow switchWipersOnLock;
    private FlymeSwitchRow switchComfort;
    private FlymeSwitchRow switchWindowFollow;
    private View windowFollowOptions;
    private TextView windowFollowPercentRow;
    private FlymeSwitchRow switchWindowFollowOpposite;
    private FlymeSwitchRow switchWindowFollowFrontOnly;
    private FlymeSwitchRow switchNavFix;
    private FlymeSwitchRow switchClimate;
    private FlymeSwitchRow switchScenarios;
    private MaterialButton settingsAutoLockApps;
    private TextView applyResult;

    private Dialog rvcProgress;
    private Dialog ttlProgress;
    private Dialog videoProgress;
    private boolean rvcBusy;
    private boolean ttlBusy;
    private boolean videoBusy;
    private boolean binding;
    private int selectedTab;
    private int applyToken;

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
        return inflater.inflate(R.layout.fragment_car, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();
        panelDrive = view.findViewById(R.id.carPanelDrive);
        panelOptimize = view.findViewById(R.id.carPanelOptimize);
        tabs = view.findViewById(R.id.carTabs);
        driveGroup = view.findViewById(R.id.driveGroup);
        regenGroup = view.findViewById(R.id.regenGroup);
        autoLockTimeGroup = view.findViewById(R.id.autoLockTimeGroup);
        autoApply = view.findViewById(R.id.autoApply);
        switchSpeedAutoLock = view.findViewById(R.id.switchSpeedAutoLock);
        switchRvcBlack = view.findViewById(R.id.switchRvcBlack);
        switchTtl65 = view.findViewById(R.id.switchTtl65);
        switchVideoDriver = view.findViewById(R.id.switchVideoDriver);
        switchAutoLock = view.findViewById(R.id.switchAutoLock);
        switchLockStatusBar = view.findViewById(R.id.switchLockStatusBar);
        switchWipersOnLock = view.findViewById(R.id.switchWipersOnLock);
        switchComfort = view.findViewById(R.id.switchComfort);
        switchWindowFollow = view.findViewById(R.id.switchWindowFollow);
        windowFollowOptions = view.findViewById(R.id.windowFollowOptions);
        windowFollowPercentRow = view.findViewById(R.id.windowFollowPercentRow);
        switchWindowFollowOpposite = view.findViewById(R.id.switchWindowFollowOpposite);
        switchWindowFollowFrontOnly = view.findViewById(R.id.switchWindowFollowFrontOnly);
        switchNavFix = view.findViewById(R.id.switchNavFix);
        switchClimate = view.findViewById(R.id.switchClimate);
        switchScenarios = view.findViewById(R.id.switchScenarios);
        settingsAutoLockApps = view.findViewById(R.id.settingsAutoLockApps);
        applyResult = view.findViewById(R.id.applyResult);
        view.findViewById(R.id.widgetStockCardsHide)
                .setOnClickListener(v -> setStockCardsHidden(c, true));
        view.findViewById(R.id.widgetStockCardsShow)
                .setOnClickListener(v -> setStockCardsHidden(c, false));

        if (savedInstanceState != null) selectedTab = savedInstanceState.getInt("car_tab", 0);
        tabs.addOnButtonCheckedListener((group, checkedId, checked) -> {
            if (!checked || binding) return;
            selectedTab = checkedId == R.id.carTabOptimize ? 1 : 0;
            applyTab();
        });
        tabs.check(selectedTab == 1 ? R.id.carTabOptimize : R.id.carTabDrive);
        applyTab();

        binding = true;
        driveGroup.check(driveButton(Prefs.drive(c)));
        regenGroup.check(regenButton(Prefs.regen(c)));
        binding = false;

        driveGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            Prefs.setDrive(requireContext(), driveValue(checkedId));
            applyFromSelection();
        });
        regenGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            Prefs.setRegen(requireContext(), regenValue(checkedId));
            applyFromSelection();
        });

        autoApply.setChecked(Prefs.autoApply(c));
        autoApply.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setAutoApply(c, checked);
            DriveRegenWatchService.sync(c);
            if (checked) Toast.makeText(c, R.string.auto_apply_on, Toast.LENGTH_SHORT).show();
        });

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

        switchClimate.setChecked(Prefs.climateUiVisible(c));
        switchClimate.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Context ctx = requireContext();
            // Только показ/скрытие вкладки. Автоклимат включается тумблером
            // внутри самой вкладки «Климат-контроль».
            Prefs.setClimateUiVisible(ctx, checked);
            if (requireActivity() instanceof MainActivity) {
                ((MainActivity) requireActivity()).refreshClimateNav();
            }
        });

        switchScenarios.setChecked(Prefs.scenariosVisible(c));
        switchScenarios.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setScenariosVisible(requireContext(), checked);
            if (requireActivity() instanceof MainActivity) {
                ((MainActivity) requireActivity()).refreshScenariosNav();
            }
            com.ex2tools.iv.scenarios.ScenarioService.sync(requireContext());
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

    private void applyTab() {
        if (panelDrive == null || panelOptimize == null) return;
        panelDrive.setVisibility(selectedTab == 0 ? View.VISIBLE : View.GONE);
        panelOptimize.setVisibility(selectedTab == 1 ? View.VISIBLE : View.GONE);
    }

    private void updateFromPrefs() {
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        driveGroup.check(driveButton(Prefs.drive(c)));
        regenGroup.check(regenButton(Prefs.regen(c)));
        autoApply.setChecked(Prefs.autoApply(c));
        switchSpeedAutoLock.setChecked(Prefs.speedAutoLock(c));
        switchRvcBlack.setChecked(Prefs.rvcBlackBackground(c));
        if (!ttlBusy) switchTtl65.setChecked(Prefs.ttl65(c));
        if (!videoBusy) switchVideoDriver.setChecked(Prefs.videoDriver(c));
        switchWipersOnLock.setChecked(Prefs.wipersOnLock(c));
        if (switchLockStatusBar != null) switchLockStatusBar.setChecked(Prefs.lockStatusBar(c));
        if (switchClimate != null) switchClimate.setChecked(Prefs.climateUiVisible(c));
        if (switchScenarios != null) switchScenarios.setChecked(Prefs.scenariosVisible(c));
        switchNavFix.setChecked(Prefs.navFix(c));
        switchComfort.setChecked(Prefs.comfortRestore(c));
        switchWindowFollow.setChecked(Prefs.windowFollowDoor(c));
        updateWindowFollowUi(c);
        boolean autoLock = Prefs.autoLock(c);
        switchAutoLock.setChecked(autoLock);
        autoLockTimeGroup.check(autoLockButton(Prefs.autoLockTimeoutSec(c)));
        updateAutoLockTimeVisibility(autoLock);
        binding = false;
        String result = Prefs.lastResult(c);
        String applied = Prefs.lastApplied(c);
        if (result.isEmpty()) applyResult.setText(R.string.regen_apply_hint);
        else applyResult.setText(result + (applied.isEmpty() ? "" : "\n" + applied));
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

    private void applyFromSelection() {
        if (!isAdded()) return;
        final Context app = requireContext().getApplicationContext();
        applyResult.setText(R.string.applying);
        ((MainActivity) requireActivity()).restartDriveApply(true);
        final int token = ++applyToken;
        applyResult.postDelayed(() -> {
            if (!isAdded() || token != applyToken) return;
            DriveController dc = DriveController.get();
            Integer drive = dc.freshDrive();
            Integer regen = dc.freshRegen();
            String actual = (drive == null ? "?" : CarProps.driveLabel(app, drive))
                    + " / " + (regen == null ? "?" : CarProps.regenLabel(app, regen));
            boolean exact = drive != null && regen != null
                    && drive == Prefs.drive(app) && regen == Prefs.regen(app);
            LogStore.add(app, "apply from ui: want=" + Prefs.drive(app) + "/" + Prefs.regen(app)
                    + " read=" + drive + "/" + regen + " exact=" + exact);
            applyResult.setText(exact ? getString(R.string.drive_applied)
                    : getString(R.string.drive_apply_refused, actual));
        }, 2200L);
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

    private int driveButton(int value) {
        if (value == CarProps.DRIVE_ECO) return R.id.driveEco;
        if (value == CarProps.DRIVE_SPORT) return R.id.driveSport;
        return R.id.driveComfort;
    }

    private int regenButton(int value) {
        if (value == CarProps.REGEN_WEAK) return R.id.regenWeak;
        if (value == CarProps.REGEN_STRONG) return R.id.regenStrong;
        return R.id.regenMedium;
    }

    private int driveValue(int buttonId) {
        if (buttonId == R.id.driveEco) return CarProps.DRIVE_ECO;
        if (buttonId == R.id.driveSport) return CarProps.DRIVE_SPORT;
        return CarProps.DRIVE_COMFORT;
    }

    private int regenValue(int buttonId) {
        if (buttonId == R.id.regenWeak) return CarProps.REGEN_WEAK;
        if (buttonId == R.id.regenStrong) return CarProps.REGEN_STRONG;
        return CarProps.REGEN_MEDIUM;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("car_tab", selectedTab);
    }

    private void setStockCardsHidden(Context context, boolean hidden) {
        Toast.makeText(context, StockLauncherCards.setHidden(context, hidden), Toast.LENGTH_SHORT)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_LOCATION || !isAdded()) return;
        if (grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (Prefs.climateEnabled(requireContext())) {
                com.ex2tools.iv.sensor.CabinSensor.get(requireContext()).start();
            }
        } else {
            Toast.makeText(requireContext(), R.string.climate_permission, Toast.LENGTH_LONG).show();
        }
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
        for (Dialog d : new Dialog[]{rvcProgress, ttlProgress, videoProgress}) {
            if (d != null) {
                try { d.dismiss(); } catch (Throwable ignored) {}
            }
        }
        rvcProgress = null;
        ttlProgress = null;
        videoProgress = null;
        super.onDestroyView();
    }
}
