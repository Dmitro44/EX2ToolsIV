package com.ex2tools.iv.ui;

import android.Manifest;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.climate.ClimateLog;
import com.ex2tools.iv.climate.Thermostat;
import com.ex2tools.iv.sensor.CabinSensor;
import com.ex2tools.iv.sensor.MiBeacon;
import com.ex2tools.iv.service.CabinClimateService;
import com.ex2tools.iv.widgets.OverlayWidgetService;
import com.ex2tools.iv.widgets.WidgetsCommon;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/** Экран климат-контроля: цель, датчик, ключ, оверлей. */
public final class ClimateFragment extends Fragment implements SearchNavigable {
    private static final String STATE_TAB = "climate.tab";
    private int selectedTab = R.id.climateTemperatureTab;

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, selectedTab);
    }

    @Override
    public void openSearchTarget(String target) {
        FlymeSegmentedGroup tabs = requireView().findViewById(R.id.climateTabs);
        tabs.check("sensor".equals(target) ? R.id.climateSensorTab
                : "flex".equals(target) ? R.id.climateFlexTab : R.id.climateTemperatureTab);
    }

    private void displayTab(View root, int tab) {
        selectedTab = tab;
        root.findViewById(R.id.climateTemperaturePanel).setVisibility(
                tab == R.id.climateTemperatureTab ? View.VISIBLE : View.GONE);
        thermostatRows.setVisibility(tab == R.id.climateFlexTab ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.climateSensorPanel).setVisibility(
                tab == R.id.climateSensorTab ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.climateScroll).scrollTo(0, 0);
    }


    private static final int REQ_LOCATION = 41;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView status;
    private TextView sensorStatus;
    private TextView targetValue;
    private FlymeSwitchRow enabledSwitch;
    private FlymeSwitchRow overlaySwitch;

    private FlymeSegmentedGroup climateModeGroup;
    private LinearLayout thermostatRows;
    private final List<TextView> flexSettingRows = new ArrayList<>();
    private TextView rowTolerance;
    private TextView rowBoost;
    private TextView rowDialOff;
    private TextView rowDialMax;
    private TextView rowHoldAction;
    private TextView rowVent;
    private TextView rowVentHold;
    private TextView rowNoCooling;
    private TextView rowFan;
    private TextView rowAc;
    private TextView rowRecirc;
    private TextView rowHumAc;
    private TextView rowHumRec;
    private TextView rowFresh;
    private TextView rowBoostFan;
    private Dialog scanDialog;
    private boolean scanBusy;
    private boolean pendingOpenScan;
    private Runnable scanRefresh;

    private boolean binding;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!isAdded()) return;
            updateUi();
            handler.postDelayed(this, 1000L);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_climate, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        Context c = requireContext();
        status = view.findViewById(R.id.climateStatus);
        sensorStatus = view.findViewById(R.id.climateSensorStatus);
        targetValue = view.findViewById(R.id.climateTargetValue);
        enabledSwitch = view.findViewById(R.id.climateEnabled);
        overlaySwitch = view.findViewById(R.id.climateOverlay);

        view.findViewById(R.id.climateTargetMinus).setOnClickListener(v -> {
            WidgetsCommon.stepClimateTarget(requireContext(), -1f);
            updateUi();
        });
        view.findViewById(R.id.climateTargetPlus).setOnClickListener(v -> {
            WidgetsCommon.stepClimateTarget(requireContext(), 1f);
            updateUi();
        });
        view.findViewById(R.id.climateFindSensor).setOnClickListener(v -> openScanDialog());
        view.findViewById(R.id.climateKey).setOnClickListener(v -> openKeyDialog());
        view.findViewById(R.id.climateLogExport).setOnClickListener(v -> exportLog());
        view.findViewById(R.id.climateLogClear).setOnClickListener(v -> {
            ClimateLog.clear(requireContext());
            Toast.makeText(requireContext(), R.string.climate_log_cleared,
                    Toast.LENGTH_SHORT).show();
        });

        enabledSwitch.setChecked(Prefs.climateEnabled(c));
        enabledSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            setEnabled(checked);
        });

        overlaySwitch.setChecked(Prefs.overlayEnabled(c, WidgetsCommon.SIZE_CLIMATE));
        overlaySwitch.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            setOverlay(checked);
        });

        climateModeGroup = view.findViewById(R.id.climateModeGroup);
        thermostatRows = view.findViewById(R.id.climateThermostatRows);
        binding = true;
        climateModeGroup.check(Prefs.climateMode(c) == 1
                ? R.id.climateModeFlex : R.id.climateModeAuto);
        binding = false;
        climateModeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            Prefs.setClimateMode(requireContext(), checkedId == R.id.climateModeFlex ? 1 : 0);
            updateUi();
            Thermostat.onSettingsChanged(requireContext());
        });
        buildThermostatRows(c);

        FlymeSegmentedGroup tabs = view.findViewById(R.id.climateTabs);
        if (savedInstanceState != null) selectedTab = savedInstanceState.getInt(STATE_TAB, selectedTab);
        tabs.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) displayTab(view, id);
        });
        tabs.check(selectedTab);

        updateUi();
    }

    private void buildThermostatRows(final Context c) {
        rowTolerance = addThermostatRow(c, 0);
        rowTolerance.setOnClickListener(v -> {
            final float[] vals = {0.3f, 0.5f, 1.0f};
            pickThermostatItem("Точность поддержания", new String[]{"±0.3 °C", "±0.5 °C", "±1.0 °C"},
                    closestIndex(vals, Prefs.climateTolerance(c)),
                    which -> Prefs.setClimateTolerance(c, vals[which]));
        });
        rowBoost = addThermostatRow(c, 8);
        rowBoost.setOnClickListener(v -> {
            final float[] vals = {2.0f, 3.0f, 4.0f, 5.0f};
            pickThermostatItem("Порог быстрого режима",
                    new String[]{"2.0 °C", "3.0 °C", "4.0 °C", "5.0 °C"},
                    closestIndex(vals, Prefs.climateBoostDelta(c)),
                    which -> Prefs.setClimateBoostDelta(c, vals[which]));
        });
        rowDialOff = addThermostatRow(c, 8);
        rowDialOff.setOnClickListener(v -> {
            // Штатный климат не опускает уставку ниже 17 °C — «выкл» печки
            // тоже не может быть 16 (иначе 16 в VHAL превращается в 17 и
            // ломается сравнение climate_applied).
            final int[] vals = new int[11];
            String[] labels = new String[11];
            for (int i = 0; i < 11; i++) {
                vals[i] = 17 + i;
                labels[i] = String.valueOf(vals[i]);
            }
            pickThermostatItem("Печка «выкл» (холодный обдув)", labels,
                    Math.max(0, Math.min(10, Prefs.climateDialOff(c) - 17)),
                    which -> Prefs.setClimateDialOff(c, vals[which]));
        });
        rowDialMax = addThermostatRow(c, 8);
        rowDialMax.setOnClickListener(v -> {
            final int[] vals = new int[7];
            String[] labels = new String[7];
            for (int i = 0; i < 7; i++) {
                vals[i] = 26 + i;
                labels[i] = String.valueOf(vals[i]);
            }
            pickThermostatItem("Печка «максимум»", labels,
                    Math.max(0, Math.min(6, Prefs.climateDialMax(c) - 26)),
                    which -> Prefs.setClimateDialMax(c, vals[which]));
        });
        rowHoldAction = addThermostatRow(c, 8);
        rowHoldAction.setOnClickListener(v -> pickThermostatItem("При достижении цели",
                new String[]{
                        getString(R.string.climate_hold_hold),
                        getString(R.string.climate_hold_minus1),
                        getString(R.string.climate_hold_minus2),
                        getString(R.string.climate_hold_off)},
                Prefs.climateHoldAction(c), which -> Prefs.setClimateHoldAction(c, which)));

        final int[] ventVals = {0, 1, 2, 3, 4, 6, 7, 8};
        final String[] ventLabels = {
                getString(R.string.climate_value_auto),
                getString(R.string.climate_vent_face),
                getString(R.string.climate_vent_floor),
                getString(R.string.climate_vent_face_floor),
                getString(R.string.climate_vent_windshield),
                getString(R.string.climate_vent_floor_windshield),
                getString(R.string.climate_vent_cycle),
                getString(R.string.climate_vent_manual)};
        rowVent = addThermostatRow(c, 8);
        flexSettingRows.add(rowVent);
        rowVent.setOnClickListener(v -> pickThermostatItem("Обдув при быстром нагреве",
                ventLabels, indexOfInt(ventVals, Prefs.climateFlexVent(c)),
                which -> Prefs.setClimateFlexVent(c, ventVals[which])));
        rowVentHold = addThermostatRow(c, 8);
        flexSettingRows.add(rowVentHold);
        rowVentHold.setOnClickListener(v -> pickThermostatItem("Обдув при поддержании",
                ventLabels, indexOfInt(ventVals, Prefs.climateFlexVentHold(c)),
                which -> Prefs.setClimateFlexVentHold(c, ventVals[which])));
        rowFan = addThermostatRow(c, 8);
        flexSettingRows.add(rowFan);
        rowFan.setOnClickListener(v -> {
            final int[] vals = {0, 1, 2, 3, 4, 5, 6, 7};
            String[] labels = {"Авто", "1", "2", "3", "4", "5", "6", "7"};
            pickThermostatItem("Вентилятор в режиме «Гибкий»", labels,
                    Math.max(0, Math.min(7, Prefs.climateFlexFan(c))),
                    which -> Prefs.setClimateFlexFan(c, vals[which]));
        });
        rowBoostFan = addThermostatRow(c, 8);
        flexSettingRows.add(rowBoostFan);
        rowBoostFan.setOnClickListener(v -> {
            final int[] vals = {4, 5, 6, 7};
            String[] labels = {"4", "5", "6", "7"};
            pickThermostatItem("Вентилятор быстрого режима", labels,
                    Math.max(0, Math.min(3, Prefs.climateBoostFan(c) - 4)),
                    which -> Prefs.setClimateBoostFan(c, vals[which]));
        });
        rowNoCooling = addThermostatRow(c, 8);
        flexSettingRows.add(rowNoCooling);
        rowNoCooling.setOnClickListener(v -> pickThermostatItem("Охлаждение салона",
                new String[]{
                        getString(R.string.climate_value_cooling_yes),
                        getString(R.string.climate_value_cooling_no)},
                Prefs.climateNoCooling(c) ? 1 : 0,
                which -> Prefs.setClimateNoCooling(c, which == 1)));
        rowAc = addThermostatRow(c, 8);
        flexSettingRows.add(rowAc);
        rowAc.setOnClickListener(v -> {
            String[] labels = {
                    getString(R.string.climate_value_auto),
                    getString(R.string.climate_value_on),
                    getString(R.string.climate_value_off)};
            pickThermostatItem("AC", labels, Prefs.climateAcMode(c),
                    which -> Prefs.setClimateAcMode(c, which));
        });
        rowRecirc = addThermostatRow(c, 8);
        flexSettingRows.add(rowRecirc);
        rowRecirc.setOnClickListener(v -> {
            String[] labels = {
                    getString(R.string.climate_value_auto),
                    getString(R.string.climate_value_on),
                    getString(R.string.climate_recirc_full_off)};
            pickThermostatItem("Рециркуляция", labels, Prefs.climateRecircMode(c),
                    which -> Prefs.setClimateRecircMode(c, which));
        });
        rowHumAc = addThermostatRow(c, 8);
        flexSettingRows.add(rowHumAc);
        rowHumAc.setOnClickListener(v -> {
            final int[] vals = {45, 50, 55, 60, 65, 70, 75, 80};
            String[] labels = new String[vals.length];
            for (int i = 0; i < vals.length; i++) labels[i] = vals[i] + " %";
            pickThermostatItem("Влажность для AC", labels,
                    nearestIntIndex(vals, Prefs.climateHumidityAc(c)),
                    which -> Prefs.setClimateHumidityAc(c, vals[which]));
        });
        rowHumRec = addThermostatRow(c, 8);
        flexSettingRows.add(rowHumRec);
        rowHumRec.setOnClickListener(v -> {
            final int[] vals = {40, 45, 50, 55, 60, 65, 70};
            String[] labels = new String[vals.length];
            for (int i = 0; i < vals.length; i++) labels[i] = vals[i] + " %";
            pickThermostatItem("Влажность для рециркуляции", labels,
                    nearestIntIndex(vals, Prefs.climateHumidityRecirc(c)),
                    which -> Prefs.setClimateHumidityRecirc(c, vals[which]));
        });
        rowFresh = addThermostatRow(c, 8);
        flexSettingRows.add(rowFresh);
        rowFresh.setOnClickListener(v -> {
            final int[] vals = {0, 5, 10, 15, 20};
            String[] labels = {
                    getString(R.string.climate_fresh_off),
                    getString(R.string.climate_fresh_min, 5),
                    getString(R.string.climate_fresh_min, 10),
                    getString(R.string.climate_fresh_min, 15),
                    getString(R.string.climate_fresh_min, 20)};
            pickThermostatItem("Проветривание при рециркуляции", labels,
                    indexOfInt(vals, Prefs.climateFreshMin(c)),
                    which -> Prefs.setClimateFreshMin(c, vals[which]));
        });
    }

    private TextView addThermostatRow(Context c, int topMargin) {
        TextView tv = new TextView(c);
        tv.setTextColor(c.getColor(R.color.flyme_label_level1));
        tv.setTextSize(22f);
        tv.setBackgroundResource(R.drawable.flyme_button_background);
        tv.setPadding(dp(20), 0, dp(20), 0);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(80));
        lp.topMargin = dp(topMargin);
        thermostatRows.addView(tv, lp);
        return tv;
    }

    private void pickThermostatItem(String title, String[] items, int checked, IntConsumer onPick) {
        if (!isAdded()) return;
        new FlymeDialogBuilder(requireContext())
                .setTitle(title)
                .setItems(items, (dialog, which) -> {
                    if (which >= 0 && which < items.length) onPick.accept(which);
                    updateUi();
                    Thermostat.onSettingsChanged(requireContext());
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static int closestIndex(float[] vals, float value) {
        int best = 0;
        float diff = Float.MAX_VALUE;
        for (int i = 0; i < vals.length; i++) {
            float d = Math.abs(vals[i] - value);
            if (d < diff) {
                diff = d;
                best = i;
            }
        }
        return best;
    }

    private static int indexOfInt(int[] vals, int value) {
        for (int i = 0; i < vals.length; i++) {
            if (vals[i] == value) return i;
        }
        return 0;
    }

    private static int nearestIntIndex(int[] vals, int value) {
        int best = 0;
        int diff = Integer.MAX_VALUE;
        for (int i = 0; i < vals.length; i++) {
            int d = Math.abs(vals[i] - value);
            if (d < diff) {
                diff = d;
                best = i;
            }
        }
        return best;
    }

    private void updateThermostatUi(Context c) {
        if (thermostatRows == null) return;
        boolean flex = Prefs.climateMode(c) == 1;
        if (rowTolerance == null) return;
        rowTolerance.setText(getString(R.string.climate_row_tolerance,
                String.format(Locale.US, "%.1f", Prefs.climateTolerance(c))));
        rowBoost.setText(getString(R.string.climate_row_boost,
                String.format(Locale.US, "%.1f", Prefs.climateBoostDelta(c))));
        rowDialOff.setText(getString(R.string.climate_row_dial_off, Prefs.climateDialOff(c)));
        rowDialMax.setText(getString(R.string.climate_row_dial_max, Prefs.climateDialMax(c)));
        int holdAction = Prefs.climateHoldAction(c);
        String holdLabel;
        switch (holdAction) {
            case 1: holdLabel = getString(R.string.climate_hold_minus1); break;
            case 2: holdLabel = getString(R.string.climate_hold_minus2); break;
            case 3: holdLabel = getString(R.string.climate_hold_off); break;
            default: holdLabel = getString(R.string.climate_hold_hold); break;
        }
        rowHoldAction.setText(getString(R.string.climate_row_hold_action, holdLabel));

        String[] ventLabels = {
                getString(R.string.climate_value_auto),
                getString(R.string.climate_vent_face),
                getString(R.string.climate_vent_floor),
                getString(R.string.climate_vent_face_floor),
                getString(R.string.climate_vent_windshield),
                getString(R.string.climate_vent_floor_windshield),
                getString(R.string.climate_vent_cycle),
                getString(R.string.climate_vent_manual)};
        int flowVent = Prefs.climateFlexVent(c);
        rowVent.setText(getString(R.string.climate_row_vent_boost, ventLabels[indexOfInt(
                new int[]{0, 1, 2, 3, 4, 6, 7, 8}, flowVent)]));
        int holdVent = Prefs.climateFlexVentHold(c);
        rowVentHold.setText(getString(R.string.climate_row_vent_hold, ventLabels[indexOfInt(
                new int[]{0, 1, 2, 3, 4, 6, 7, 8}, holdVent)]));
        rowNoCooling.setText(getString(R.string.climate_row_no_cooling,
                getString(Prefs.climateNoCooling(c)
                        ? R.string.climate_value_cooling_no
                        : R.string.climate_value_cooling_yes)));
        int fan = Prefs.climateFlexFan(c);
        rowFan.setText(getString(R.string.climate_row_fan, fan == 0
                ? getString(R.string.climate_value_auto) : String.valueOf(fan)));
        rowBoostFan.setText(getString(R.string.climate_row_boost_fan, Prefs.climateBoostFan(c)));
        int ac = Prefs.climateAcMode(c);
        rowAc.setText(getString(R.string.climate_row_ac, ac == 0
                ? getString(R.string.climate_value_auto) : ac == 1
                ? getString(R.string.climate_value_on) : getString(R.string.climate_value_off)));
        int recirc = Prefs.climateRecircMode(c);
        rowRecirc.setText(getString(R.string.climate_row_recirc, recirc == 0
                ? getString(R.string.climate_value_auto) : recirc == 1
                ? getString(R.string.climate_value_on) : getString(R.string.climate_recirc_full_off)));
        rowHumAc.setText(getString(R.string.climate_row_hum_ac, Prefs.climateHumidityAc(c)));
        rowHumRec.setText(getString(R.string.climate_row_hum_recirc, Prefs.climateHumidityRecirc(c)));
        int fresh = Prefs.climateFreshMin(c);
        rowFresh.setText(getString(R.string.climate_row_fresh, fresh <= 0
                ? getString(R.string.climate_fresh_off)
                : getString(R.string.climate_fresh_min, fresh)));
        for (TextView row : flexSettingRows) {
            row.setVisibility(flex ? View.VISIBLE : View.GONE);
        }
        if (climateModeGroup != null) {
            binding = true;
            climateModeGroup.check(flex ? R.id.climateModeFlex : R.id.climateModeAuto);
            binding = false;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        CabinClimateService.sync(requireContext());
        if (CabinSensor.hasLocationPermission(requireContext())
                && (Prefs.climateEnabled(requireContext())
                || !Prefs.sensorMac(requireContext()).isEmpty())) {
            CabinSensor.get(requireContext()).start();
        }
        updateUi();
        handler.post(tick);
    }

    @Override
    public void onPause() {
        super.onPause();
        handler.removeCallbacksAndMessages(null);
        // Сенсор не останавливаем: он нужен для показа температуры салона
        // в виджете и во вкладке, даже когда автоклимат выключен.
        if (scanDialog != null && scanDialog.isShowing()) {
            scanDialog.dismiss();
        }
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacksAndMessages(null);
        if (scanRefresh != null) {
            handler.removeCallbacks(scanRefresh);
            scanRefresh = null;
        }
        super.onDestroyView();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_LOCATION) return;
        if (grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            CabinSensor.get(requireContext()).start();
            if (pendingOpenScan || Prefs.sensorMac(requireContext()).isEmpty()) {
                openScanDialog();
            }
        } else {
            Toast.makeText(requireContext(), R.string.climate_permission, Toast.LENGTH_LONG).show();
        }
    }

    private void setEnabled(boolean enabled) {
        Context c = requireContext();
        // Тумблер включает/выключает только автоматический термостат.
        // Вкладка остаётся, датчик и виджет продолжают работать и в ручном режиме.
        Prefs.setClimateEnabled(c, enabled);
        if (enabled) {
            Thermostat.applyTargetNow(c);
        } else {
            Thermostat.restore(c);
        }
        CabinClimateService.sync(c);
        if (enabled) {
            if (!CabinSensor.hasLocationPermission(c)) {
                pendingOpenScan = false;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION},
                        REQ_LOCATION);
            } else if (!Prefs.sensorMac(c).isEmpty()) {
                CabinSensor.get(c).start();
            }
        }
        updateUi();
    }

    private void setOverlay(boolean enabled) {
        Context c = requireContext();
        if (enabled && !Settings.canDrawOverlays(c)) {
            binding = true;
            overlaySwitch.setChecked(false);
            binding = false;
            Toast.makeText(c, R.string.overlay_permission_needed, Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + c.getPackageName())));
            } catch (Throwable t) {
                LogStore.add(c, "overlay settings failed: " + t);
            }
            return;
        }
        Prefs.setOverlayEnabled(c, WidgetsCommon.SIZE_CLIMATE, enabled);
        OverlayWidgetService.sync(c);
        LogStore.add(c, "climate overlay: " + (enabled ? "on" : "off"));
    }

    private void updateUi() {
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        enabledSwitch.setChecked(Prefs.climateEnabled(c));
        overlaySwitch.setChecked(Prefs.overlayEnabled(c, WidgetsCommon.SIZE_CLIMATE));
        binding = false;

        status.setText(Thermostat.status(c));
        targetValue.setText(String.format(Locale.US, "%.0f°", Prefs.climateTarget(c)));
        updateThermostatUi(c);

        String mac = Prefs.sensorMac(c);
        if (mac.isEmpty()) {
            sensorStatus.setText(getString(R.string.climate_sensor_not_set)
                    + "\n" + CabinSensor.get(c).status());
            return;
        }
        StringBuilder sb = new StringBuilder(mac);
        sb.append(Prefs.sensorKey(c).isEmpty() ? " · ключ не задан" : " · ключ задан");
        float temp = Prefs.sensorTemp(c);
        int humidity = Prefs.sensorHumidity(c);
        int battery = Prefs.sensorBattery(c);
        long at = Prefs.sensorAt(c);
        if (!Float.isNaN(temp) && at > 0) {
            sb.append('\n');
            if (humidity >= 0 && battery >= 0) {
                sb.append(String.format(Locale.US,
                        getString(R.string.climate_sensor_status), temp, humidity, battery));
            } else {
                sb.append(String.format(Locale.US,
                        getString(R.string.climate_sensor_status_short), temp,
                        Math.max(0, humidity)));
            }
            long age = Math.max(0, (System.currentTimeMillis() - at) / 1000L);
            sb.append('\n').append(String.format(Locale.US,
                    getString(R.string.climate_sensor_age), age));
        } else {
            sb.append('\n').append(getString(R.string.climate_sensor_waiting));
        }
        sb.append('\n').append(CabinSensor.get(c).status());
        sensorStatus.setText(sb.toString());
    }

    private void exportLog() {
        Context c = requireContext();
        if (ClimateLog.size(c) == 0) {
            Toast.makeText(c, R.string.climate_log_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            String path = ClimateLog.export(c);
            String appPath = ClimateLog.file(c).getAbsolutePath();
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded()) return;
                String text = path != null
                        ? getString(R.string.climate_log_export_ok, path)
                        : getString(R.string.climate_log_failed, appPath);
                Toast.makeText(requireContext(), text, Toast.LENGTH_LONG).show();
            });
        }, "climate-log-export").start();
    }

    private void openScanDialog() {
        final Context c = requireContext();
        if (!CabinSensor.hasLocationPermission(c)) {
            pendingOpenScan = true;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION},
                    REQ_LOCATION);
            return;
        }
        pendingOpenScan = false;
        final CabinSensor sensor = CabinSensor.get(c);
        sensor.startUiScan();
        sensor.clearSeen();

        // Оформляем окно сканирования через FlymeDialogBuilder (тот же вид, что и
        // остальные диалоги приложения: flyme-заголовок, кнопка «Отмена», список).
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView hint = new TextView(c);
        hint.setTextSize(15f);
        hint.setTextColor(c.getColor(R.color.flyme_label_level2));
        hint.setText(R.string.climate_scan_hint);
        box.addView(hint);
        final ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300));
        scrollLp.topMargin = dp(8);
        box.addView(scroll, scrollLp);

        final Dialog dialog = new FlymeDialogBuilder(c)
                .setTitle(R.string.climate_scan_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .show();
        scanDialog = dialog;

        scanRefresh = new Runnable() {
            @Override
            public void run() {
                if (!isAdded()) return;
                if (dialog.isShowing()) {
                    populateScanList(list, hint, dialog);
                    handler.postDelayed(this, 1500L);
                }
            }
        };
        dialog.setOnDismissListener(d -> {
            scanDialog = null;
            if (scanRefresh != null) {
                handler.removeCallbacks(scanRefresh);
                scanRefresh = null;
            }
            if (isAdded()) {
                Context ctx = requireContext();
                CabinSensor.get(ctx).stopUiScan();
                // Фоновый скан не останавливаем — датчик нужен для виджета
                // и ручного режима даже при выключенном автоклимате.
            }
        });
        handler.post(scanRefresh);
    }

    private void populateScanList(LinearLayout list, TextView hint, Dialog dialog) {
        if (!isAdded()) return;
        Context c = requireContext();
        List<CabinSensor.Seen> seen = CabinSensor.get(c).seenSnapshot();
        seen.sort((a, b) -> Integer.compare(b.rssi, a.rssi));
        list.removeAllViews();
        if (seen.isEmpty()) {
            hint.setText(R.string.climate_scan_hint);
            return;
        }
        hint.setText(getString(R.string.climate_scan_found, seen.size()));
        LayoutInflater inflater = LayoutInflater.from(c);
        for (final CabinSensor.Seen item : seen) {
            View row = inflater.inflate(R.layout.dialog_flyme_list_item, list, false);
            View radio = row.findViewById(R.id.flymeItemRadio);
            if (radio != null) radio.setVisibility(View.GONE);
            View check = row.findViewById(R.id.flymeItemCheck);
            if (check != null) check.setVisibility(View.GONE);
            TextView text = row.findViewById(R.id.flymeItemText);
            if (text != null) {
                StringBuilder sb = new StringBuilder(item.address);
                if (item.format != null && !item.format.isEmpty()) {
                    sb.append(" · ").append(item.format);
                }
                if (item.name != null && !item.name.isEmpty()) {
                    sb.append(" · ").append(item.name);
                }
                sb.append(" · ").append(item.rssi).append(" dBm");
                if (item.decoded && !Float.isNaN(item.tempC)) {
                    sb.append(String.format(Locale.US, " · %.1f°", item.tempC));
                }
                text.setText(sb.toString());
            }
            row.setOnClickListener(v -> {
                Prefs.setSensorMac(c, item.address);
                if ("BTHome v2".equals(item.format)) Prefs.setSensorKey(c, "");
                Prefs.setClimateTrim(c, 0f);
                CabinSensor sensor = CabinSensor.get(c);
                sensor.stopUiScan();
                sensor.restart();
                Toast.makeText(c, item.address, Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                updateUi();
            });
            list.addView(row);
        }
    }

    private void openKeyDialog() {
        openKeyDialog(Prefs.sensorMac(requireContext()), Prefs.sensorKey(requireContext()));
    }

    private void openKeyDialog(String initialMac, String initialKey) {
        final Context c = requireContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(4), 0, dp(4), 0);
        final EditText macView = flymeInput(c, R.string.climate_mac_hint,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        final EditText keyView = flymeInput(c, R.string.climate_key_hint,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        macView.setText(initialMac == null ? "" : initialMac);
        keyView.setText(initialKey == null ? "" : initialKey);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(80));
        box.addView(macView, mp);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(80));
        kp.topMargin = dp(12);
        box.addView(keyView, kp);
        new FlymeDialogBuilder(c)
                .setTitle(R.string.climate_key_title)
                .setMessage(R.string.climate_note)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.climate_save, (dialog, which) -> {
                    String mac = macView.getText().toString().trim();
                    String key = keyView.getText().toString().trim();
                    if (!mac.isEmpty() && !MiBeacon.isValidMac(mac)) {
                        Toast.makeText(c, R.string.climate_bad_mac, Toast.LENGTH_SHORT).show();
                        openKeyDialog(mac, key);
                        return;
                    }
                    if (!key.isEmpty() && !MiBeacon.isValidKey(key)) {
                        Toast.makeText(c, R.string.climate_bad_key, Toast.LENGTH_SHORT).show();
                        openKeyDialog(mac, key);
                        return;
                    }
                    Prefs.setSensorMac(c, mac);
                    Prefs.setSensorKey(c, key);
                    Prefs.setClimateTrim(c, 0f);
                    CabinSensor.get(c).restart();
                    updateUi();
                })
                .show();
    }

    private EditText flymeInput(Context c, int hintRes, int inputType) {
        EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setInputType(inputType);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint(hintRes);
        input.setTextColor(c.getColor(R.color.flyme_label_level1));
        input.setHintTextColor(c.getColor(R.color.flyme_label_level2));
        input.setTextSize(20f);
        input.setBackgroundResource(R.drawable.flyme_button_background);
        input.setPadding(dp(20), 0, dp(20), 0);
        return input;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
