package com.ex2tools.iv.ui;

import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.Actions;
import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.ChargeStatusProbe;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.journey.JourneyMath;
import com.ex2tools.iv.journey.TripStore;
import com.ex2tools.iv.lock.LockActivity;
import com.ex2tools.iv.media.MediaSessionWatcher;
import com.ex2tools.iv.split.SplitScreenService;
import com.ex2tools.iv.widgets.WidgetsCommon;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class OverviewFragment extends Fragment {

    private static final long CHARGE_WINDOW_MS = 30 * 1000L;
    private static final long CHARGE_MIN_WINDOW_MS = 5 * 1000L;
    private static final float CHARGE_MIN_KW = 0.5f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<ChargeSample> chargeWindow = new ArrayDeque<>();
    private final BroadcastReceiver refreshReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refresh();
        }
    };

    private LinearLayout overviewCards;
    private TextView range;
    private TextView consumption;
    private TextView battery;
    private TextView batteryPercent;
    private TextView batteryKwh;
    private TextView batteryStatus;
    private TextView batteryLabel;
    private TextView temp;
    private TextView climateTarget;
    private TextView volt;
    private TextView odometer;
    private TextView cabin;
    private TextView driveValue;
    private TextView driveSub;
    private TextView lastTrip;
    private TextView lastTripSub;
    private TextView lastCharge;
    private TextView lastChargeSub;
    private TextView playing;
    private TextView playingSub;
    private BatteryLevelView batteryView;
    private LinearProgressIndicator batteryBar;
    private LinearProgressIndicator voltBar;
    private Data lastData;
    private boolean startedMediaWatcher;

    private volatile boolean loading;
    private boolean lastCharging;
    private float lastChargePowerKw;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 2000L);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_overview, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        overviewCards = view.findViewById(R.id.overviewCards);
        View settings = view.findViewById(R.id.overviewSettings);
        if (settings != null) {
            FlymePress.bind(settings);
            settings.setOnClickListener(v -> showSettingsDialog());
        }
        renderCards();
        refresh();
    }

    // ------------------------------------------------------------------ cards

    private void renderCards() {
        if (!isAdded() || overviewCards == null) return;
        Context c = requireContext();
        overviewCards.removeAllViews();

        battery = null;
        batteryPercent = null;
        batteryKwh = null;
        batteryStatus = null;
        batteryLabel = null;
        batteryView = null;
        batteryBar = null;
        range = null;
        consumption = null;
        temp = null;
        climateTarget = null;
        volt = null;
        voltBar = null;
        odometer = null;
        cabin = null;
        driveValue = null;
        driveSub = null;
        lastTrip = null;
        lastTripSub = null;
        lastCharge = null;
        lastChargeSub = null;
        playing = null;
        playingSub = null;

        List<String> order = OverviewCards.order(c);
        LinearLayout row = null;
        boolean first = true;
        for (String key : order) {
            if (OverviewCards.BATTERY.equals(key)) {
                if (!OverviewCards.isVisible(c, key)) continue;
                row = null;
                View card = LayoutInflater.from(c).inflate(
                        R.layout.overview_card_battery, overviewCards, false);
                bindBatteryCard(card);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (!first) lp.topMargin = dp(c, 24);
                overviewCards.addView(card, lp);
                first = false;
                continue;
            }
            if (!OverviewCards.isVisible(c, key)) continue;
            if (row == null) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (!first) rlp.topMargin = dp(c, 24);
                overviewCards.addView(row, rlp);
                first = false;
            }
            if (OverviewCards.ACTIONS.equals(key)) {
                View tile = LayoutInflater.from(c).inflate(
                        R.layout.overview_card_actions, overviewCards, false);
                bindActions(c, tile);
                addTile(row, tile, c);
            } else {
                View tile = LayoutInflater.from(c).inflate(
                        R.layout.overview_card_metric, overviewCards, false);
                bindMetricCard(c, tile, key);
                addTile(row, tile, c);
            }
            if (row.getChildCount() >= 3) row = null;
        }
        if (overviewCards.getChildCount() == 0) {
            TextView empty = new TextView(c);
            empty.setText(R.string.overview_settings_hidden_hint);
            empty.setTextColor(ContextCompat.getColor(c, R.color.flyme_label_level2));
            empty.setTextSize(19f);
            empty.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 24));
            overviewCards.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (lastData != null) apply(lastData);
    }

    private void bindBatteryCard(View card) {
        battery = card.findViewById(R.id.overviewBattery);
        batteryPercent = card.findViewById(R.id.overviewBatteryPercent);
        batteryKwh = card.findViewById(R.id.overviewBatteryKwh);
        batteryStatus = card.findViewById(R.id.overviewBatteryStatus);
        batteryLabel = card.findViewById(R.id.overviewBatteryLabel);
        batteryView = card.findViewById(R.id.overviewBatteryView);
        batteryBar = card.findViewById(R.id.overviewBatteryBar);
        if (batteryStatus != null) batteryStatus.setText(R.string.overview_battery_capacity);
    }

    private void addTile(LinearLayout row, View tile, Context c) {
        if (row.getChildCount() > 0) {
            android.widget.Space space = new android.widget.Space(c);
            row.addView(space, new LinearLayout.LayoutParams(dp(c, 24), 1));
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, dp(c, 140), 1f);
        row.addView(tile, tlp);
    }

    private void bindActions(Context c, View tile) {
        View clean = tile.findViewById(R.id.overviewActionClean);
        View split = tile.findViewById(R.id.overviewActionSplit);
        View lock = tile.findViewById(R.id.overviewActionLock);
        if (clean != null) {
            clean.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(c, ScreenCleanActivity.class));
                } catch (Throwable t) {
                    LogStore.add(c, "overview clean action failed: " + t);
                }
            });
        }
        if (split != null) {
            split.setOnClickListener(v -> {
                try {
                    SplitScreenService.showPanel(c);
                } catch (Throwable t) {
                    LogStore.add(c, "overview split action failed: " + t);
                }
            });
        }
        if (lock != null) {
            lock.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(c, LockActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                } catch (Throwable t) {
                    LogStore.add(c, "overview lock action failed: " + t);
                }
            });
        }
    }

    private void bindMetricCard(Context c, View tile, String key) {
        ImageView icon = tile.findViewById(R.id.overviewCardIcon);
        TextView label = tile.findViewById(R.id.overviewCardLabel);
        TextView value = tile.findViewById(R.id.overviewCardValue);
        TextView sub = tile.findViewById(R.id.overviewCardSub);
        LinearProgressIndicator bar = tile.findViewById(R.id.overviewCardBar);
        icon.setImageResource(OverviewCards.iconRes(key));
        label.setText(OverviewCards.titleRes(key));
        switch (key) {
            case OverviewCards.RANGE:
                range = value;
                break;
            case OverviewCards.VOLT:
                volt = value;
                voltBar = bar;
                if (voltBar != null) {
                    voltBar.setVisibility(View.VISIBLE);
                    voltBar.setProgressCompat(0, false);
                }
                break;
            case OverviewCards.TEMP:
                temp = value;
                break;
            case OverviewCards.CLIMATE:
                climateTarget = value;
                break;
            case OverviewCards.CONSUMPTION:
                consumption = value;
                break;
            case OverviewCards.ODOMETER:
                odometer = value;
                break;
            case OverviewCards.CABIN:
                cabin = value;
                break;
            case OverviewCards.DRIVE:
                driveValue = value;
                driveSub = sub;
                if (sub != null) sub.setVisibility(View.VISIBLE);
                break;
            case OverviewCards.LAST_TRIP:
                lastTrip = value;
                lastTripSub = sub;
                if (sub != null) sub.setVisibility(View.VISIBLE);
                break;
            case OverviewCards.LAST_CHARGE:
                lastCharge = value;
                lastChargeSub = sub;
                if (sub != null) sub.setVisibility(View.VISIBLE);
                break;
            case OverviewCards.PLAYING:
                playing = value;
                playingSub = sub;
                value.setTextSize(23f);
                if (sub != null) {
                    sub.setVisibility(View.VISIBLE);
                    sub.setMaxLines(1);
                }
                break;
            default:
                break;
        }
    }

    private void showSettingsDialog() {
        if (!isAdded()) return;
        final Context c = requireContext();
        final Dialog dialog = new Dialog(c, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_overview_settings);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int sw = c.getResources().getDisplayMetrics().widthPixels;
            int width = Math.min(dp(c, 760), Math.round(sw * 0.62f));
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }

        final LinearLayout list = dialog.findViewById(R.id.overviewSettingsList);
        final List<String> order = new ArrayList<>(OverviewCards.order(c));
        final Set<String> hidden = OverviewCards.hidden(c);
        final Runnable[] refreshList = new Runnable[1];

        refreshList[0] = () -> {
            if (list == null) return;
            list.removeAllViews();
            LayoutInflater inflater = LayoutInflater.from(c);
            for (int i = 0; i < order.size(); i++) {
                final int idx = i;
                final String key = order.get(i);
                View rowView = inflater.inflate(R.layout.item_overview_setting, list, false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(c, 8);
                rowView.setLayoutParams(lp);

                final FlymeSwitch sw = rowView.findViewById(R.id.overviewRowSwitch);
                final TextView title = rowView.findViewById(R.id.overviewRowTitle);
                MaterialButton up = rowView.findViewById(R.id.overviewRowUp);
                MaterialButton down = rowView.findViewById(R.id.overviewRowDown);

                title.setText(OverviewCards.titleRes(key));
                boolean visible = !hidden.contains(key);
                title.setAlpha(visible ? 1f : 0.45f);
                sw.setChecked(visible);
                sw.setOnCheckedChangeListener((button, checked) -> {
                    if (checked) hidden.remove(key);
                    else hidden.add(key);
                    title.setAlpha(checked ? 1f : 0.45f);
                    OverviewCards.saveHidden(c, hidden);
                    renderCards();
                });

                final boolean canUp = idx > 0;
                final boolean canDown = idx < order.size() - 1;
                up.setEnabled(canUp);
                up.setAlpha(canUp ? 1f : 0.3f);
                down.setEnabled(canDown);
                down.setAlpha(canDown ? 1f : 0.3f);
                up.setOnClickListener(v -> {
                    if (idx <= 0) return;
                    Collections.swap(order, idx, idx - 1);
                    OverviewCards.saveOrder(c, order);
                    refreshList[0].run();
                    renderCards();
                });
                down.setOnClickListener(v -> {
                    if (idx >= order.size() - 1) return;
                    Collections.swap(order, idx, idx + 1);
                    OverviewCards.saveOrder(c, order);
                    refreshList[0].run();
                    renderCards();
                });
                list.addView(rowView);
            }
        };
        refreshList[0].run();

        View reset = dialog.findViewById(R.id.overviewSettingsReset);
        if (reset != null) {
            reset.setOnClickListener(v -> {
                OverviewCards.reset(c);
                order.clear();
                order.addAll(OverviewCards.order(c));
                hidden.clear();
                hidden.addAll(OverviewCards.hidden(c));
                refreshList[0].run();
                renderCards();
            });
        }
        View done = dialog.findViewById(R.id.overviewSettingsDone);
        if (done != null) done.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> renderCards());
        dialog.show();
    }

    // ------------------------------------------------------------------ data

    private void refresh() {
        if (loading) return;
        Context c = getContext();
        if (c == null) return;
        loading = true;
        new Thread(() -> {
            Data d = new Data();
            loadJournal(d, c);
            if (d.mediaTitle.isEmpty()) {
                MediaSessionWatcher.Snapshot snap = MediaSessionWatcher.snapshot();
                if (snap != null && snap.hasSession && !TextUtils.isEmpty(snap.title)) {
                    d.mediaTitle = snap.title;
                    d.mediaArtist = snap.artist;
                    d.mediaPlaying = snap.playing;
                }
            }
            d.ready = Telemetry.carReady(c);
            if (d.ready) {
                d.soc = Telemetry.soc(c);
                d.socRaw = Telemetry.socRaw(c);
                d.temp = Telemetry.outsideTemp(c);
                d.target = com.ex2tools.iv.Prefs.climateEnabled(c)
                        ? com.ex2tools.iv.Prefs.climateTarget(c)
                        : Telemetry.hvacTarget(c);
                d.cabin = readCabin(c);
                d.drive = Telemetry.driveNow(c);
                d.regen = Telemetry.regenNow(c);
                com.ex2tools.iv.car.RangeModel.sample(c);
                float learnedRange = com.ex2tools.iv.car.RangeModel.estimateKm(c);
                d.range = Float.isFinite(learnedRange) ? learnedRange : Telemetry.rangeKm(c);
                float learnedConsumption =
                        com.ex2tools.iv.car.RangeModel.consumptionKwhPer100Km(c);
                d.consumption = Float.isFinite(learnedConsumption)
                        ? learnedConsumption : Telemetry.avgConsumption(c);
                d.volt = Telemetry.aux12v(c);
                d.odometer = Telemetry.odometerKm(c);
                d.gear = Telemetry.gear(c);
            } else {
                d.soc = -1;
                d.socRaw = Float.NaN;
                d.temp = Float.NaN;
                d.target = Float.NaN;
                d.range = Float.NaN;
                d.consumption = Float.NaN;
                d.volt = Float.NaN;
                d.odometer = Float.NaN;
                d.gear = Integer.MIN_VALUE;
            }
            d.charging = updateCharging(d.socRaw, d.gear);
            if (!d.charging) d.charging = ChargeStatusProbe.isCharging(c);
            if (d.charging != lastCharging) {
                lastCharging = d.charging;
                LogStore.add(c, "overview charging=" + d.charging
                        + " power=" + lastChargePowerKw
                        + " soc=" + d.soc + " raw=" + d.socRaw + " gear=" + d.gear);
            }
            if (!isAdded()) {
                loading = false;
                return;
            }
            try {
                requireActivity().runOnUiThread(() -> {
                    loading = false;
                    apply(d);
                });
            } catch (Throwable t) {
                loading = false;
            }
        }, "ex2-overview").start();
    }

    private float readCabin(Context c) {
        float ble = Prefs.sensorTemp(c);
        long at = Prefs.sensorAt(c);
        if (Float.isFinite(ble) && at > 0L
                && System.currentTimeMillis() - at <= 6 * 60_000L) {
            return ble;
        }
        return Telemetry.cabinTemp(c);
    }

    private void loadJournal(Data d, Context c) {
        try {
            JSONArray trips = TripStore.trips(c);
            JSONArray charges = TripStore.charges(c);
            double defaultPrice = TripStore.price(c);
            if (trips.length() > 0) {
                JSONObject t = trips.optJSONObject(0);
                if (t != null) {
                    d.hasLastTrip = true;
                    d.lastTripKm = (float) JourneyMath.optDouble(t, "km");
                    long start = JourneyMath.optLong(t, "startMs", 0L);
                    long end = JourneyMath.optLong(t, "endMs", start);
                    d.lastTripMs = Math.max(0L, end - start);
                    JourneyMath.TripCost tc = JourneyMath.tripCosts(
                            trips, charges, defaultPrice).get(start);
                    if (tc != null) d.lastTripCost = tc.cost;
                }
            }
            if (charges.length() > 0) {
                JSONObject ch = charges.optJSONObject(0);
                if (ch != null) {
                    d.hasLastCharge = true;
                    d.lastChargeAdded = JourneyMath.added(ch);
                    d.lastChargeCost = JourneyMath.chargeCost(ch, defaultPrice);
                    d.lastChargePrice = JourneyMath.chargePrice(ch, defaultPrice);
                }
            }
        } catch (Throwable t) {
            LogStore.add(c, "overview journal failed: " + t);
        }
    }

    private boolean updateCharging(float soc, int gear) {
        if (Float.isNaN(soc)) {
            chargeWindow.clear();
            lastChargePowerKw = 0f;
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        chargeWindow.addLast(new ChargeSample(now, soc));
        while (!chargeWindow.isEmpty()
                && now - chargeWindow.peekFirst().t > CHARGE_WINDOW_MS) {
            chargeWindow.pollFirst();
        }
        ChargeSample first = chargeWindow.peekFirst();
        ChargeSample last = chargeWindow.peekLast();
        if (first == null || last == null
                || last.t - first.t < CHARGE_MIN_WINDOW_MS) {
            lastChargePowerKw = 0f;
            return false;
        }
        float dt = (last.t - first.t) / 1000f;
        float deltaSoc = last.soc - first.soc;
        lastChargePowerKw = (deltaSoc / 100f * CarProps.CAPACITY_KWH) * 3600f / dt;
        return gear == CarProps.GEAR_PARK && lastChargePowerKw >= CHARGE_MIN_KW;
    }

    private void apply(Data d) {
        if (!isAdded()) return;
        lastData = d;
        Context c = requireContext();

        if (battery != null) {
            if (d.soc < 0) {
                battery.setText(R.string.overview_no_data);
                battery.setTextColor(ContextCompat.getColor(c, R.color.text_dim));
                if (batteryPercent != null) batteryPercent.setVisibility(View.GONE);
                if (batteryKwh != null) batteryKwh.setText(R.string.overview_no_data);
                if (batteryView != null) {
                    batteryView.setLevel(0);
                    batteryView.setCharging(false);
                }
                if (batteryLabel != null) batteryLabel.setText(R.string.overview_battery_label);
                if (batteryBar != null) batteryBar.setProgressCompat(0, false);
            } else {
                battery.setText(String.valueOf(d.soc));
                if (batteryPercent != null) batteryPercent.setVisibility(View.VISIBLE);
                int colorRes = d.soc >= 80
                        ? R.color.emerald
                        : (d.soc >= 20 ? R.color.flyme_blue : R.color.danger);
                int color = ContextCompat.getColor(c, colorRes);
                battery.setTextColor(color);
                if (batteryPercent != null) batteryPercent.setTextColor(color);
                if (batteryBar != null) {
                    batteryBar.setIndicatorColor(color);
                    batteryBar.setProgressCompat(d.soc, true);
                }
                if (batteryView != null) {
                    batteryView.setLevel(d.soc);
                    batteryView.setCharging(d.charging);
                }
                if (batteryLabel != null) {
                    batteryLabel.setText(d.charging
                            ? R.string.overview_charging
                            : R.string.overview_battery_label);
                }
                float kwh = d.soc * CarProps.CAPACITY_KWH / 100f;
                if (batteryKwh != null) {
                    batteryKwh.setText(String.format(Locale.US, "%.1f кВт·ч", kwh));
                }
            }
        }

        setMetric(temp, Float.isNaN(d.temp)
                ? null
                : String.format(Locale.US, "%.1f", d.temp), getString(R.string.unit_celsius));

        setMetric(climateTarget, Float.isNaN(d.target)
                ? null
                : String.format(Locale.US, "%.1f", d.target), getString(R.string.unit_celsius));

        setMetric(range, Float.isNaN(d.range)
                ? null
                : String.valueOf(Math.round(d.range)), getString(R.string.unit_km));

        setMetric(consumption, Float.isNaN(d.consumption)
                ? null
                : String.format(Locale.US, "%.1f", d.consumption),
                getString(R.string.unit_consumption), 0.48f);

        setMetric(volt, Float.isNaN(d.volt)
                ? null
                : String.format(Locale.US, "%.1f", d.volt), getString(R.string.unit_volt));

        if (voltBar != null) {
            if (Float.isNaN(d.volt)) {
                voltBar.setProgressCompat(0, false);
            } else {
                int pct = Math.round(clamp((d.volt - 11.0f) / 2.5f * 100f, 0f, 100f));
                int colorRes = d.volt >= 12.0f
                        ? R.color.emerald
                        : (d.volt >= 11.5f ? R.color.flyme_orange : R.color.flyme_red);
                voltBar.setIndicatorColor(ContextCompat.getColor(c, colorRes));
                voltBar.setProgressCompat(pct, true);
            }
        }

        setMetric(odometer, Float.isNaN(d.odometer)
                ? null
                : formatKm(Math.round(d.odometer)), getString(R.string.unit_km));

        if (cabin != null) {
            setMetric(cabin, Float.isNaN(d.cabin) ? null
                    : String.format(Locale.US, "%.1f", d.cabin),
                    getString(R.string.unit_celsius));
        }
        if (driveValue != null) {
            boolean driveOk = d.drive == CarProps.DRIVE_ECO
                    || d.drive == CarProps.DRIVE_COMFORT
                    || d.drive == CarProps.DRIVE_SPORT;
            setMetric(driveValue, driveOk ? CarProps.driveLabel(c, d.drive) : null, null);
            if (driveSub != null) {
                boolean regenOk = d.regen == CarProps.REGEN_WEAK
                        || d.regen == CarProps.REGEN_MEDIUM
                        || d.regen == CarProps.REGEN_STRONG;
                driveSub.setText(getString(R.string.overview_regen_prefix,
                        regenOk ? CarProps.regenLabel(c, d.regen) : "—"));
            }
        }
        if (lastTrip != null) {
            if (d.hasLastTrip) {
                setMetric(lastTrip, Float.isFinite(d.lastTripKm)
                        ? JourneyMath.decimal(d.lastTripKm, 1) : null,
                        getString(R.string.unit_km));
                StringBuilder sub = new StringBuilder();
                if (d.lastTripMs > 0L) sub.append(JourneyMath.duration(d.lastTripMs));
                if (Double.isFinite(d.lastTripCost)) {
                    if (sub.length() > 0) sub.append(" · ");
                    sub.append(JourneyMath.money(d.lastTripCost));
                }
                setSub(lastTripSub, sub.length() > 0 ? sub.toString()
                        : getString(R.string.overview_no_data));
            } else {
                setMetric(lastTrip, null, null);
                setSub(lastTripSub, getString(R.string.overview_no_trips_short));
            }
        }
        if (lastCharge != null) {
            if (d.hasLastCharge) {
                setMetric(lastCharge, d.lastChargeAdded > 0.0
                        ? "+" + JourneyMath.decimal(d.lastChargeAdded, 1) : null,
                        getString(R.string.journey_kpi_added_unit));
                StringBuilder sub = new StringBuilder();
                if (Double.isFinite(d.lastChargeCost)) {
                    sub.append(JourneyMath.money(d.lastChargeCost));
                }
                if (Double.isFinite(d.lastChargePrice)) {
                    if (sub.length() > 0) sub.append(" · ");
                    sub.append(JourneyMath.decimal(d.lastChargePrice, 2))
                            .append(" BYN/кВт·ч");
                }
                if (sub.length() == 0) {
                    sub.append(getString(R.string.overview_price_not_set_short));
                }
                setSub(lastChargeSub, sub.toString());
            } else {
                setMetric(lastCharge, null, null);
                setSub(lastChargeSub, getString(R.string.overview_no_charges_short));
            }
        }
        if (playing != null) {
            if (!TextUtils.isEmpty(d.mediaTitle)) {
                playing.setText(d.mediaTitle);
                playing.setTextColor(ContextCompat.getColor(c, R.color.flyme_label_level1));
                String sub = d.mediaArtist == null ? "" : d.mediaArtist;
                if (!d.mediaPlaying) {
                    String paused = getString(R.string.overview_paused);
                    sub = sub.isEmpty() ? paused : sub + " · " + paused;
                }
                setSub(playingSub, sub.isEmpty() ? getString(R.string.overview_no_data) : sub);
            } else {
                setMetric(playing, null, null);
                setSub(playingSub, getString(R.string.overview_nothing_playing));
            }
        }
    }

    private void setSub(TextView view, String text) {
        if (view == null) return;
        Context c = getContext();
        if (c == null) return;
        view.setText(text == null || text.isEmpty() ? "—" : text);
        view.setTextColor(ContextCompat.getColor(c, R.color.flyme_label_level2));
    }

    private void setMetric(TextView view, String value, String unit) {
        setMetric(view, value, unit, 0.55f);
    }

    private void setMetric(TextView view, String value, String unit, float unitScale) {
        if (view == null) return;
        Context c = getContext();
        if (c == null) return;
        if (value == null || value.isEmpty()) {
            view.setText(R.string.overview_no_data);
            view.setTextColor(ContextCompat.getColor(c, R.color.text_dim));
            return;
        }
        String text = unit == null || unit.isEmpty() ? value : value + " " + unit;
        SpannableStringBuilder sb = new SpannableStringBuilder(text);
        if (unit != null && !unit.isEmpty()) {
            int start = value.length() + 1;
            sb.setSpan(new RelativeSizeSpan(unitScale), start, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(
                            ContextCompat.getColor(c, R.color.flyme_label_level2)),
                    start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        view.setText(sb);
        view.setTextColor(ContextCompat.getColor(c, R.color.flyme_label_level1));
    }

    private static String formatKm(long value) {
        return String.format(Locale.US, "%,d", value).replace(',', ' ');
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    @Override
    public void onStart() {
        super.onStart();
        ContextCompat.registerReceiver(requireContext(), refreshReceiver,
                new IntentFilter(Actions.REFRESH), ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onStop() {
        try {
            requireContext().unregisterReceiver(refreshReceiver);
        } catch (Throwable ignored) {
        }
        super.onStop();
    }

    @Override
    public void onResume() {
        super.onResume();
        ensureMediaWatcher();
        handler.post(tick);
    }

    @Override
    public void onPause() {
        handler.removeCallbacks(tick);
        if (startedMediaWatcher) {
            startedMediaWatcher = false;
            try {
                if (!Prefs.overlayEnabled(requireContext(), WidgetsCommon.SIZE_PLAYER)) {
                    MediaSessionWatcher.stop();
                }
            } catch (Throwable ignored) {
            }
        }
        super.onPause();
    }

    private void ensureMediaWatcher() {
        if (MediaSessionWatcher.isStarted()) return;
        try {
            MediaSessionWatcher.start(requireContext().getApplicationContext(), null);
            startedMediaWatcher = true;
        } catch (Throwable ignored) {
        }
    }

    private static final class ChargeSample {
        final long t;
        final float soc;

        ChargeSample(long t, float soc) {
            this.t = t;
            this.soc = soc;
        }
    }

    private static final class Data {
        boolean ready;
        int soc;
        float socRaw;
        float temp;
        float target;
        float range;
        float consumption;
        float volt;
        float odometer;
        int gear;
        boolean charging;
        float cabin = Float.NaN;
        int drive = Integer.MIN_VALUE;
        int regen = Integer.MIN_VALUE;
        boolean hasLastTrip;
        float lastTripKm = Float.NaN;
        long lastTripMs;
        double lastTripCost = Double.NaN;
        boolean hasLastCharge;
        double lastChargeAdded;
        double lastChargeCost = Double.NaN;
        double lastChargePrice = Double.NaN;
        String mediaTitle = "";
        String mediaArtist = "";
        boolean mediaPlaying;
    }
}
