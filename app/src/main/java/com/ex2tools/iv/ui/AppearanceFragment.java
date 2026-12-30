package com.ex2tools.iv.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.tasks.TaskManagerButtonService;
import com.ex2tools.iv.widgets.StockLauncherCards;

/** Интерфейс → Оформление и меню: тема, плавающие кнопки, вкладки меню, карточки Flyme Auto. */
public final class AppearanceFragment extends Fragment {

    private FlymeSegmentedGroup themeGroup;
    private FlymeSwitchRow switchFastWidgetResponse;
    private FlymeSwitchRow switchScreenshotButton;
    private FlymeSwitchRow switchTaskButton;
    private FlymeSwitchRow switchClimate;
    private FlymeSwitchRow switchScenarios;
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
        return inflater.inflate(R.layout.fragment_appearance, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();
        themeGroup = view.findViewById(R.id.themeGroup);
        switchFastWidgetResponse = view.findViewById(R.id.switchFastWidgetResponse);
        switchScreenshotButton = view.findViewById(R.id.switchScreenshotButton);
        switchTaskButton = view.findViewById(R.id.switchTaskButton);
        switchClimate = view.findViewById(R.id.switchClimate);
        switchScenarios = view.findViewById(R.id.switchScenarios);

        binding = true;
        themeGroup.check(themeButton(Prefs.themeMode(c)));
        binding = false;
        themeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            int mode = checkedId == R.id.themeLight ? 1 : checkedId == R.id.themeDark ? 2 : 0;
            Prefs.setThemeMode(requireContext(), mode);
            if (requireActivity() instanceof MainActivity) {
                ((MainActivity) requireActivity()).dropHiddenFragments();
            }
            AppCompatDelegate.setDefaultNightMode(mode == 1
                    ? AppCompatDelegate.MODE_NIGHT_NO
                    : mode == 2 ? AppCompatDelegate.MODE_NIGHT_YES
                    : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        });

        switchFastWidgetResponse.setChecked(Prefs.fastWidgetResponse(c));
        switchFastWidgetResponse.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setFastWidgetResponse(requireContext(), checked);
        });

        switchScreenshotButton.setChecked(Prefs.screenshotButton(c));
        switchScreenshotButton.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setScreenshotButton(requireContext(), checked);
            ScreenshotButtonService.sync(requireContext());
        });

        switchTaskButton.setChecked(Prefs.taskButton(c));
        switchTaskButton.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setTaskButton(requireContext(), checked);
            if (checked && !android.provider.Settings.canDrawOverlays(requireContext())) {
                Toast.makeText(requireContext(), R.string.overlay_permission_needed,
                        Toast.LENGTH_LONG).show();
                if (requireActivity() instanceof MainActivity) {
                    ((MainActivity) requireActivity()).openOverlaySettings();
                }
            }
            TaskManagerButtonService.sync(requireContext());
        });

        switchClimate.setChecked(Prefs.climateUiVisible(c));
        switchClimate.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Context ctx = requireContext();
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

        view.findViewById(R.id.widgetStockCardsHide)
                .setOnClickListener(v -> setStockCardsHidden(c, true));
        view.findViewById(R.id.widgetStockCardsShow)
                .setOnClickListener(v -> setStockCardsHidden(c, false));

        updateFromPrefs();
    }

    private void updateFromPrefs() {
        if (!isAdded() || themeGroup == null) return;
        Context c = requireContext();
        binding = true;
        themeGroup.check(themeButton(Prefs.themeMode(c)));
        switchFastWidgetResponse.setChecked(Prefs.fastWidgetResponse(c));
        switchScreenshotButton.setChecked(Prefs.screenshotButton(c));
        switchTaskButton.setChecked(Prefs.taskButton(c));
        switchClimate.setChecked(Prefs.climateUiVisible(c));
        switchScenarios.setChecked(Prefs.scenariosVisible(c));
        binding = false;
    }

    private int themeButton(int mode) {
        if (mode == 1) return R.id.themeLight;
        if (mode == 2) return R.id.themeDark;
        return R.id.themeSystem;
    }

    private void setStockCardsHidden(Context context, boolean hidden) {
        Toast.makeText(context, StockLauncherCards.setHidden(context, hidden), Toast.LENGTH_SHORT)
                .show();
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
