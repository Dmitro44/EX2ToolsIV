package com.ex2tools.iv.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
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
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.apps.ApkPickerDialog;
import com.ex2tools.iv.backup.SettingsBackup;
import com.ex2tools.iv.car.Ttl65;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.service.DriveRegenWatchService;
import com.ex2tools.iv.service.MicToastSuppressor;
import com.ex2tools.iv.service.NavFixService;
import com.ex2tools.iv.service.SelfUninstall;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.status.StatusIconService;
import com.ex2tools.iv.tasks.TaskManagerButtonService;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Система → Обслуживание: перезагрузка, сброс, резервная копия, удаление приложения. */
public final class SystemFragment extends Fragment {

    private boolean backupBusy;
    private boolean diagBusy;
    private boolean diagBinding;
    private FlymeSwitchRow diagLogSwitch;
    private TextView diagLogStatus;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_system, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();

        view.findViewById(R.id.settingsReboot).setOnClickListener(v ->
                FlymeDialog.showConfirm(requireContext(),
                        getString(R.string.settings_reboot_confirm_title),
                        getString(R.string.settings_reboot_confirm_message),
                        getString(R.string.yes), getString(R.string.cancel),
                        this::rebootHeadUnit));

        view.findViewById(R.id.settingsDefaults).setOnClickListener(v -> {
            final Context app = requireContext().getApplicationContext();
            FlymeDialog.showConfirm(requireContext(),
                    getString(R.string.settings_restore_defaults),
                    getString(R.string.restore_defaults_confirm),
                    getString(R.string.yes), getString(R.string.cancel),
                    () -> new Thread(() -> {
                        boolean ttlWasEnabled = Prefs.ttl65(app);
                        ServiceModeManager.restoreAll(app);
                        Prefs.reset(app);
                        com.ex2tools.iv.tasks.LauncherWhitelistOverlay.syncAsync(app, "reset");
                        if (ttlWasEnabled) Ttl65.apply(app, false);
                        StatusIconService.stop(app);
                        StatusIconService.sync(app);
                        ScreenshotButtonService.stop(app);
                        ScreenshotButtonService.sync(app);
                        TaskManagerButtonService.stop(app);
                        NavFixService.stop(app);
                        DriveRegenWatchService.stop(app);
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (!isAdded()) return;
                            Toast.makeText(requireContext(), R.string.done,
                                    Toast.LENGTH_SHORT).show();
                        });
                    }).start());
        });

        view.findViewById(R.id.settingsScreenClean).setOnClickListener(v ->
                FlymeDialog.showConfirm(requireContext(),
                        getString(R.string.screen_clean_confirm_title),
                        getString(R.string.screen_clean_confirm_message),
                        getString(R.string.screen_clean_start), getString(R.string.cancel),
                        () -> startActivity(new android.content.Intent(
                                requireContext(), ScreenCleanActivity.class))));

        view.findViewById(R.id.settingsExport).setOnClickListener(v -> startExport());
        view.findViewById(R.id.settingsUninstallBackup).setOnClickListener(v -> startExport());
        view.findViewById(R.id.settingsImport).setOnClickListener(v -> {
            if (backupBusy) {
                Toast.makeText(requireContext(), R.string.settings_import_busy,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            ApkPickerDialog.showBackupOpen(requireContext(), this::confirmImport);
        });
        view.findViewById(R.id.settingsUninstall).setOnClickListener(v ->
                FlymeDialog.showConfirm(requireContext(),
                        getString(R.string.settings_uninstall_confirm_title),
                        getString(R.string.settings_uninstall_confirm_message),
                        getString(R.string.yes), getString(R.string.cancel),
                        this::confirmSelfUninstall));

        bindDiagnostics(view);
    }

    private void bindDiagnostics(@NonNull View view) {
        Context c = requireContext();
        diagLogSwitch = view.findViewById(R.id.diagLogSwitch);
        diagLogStatus = view.findViewById(R.id.diagLogStatus);
        diagBinding = true;
        diagLogSwitch.setChecked(com.ex2tools.iv.diag.SystemLogRecorder.isEnabled(c));
        diagBinding = false;
        updateDiagStatus(c);
        diagLogSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (diagBinding || diagBusy) return;
            Context app = requireContext().getApplicationContext();
            com.ex2tools.iv.diag.SystemLogRecorder.setEnabled(app, checked);
            updateDiagStatus(requireContext());
        });
        view.findViewById(R.id.diagLogSave).setOnClickListener(v -> {
            if (diagBusy || !isAdded()) return;
            diagBusy = true;
            final Context app = requireContext().getApplicationContext();
            Toast.makeText(requireContext(), R.string.diag_log_saving, Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                final String path = com.ex2tools.iv.diag.SystemLogRecorder.saveZip(app);
                new Handler(Looper.getMainLooper()).post(() -> {
                    diagBusy = false;
                    if (!isAdded()) return;
                    Context ctx = requireContext();
                    if (path != null) {
                        diagLogStatus.setText(getString(R.string.diag_log_status_saved, path));
                        Toast.makeText(ctx, getString(R.string.diag_log_saved_to, path),
                                Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(ctx, R.string.diag_log_save_failed,
                                Toast.LENGTH_LONG).show();
                    }
                });
            }, "diag-save").start();
        });
        view.findViewById(R.id.diagLogClear).setOnClickListener(v -> {
            if (diagBusy || !isAdded()) return;
            FlymeDialog.showConfirm(requireContext(),
                    getString(R.string.diag_log_clear_confirm_title),
                    getString(R.string.diag_log_clear_confirm_message),
                    getString(R.string.diag_log_clear_action), getString(R.string.cancel),
                    this::clearDiagnostics);
        });
    }

    private void clearDiagnostics() {
        if (diagBusy || !isAdded()) return;
        diagBusy = true;
        final Context app = requireContext().getApplicationContext();
        new Thread(() -> {
            com.ex2tools.iv.diag.SystemLogRecorder.clearAll(app);
            new Handler(Looper.getMainLooper()).post(() -> {
                diagBusy = false;
                if (!isAdded()) return;
                updateDiagStatus(requireContext());
                Toast.makeText(requireContext(), R.string.diag_log_cleared,
                        Toast.LENGTH_SHORT).show();
            });
        }, "diag-clear").start();
    }

    private void updateDiagStatus(Context c) {
        if (diagLogStatus == null) return;
        boolean enabled = com.ex2tools.iv.diag.SystemLogRecorder.isEnabled(c);
        diagLogStatus.setText(enabled ? R.string.diag_log_status_on : R.string.diag_log_status_off);
        if (diagLogSwitch != null) {
            diagBinding = true;
            diagLogSwitch.setChecked(enabled);
            diagBinding = false;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (isAdded() && getView() != null) updateDiagStatus(requireContext());
    }

    private void startExport() {
        if (!isAdded()) return;
        if (backupBusy) {
            Toast.makeText(requireContext(), R.string.settings_import_busy,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String name = "ex2tools-settings-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date())
                + ".json";
        // Без DocumentsUI (SAF), поэтому используем проверенный файловый диалог.
        ApkPickerDialog.showBackupSave(requireContext(), name, this::doExport);
    }

    private void confirmSelfUninstall() {
        if (!isAdded()) return;
        Context c = requireContext();
        Dialog dialog = new Dialog(c, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_uninstall);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setCancelable(false);
        final TextView status = dialog.findViewById(R.id.uninstallStatus);
        final ProgressBar progress = dialog.findViewById(R.id.uninstallProgress);
        final TextView error = dialog.findViewById(R.id.uninstallError);
        final View close = dialog.findViewById(R.id.uninstallClose);
        close.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.6f);
            window.setGravity(Gravity.CENTER);
            window.setLayout((int) (c.getResources().getDisplayMetrics().widthPixels * 0.6f),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String failure = SelfUninstall.run(app, text ->
                    main.post(() -> {
                        if (dialog.isShowing()) status.setText(text);
                    }));
            main.post(() -> {
                if (failure == null) {
                    if (dialog.isShowing()) status.setText(R.string.settings_uninstall_done);
                    return;
                }
                if (!dialog.isShowing()) return;
                progress.setVisibility(View.GONE);
                error.setText(failure);
                error.setVisibility(View.VISIBLE);
                close.setVisibility(View.VISIBLE);
            });
        }, "self-uninstall").start();
    }

    private void doExport(final File file) {
        if (!isAdded() || backupBusy) return;
        final Context app = requireContext().getApplicationContext();
        backupBusy = true;
        new Thread(() -> {
            boolean ok = false;
            int chars = 0;
            try {
                String json = SettingsBackup.exportJson(app);
                SettingsBackup.writeFile(file, json);
                chars = json.length();
                ok = true;
                LogStore.add(app, "settings exported (" + chars + " chars) to "
                        + file.getAbsolutePath());
            } catch (Throwable t) {
                LogStore.add(app, "settings export failed: " + t);
            }
            final boolean result = ok;
            new Handler(Looper.getMainLooper()).post(() -> {
                backupBusy = false;
                if (!isAdded()) return;
                Toast.makeText(requireContext(),
                        result ? getString(R.string.settings_export_saved_to,
                                file.getAbsolutePath())
                                : getString(R.string.settings_export_failed),
                        Toast.LENGTH_LONG).show();
            });
        }, "settings-export").start();
    }

    private void confirmImport(final File file) {
        if (!isAdded() || backupBusy) return;
        FlymeDialog.showConfirm(requireContext(),
                getString(R.string.settings_import_confirm_title),
                getString(R.string.settings_import_confirm_message)
                        + "\n\n" + file.getName(),
                getString(R.string.yes), getString(R.string.cancel),
                () -> doImport(file));
    }

    private void doImport(final File file) {
        if (!isAdded() || backupBusy) return;
        final Context app = requireContext().getApplicationContext();
        backupBusy = true;
        new Thread(() -> {
            boolean ok = false;
            try {
                String raw = SettingsBackup.readFile(file);
                SettingsBackup.importJson(app, raw);
                LogStore.add(app, "settings imported (" + raw.length() + " chars) from "
                        + file.getAbsolutePath());
                ok = true;
            } catch (Throwable t) {
                LogStore.add(app, "settings import failed: " + t);
            }
            final boolean result = ok;
            new Handler(Looper.getMainLooper()).post(() -> {
                backupBusy = false;
                if (!isAdded()) return;
                Context c = requireContext();
                Toast.makeText(c,
                        result ? R.string.settings_import_done
                                : R.string.settings_import_failed,
                        Toast.LENGTH_LONG).show();
                if (!result) return;
                MainActivity act = requireActivity() instanceof MainActivity
                        ? (MainActivity) requireActivity() : null;
                if (act != null) act.syncServices();
                applyImportedSystemSettings(c.getApplicationContext());
                int mode = Prefs.themeMode(c);
                AppCompatDelegate.setDefaultNightMode(mode == 1
                        ? AppCompatDelegate.MODE_NIGHT_NO
                        : mode == 2 ? AppCompatDelegate.MODE_NIGHT_YES
                        : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                if (act != null) act.recreate();
            });
        }, "settings-import").start();
    }

    private static void applyImportedSystemSettings(final Context app) {
        try {
            MicToastSuppressor.apply(app);
        } catch (Throwable t) {
            LogStore.add(app, "settings import mic toast: " + t);
        }
        try {
            if (Prefs.navFix(app)) NavFixService.start(app);
            else NavFixService.stop(app);
        } catch (Throwable t) {
            LogStore.add(app, "settings import navfix: " + t);
        }
        new Thread(() -> {
            try {
                Ttl65.apply(app, Prefs.ttl65(app));
            } catch (Throwable t) {
                LogStore.add(app, "settings import ttl65: " + t);
            }
        }, "settings-import-system").start();
    }

    private void rebootHeadUnit() {
        if (!isAdded()) return;
        final Context app = requireContext().getApplicationContext();
        LogStore.add(app, "reboot requested from system");
        Toast.makeText(app, R.string.settings_reboot_started, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                Thread.sleep(350L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    pm.reboot(null);
                    return;
                }
            } catch (Throwable t) {
                LogStore.add(app, "PowerManager.reboot failed: " + t);
            }
            try {
                Process p = new ProcessBuilder("sh", "-c", "reboot").start();
                p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Throwable t) {
                LogStore.add(app, "shell reboot failed: " + t);
                new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(app, R.string.settings_reboot_failed,
                                Toast.LENGTH_LONG).show());
            }
        }, "head-unit-reboot").start();
    }
}
