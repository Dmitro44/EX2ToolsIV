package com.ex2tools.iv.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.drive.DriveController;
import com.ex2tools.iv.service.DriveRegenWatchService;

/** Автомобиль → Движение: режим езды, рекуперация, авто-применение. */
public final class CarDriveFragment extends Fragment {

    private FlymeSegmentedGroup driveGroup;
    private FlymeSegmentedGroup regenGroup;
    private FlymeSwitchRow autoApply;
    private TextView applyResult;
    private boolean binding;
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
        return inflater.inflate(R.layout.fragment_car_drive, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();
        driveGroup = view.findViewById(R.id.driveGroup);
        if (getActivity() instanceof MainActivity activity) activity.bindDriveIcons(driveGroup);
        regenGroup = view.findViewById(R.id.regenGroup);
        autoApply = view.findViewById(R.id.autoApply);
        applyResult = view.findViewById(R.id.applyResult);

        binding = true;
        driveGroup.check(driveButton(Prefs.drive(c)));
        regenGroup.check(regenButton(Prefs.regen(c)));
        autoApply.setChecked(Prefs.autoApply(c));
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
        autoApply.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setAutoApply(c, checked);
            DriveRegenWatchService.sync(c);
            if (checked) Toast.makeText(c, R.string.auto_apply_on, Toast.LENGTH_SHORT).show();
        });
        updateFromPrefs();
    }

    private void updateFromPrefs() {
        if (!isAdded() || driveGroup == null) return;
        Context c = requireContext();
        binding = true;
        driveGroup.check(driveButton(Prefs.drive(c)));
        regenGroup.check(regenButton(Prefs.regen(c)));
        autoApply.setChecked(Prefs.autoApply(c));
        binding = false;
        String result = Prefs.lastResult(c);
        String applied = Prefs.lastApplied(c);
        if (result.isEmpty()) applyResult.setText(R.string.regen_apply_hint);
        else applyResult.setText(result + (applied.isEmpty() ? "" : "\n" + applied));
    }

    private void applyFromSelection() {
        if (!isAdded()) return;
        final Context app = requireContext().getApplicationContext();
        applyResult.setText(R.string.applying);
        if (requireActivity() instanceof MainActivity) {
            ((MainActivity) requireActivity()).restartDriveApply(true);
        }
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
}
