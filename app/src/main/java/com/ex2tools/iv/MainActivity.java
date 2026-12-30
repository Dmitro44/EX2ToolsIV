package com.ex2tools.iv;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;

import com.ex2tools.iv.apps.AppsFragment;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.journey.JourneyFragment;
import com.ex2tools.iv.ui.CarHubFragment;
import com.ex2tools.iv.ui.ClimateFragment;
import com.ex2tools.iv.ui.FlymePress;
import com.ex2tools.iv.ui.InfoFragment;
import com.ex2tools.iv.ui.InterfaceFragment;
import com.ex2tools.iv.ui.OverviewFragment;
import com.ex2tools.iv.ui.ScenariosFragment;
import com.ex2tools.iv.ui.SearchNavigable;
import com.ex2tools.iv.ui.SettingsSearch;
import com.ex2tools.iv.ui.SoundsFragment;
import com.ex2tools.iv.ui.SystemHubFragment;
import com.ex2tools.iv.widgets.StockLauncherCards;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends AppCompatActivity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private LinearLayout navContainer;
    private View rootView;
    private EditText navSearch;
    private ImageButton navSearchClear;
    private View searchResultsPanel;
    private TextView searchResultsTitle;
    private TextView searchResultsSubtitle;
    private LinearLayout searchResultsList;
    private int current = -1;
    private Runnable carTick;
    private final List<View> navViews = new ArrayList<>();
    private View climateNav;
    private View scenariosNav;

    private static final String[] TAGS = {"overview", "car", "interface", "journey",
            "scenarios", "apps", "climate", "sounds", "system", "info"};
    private final Fragment[] fragments = new Fragment[TAGS.length];
    private final int[] sectionTabs = new int[TAGS.length];
    private final SettingsArtwork artwork = new SettingsArtwork();

    private static final int[] NAV_ORDER = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};

    private static final int[] ICONS = {
            R.drawable.ex2_nav_overview, R.drawable.ex2_nav_car, R.drawable.ex2_nav_interface,
            R.drawable.ex2_nav_journey, R.drawable.ex2_nav_scenarios, R.drawable.ex2_nav_apps,
            R.drawable.ex2_nav_climate, R.drawable.ex2_nav_sounds, R.drawable.ex2_nav_system,
            R.drawable.ex2_nav_info
    };

    private static final int[] TITLES = {
            R.string.overview_title, R.string.car_title, R.string.interface_title,
            R.string.journey_title, R.string.scenarios_title, R.string.apps_page_title,
            R.string.climate_title, R.string.sounds_title, R.string.system_title,
            R.string.info_title
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.ex2tools.iv.voice.SteeringKeysService.sync(this);
        try {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);

        View root = findViewById(R.id.root);
        rootView = root;
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, bars.top, 0, bars.bottom);
            return insets;
        });
        applySystemBarAppearance();

        navContainer = findViewById(R.id.navContainer);

        buildNavigation();
        setupSearch();

        int restored = -1;
        if (savedInstanceState != null) {
            restored = savedInstanceState.getInt("current", -1);
            if (restored < 0 || restored >= fragments.length) restored = -1;
            for (int i = 0; i < TAGS.length; i++) {
                fragments[i] = getSupportFragmentManager().findFragmentByTag(TAGS[i]);
            }
        }

        final boolean firstLaunch = savedInstanceState == null;
        show(restored >= 0 ? restored : 0);
        getWindow().getDecorView().post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (firstLaunch) {
                handler.postDelayed(() -> preload(1), 2200L);
                handler.postDelayed(() -> preload(2), 4000L);
            }
            handler.postDelayed(this::syncServices, 700L);
        });
        startCarTicker();
        } catch (Throwable t) {
            LogStore.add(this, "UI CRASH: " + android.util.Log.getStackTraceString(t));
            showCrash(t);
        }
    }

    private void showCrash(Throwable t) {
        String trace = android.util.Log.getStackTraceString(t);
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir != null) {
                if (!dir.exists()) dir.mkdirs();
                java.io.FileWriter fw = new java.io.FileWriter(
                        new java.io.File(dir, "last_crash.txt"), false);
                fw.write(trace);
                fw.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            TextView text = new TextView(this);
            text.setText("EX2ToolsIV UI CRASH\n\n" + trace);
            text.setTextSize(14f);
            text.setTextIsSelectable(true);
            text.setPadding(32, 32, 32, 32);
            scroll.addView(text);
            setContentView(scroll);
        } catch (Throwable ignored) {
        }
    }

    private void applySystemBarAppearance() {
        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(!night);
        controller.setAppearanceLightNavigationBars(!night);
    }

    private void buildNavigation() {
        navContainer.removeAllViews();
        navViews.clear();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i : NAV_ORDER) {
            View item = inflater.inflate(R.layout.item_nav, navContainer, false);
            ImageView icon = item.findViewById(R.id.navIcon);
            TextView label = item.findViewById(R.id.navLabel);
            icon.setImageResource(ICONS[i]);
            label.setText(TITLES[i]);
            final int index = i;
            item.setTag(index);
            item.setOnClickListener(v -> {
                closeSearch();
                show(index);
            });
            applyPressAnimation(item);
            navContainer.addView(item);
            navViews.add(item);
            if ("climate".equals(TAGS[i])) climateNav = item;
            if ("scenarios".equals(TAGS[i])) scenariosNav = item;
        }
        refreshClimateNav();
        refreshScenariosNav();
    }

    /** Пункт «Климат-контроль» виден при включённом отображении вкладки (Автомобиль → Оптимизация). */
    public void refreshClimateNav() {
        if (climateNav == null) return;
        boolean enabled = Prefs.climateUiVisible(this);
        climateNav.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (!enabled && current == 6) show(0);
    }

    public void refreshScenariosNav() {
        if (scenariosNav == null) return;
        boolean enabled = Prefs.scenariosVisible(this);
        scenariosNav.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (!enabled && current == 4) show(0);
    }

    public void openClimate() {
        if (!Prefs.climateUiVisible(this)) return;
        show(6);
    }

    @Override
    protected void onStart() {
        super.onStart();
        StockLauncherCards.restoreOnStartup(this);
        syncServices();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshClimateNav();
        refreshScenariosNav();
    }

    public void bindDriveIcons(View group) {
        artwork.bindDriveIcons(group);
    }

    public void onSettingsTabChanged(Fragment section, int tab) {
        for (int i = 0; i < fragments.length; i++) {
            if (fragments[i] == section && sectionTabs[i] != tab) {
                sectionTabs[i] = tab;
                if (current == i) applyWindowBackground(i);
                return;
            }
        }
    }

    private void applyWindowBackground(int index) {
        Drawable content = artwork.forSection(this, TAGS[index], sectionTabs[index]);
        getWindow().setBackgroundDrawable(withStatusBarBand(content));
    }

    /**
     * Системный статус-бар на ГУ прозрачный: белые часы и иконки рисуются прямо
     * поверх фона окна. В светлой теме под ними оставляем тёмную полосу высотой
     * со статус-бар, а сам фон экрана начинаем ниже.
     */
    private Drawable withStatusBarBand(Drawable content) {
        int top;
        try {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            top = id > 0 ? getResources().getDimensionPixelSize(id) : 0;
        } catch (Throwable t) {
            top = 0;
        }
        if (top <= 0) top = Math.round(72f * getResources().getDisplayMetrics().density);
        // Тёмная тема: полоса под системным статус-баром совпадает с фоном
        // приложения (flyme_window_background = #20272E), а не старым #14171C.
        // Светлая тема: оставляем тёмную полосу, т.к. иконки статус-бара белые.
        int night = getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        int bandColor = night == Configuration.UI_MODE_NIGHT_YES
                ? ContextCompat.getColor(this, R.color.flyme_window_background)
                : 0xFF14171C;
        Drawable band = new ColorDrawable(bandColor);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{band, content});
        layers.setLayerInset(1, 0, top, 0, 0);
        return layers;
    }

    public void syncServices() {
        if (isFinishing() || isDestroyed()) return;
        com.ex2tools.iv.service.AppSync.sync(this);
    }

    public void dropHiddenFragments() {
        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        boolean any = false;
        for (int i = 0; i < fragments.length; i++) {
            Fragment f = fragments[i];
            if (f != null && i != current && f.isAdded()) {
                ft.remove(f);
                fragments[i] = null;
                any = true;
            }
        }
        if (any) ft.commitNowAllowingStateLoss();
    }

    private void applyPressAnimation(View view) {
        view.setOnTouchListener((v, event) -> {
            int action = event.getAction();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.7f)
                        .setDuration(160L).setInterpolator(new DecelerateInterpolator(1.2f))
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(260L).setInterpolator(new DecelerateInterpolator(1.4f))
                        .start();
            }
            return false;
        });
    }

    private void setupSearch() {
        navSearch = findViewById(R.id.navSearch);
        navSearchClear = findViewById(R.id.navSearchClear);
        searchResultsPanel = findViewById(R.id.searchResultsPanel);
        searchResultsTitle = findViewById(R.id.searchResultsTitle);
        searchResultsSubtitle = findViewById(R.id.searchResultsSubtitle);
        searchResultsList = findViewById(R.id.searchResultsList);
        if (navSearch == null) return;
        navSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateSearchResults(s == null ? "" : s.toString());
            }
        });
        if (navSearchClear != null) {
            navSearchClear.setOnClickListener(v -> {
                navSearch.setText("");
                navSearch.requestFocus();
            });
        }
        navSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard();
                return true;
            }
            return false;
        });
    }

    private void updateSearchResults(String query) {
        if (navSearchClear != null) {
            navSearchClear.setVisibility(query != null && !query.isEmpty()
                    ? View.VISIBLE : View.GONE);
        }
        if (searchResultsPanel == null) return;
        if (query == null || query.trim().isEmpty()) {
            searchResultsPanel.setVisibility(View.GONE);
            if (searchResultsList != null) searchResultsList.removeAllViews();
            return;
        }
        List<SettingsSearch.Entry> results = SettingsSearch.search(this, query);
        searchResultsPanel.setVisibility(View.VISIBLE);
        if (searchResultsTitle != null) searchResultsTitle.setText(R.string.settings_search_title);
        if (searchResultsSubtitle != null) {
            searchResultsSubtitle.setText(getString(R.string.settings_search_count, results.size()));
        }
        if (searchResultsList == null) return;
        searchResultsList.removeAllViews();
        if (results.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.settings_search_empty);
            empty.setTextColor(ContextCompat.getColor(this, R.color.flyme_label_level1));
            empty.setTextSize(22f);
            empty.setPadding(0, dp(24), 0, dp(6));
            searchResultsList.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView hint = new TextView(this);
            hint.setText(R.string.settings_search_empty_hint);
            hint.setTextColor(ContextCompat.getColor(this, R.color.flyme_label_level2));
            hint.setTextSize(17f);
            searchResultsList.addView(hint, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (SettingsSearch.Entry entry : results) {
            View row = inflater.inflate(R.layout.item_search_result, searchResultsList, false);
            TextView title = row.findViewById(R.id.searchResultTitle);
            TextView path = row.findViewById(R.id.searchResultPath);
            title.setText(entry.titleRes);
            path.setText(SettingsSearch.path(this, entry));
            FlymePress.bind(row);
            row.setOnClickListener(v -> openSearchEntry(entry));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            searchResultsList.addView(row, lp);
        }
    }

    private void closeSearch() {
        if (navSearch != null) {
            if (navSearch.getText() != null && navSearch.getText().length() > 0) {
                navSearch.setText("");
            }
            navSearch.clearFocus();
        }
        if (searchResultsPanel != null) searchResultsPanel.setVisibility(View.GONE);
        if (navSearchClear != null) navSearchClear.setVisibility(View.GONE);
        hideKeyboard();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (imm != null && focus != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
    }

    private void openSearchEntry(SettingsSearch.Entry entry) {
        closeSearch();
        show(entry.section);
        Fragment fragment = fragments[entry.section];
        if (fragment instanceof SearchNavigable && entry.target != null) {
            ((SearchNavigable) fragment).openSearchTarget(entry.target);
        }
        if (entry.viewId != 0 && rootView != null) {
            rootView.postDelayed(() -> highlightSearchTarget(fragments[entry.section],
                    entry.viewId), 300L);
        }
    }

    private View findSearchTarget(Fragment fragment, int viewId) {
        if (fragment == null) return null;
        View root = fragment.getView();
        if (root != null) {
            View target = root.findViewById(viewId);
            if (target != null) return target;
        }
        try {
            for (Fragment child : fragment.getChildFragmentManager().getFragments()) {
                View target = findSearchTarget(child, viewId);
                if (target != null) return target;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void highlightSearchTarget(Fragment fragment, int viewId) {
        View target = findSearchTarget(fragment, viewId);
        if (target == null) return;
        try {
            ViewParent parent = target.getParent();
            if (parent != null) parent.requestChildFocus(target, target);
            target.requestFocus();
        } catch (Throwable ignored) {
        }
        float original = target.getAlpha();
        target.animate().cancel();
        target.animate()
                .alpha(Math.max(0.25f, original * 0.35f))
                .setDuration(160L)
                .withEndAction(() -> target.animate().alpha(original).setDuration(320L).start())
                .start();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "1.0.0";
        }
    }

    private void show(int index) {
        if (index == current) return;
        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        ft.setReorderingAllowed(true);
        for (int i = 0; i < fragments.length; i++) {
            Fragment f = fragments[i];
            if (f != null && i != index && f.isAdded()) {
                ft.hide(f);
                ft.setMaxLifecycle(f, Lifecycle.State.STARTED);
            }
        }
        Fragment target = fragments[index];
        if (target == null) {
            target = createFragment(index);
            fragments[index] = target;
            ft.add(R.id.fragmentContainer, target, TAGS[index]);
        } else if (!target.isAdded()) {
            ft.add(R.id.fragmentContainer, target, TAGS[index]);
        } else {
            ft.show(target);
        }
        ft.setMaxLifecycle(target, Lifecycle.State.RESUMED);
        ft.commitNowAllowingStateLoss();
        current = index;
        applyWindowBackground(index);
        updateNav(index);
    }

    private void preload(int index) {
        if (isFinishing() || isDestroyed()) return;
        if (index == current || fragments[index] != null) return;
        Fragment fragment = createFragment(index);
        fragments[index] = fragment;
        getSupportFragmentManager().beginTransaction()
                .setReorderingAllowed(true)
                .add(R.id.fragmentContainer, fragment, TAGS[index])
                .hide(fragment)
                .setMaxLifecycle(fragment, Lifecycle.State.STARTED)
                .commitNowAllowingStateLoss();
    }

    private Fragment createFragment(int index) {
        switch (index) {
            case 1:
                return new CarHubFragment();
            case 2:
                return new InterfaceFragment();
            case 3:
                return new JourneyFragment();
            case 4:
                return new ScenariosFragment();
            case 5:
                return new AppsFragment();
            case 6:
                return new ClimateFragment();
            case 7:
                return new SoundsFragment();
            case 8:
                return new SystemHubFragment();
            case 9:
                return new InfoFragment();
            case 0:
            default:
                return new OverviewFragment();
        }
    }

    private void updateNav(int active) {
        int blue = ContextCompat.getColor(this, R.color.flyme_blue);
        int inactive = ContextCompat.getColor(this, R.color.flyme_label_level2);
        for (int i = 0; i < navViews.size(); i++) {
            View item = navViews.get(i);
            Object tag = item.getTag();
            boolean selected = tag instanceof Integer && ((Integer) tag).intValue() == active;
            item.setSelected(selected);
            if (selected) {
                item.post(() -> {
                    if (item.isSelected() && item.isShown()) {
                        item.requestRectangleOnScreen(new android.graphics.Rect(
                                0, 0, item.getWidth(), item.getHeight()), true);
                    }
                });
            }
            View indicator = item.findViewById(R.id.navIndicator);
            if (indicator != null) {
                indicator.setBackgroundColor(selected ? blue : 0x00000000);
            }
            ImageView icon = item.findViewById(R.id.navIcon);
            if (icon != null) icon.setColorFilter(selected ? blue : inactive, android.graphics.PorterDuff.Mode.SRC_IN);
            TextView label = item.findViewById(R.id.navLabel);
            if (label != null) {
                label.setTextColor(selected ? blue : inactive);
            }
        }
    }

    private void startCarTicker() {
        carTick = new Runnable() {
            @Override
            public void run() {
                if (!executor.isShutdown()) {
                    executor.execute(() -> {
                        Telemetry.carReady(MainActivity.this);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshClimateNav();
                        });
                    });
                }
                handler.postDelayed(this, 5000L);
            }
        };
        handler.post(carTick);
    }

    public void openOverlaySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Throwable ignored) {
            }
        }
    }

    public void restartDriveApply(boolean once) {
        final int drive = Prefs.drive(this);
        final int regen = Prefs.regen(this);
        new Thread(() -> {
            com.ex2tools.iv.drive.DriveController.get().setDrive(drive);
            try {
                Thread.sleep(450L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            com.ex2tools.iv.drive.DriveController.get().setRegen(regen);
        }, "drive-apply").start();
    }

    @Override
    public void onBackPressed() {
        if (searchResultsPanel != null
                && searchResultsPanel.getVisibility() == View.VISIBLE) {
            closeSearch();
            return;
        }
        if (current != 0) {
            show(0);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(@androidx.annotation.NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("current", current);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        super.onDestroy();
    }
}
