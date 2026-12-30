package com.ex2tools.iv.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;

import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.R;

/** Раздел «Интерфейс»: Виджеты · Статус-бар и док · Оформление и меню · Профили. */
public final class InterfaceFragment extends Fragment implements SearchNavigable {

    private static final String STATE_TAB = "interface_tab";
    private static final String STATE_WIDGETS_SUB = "interface_widgets_sub";
    private static final String[] TAGS = {
            "interface-hub-widgets", "interface-hub-status",
            "interface-hub-appearance", "interface-hub-profiles"
    };

    private FlymeSegmentedGroup tabs;
    private FlymeSegmentedGroup widgetsSubTabs;
    private int selectedTab = 0;
    private int widgetsSub = 0;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_interface, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        tabs = view.findViewById(R.id.interfaceTabs);
        widgetsSubTabs = view.findViewById(R.id.interfaceWidgetsSubTabs);
        if (savedInstanceState != null) {
            selectedTab = Math.max(0, Math.min(3, savedInstanceState.getInt(STATE_TAB, 0)));
            widgetsSub = savedInstanceState.getInt(STATE_WIDGETS_SUB, 0) == 1 ? 1 : 0;
        }
        widgetsSubTabs.check(widgetsSub == 1 ? R.id.interfaceWidgetsAndroid : R.id.interfaceWidgetsOverlay);
        widgetsSubTabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int sub = checkedId == R.id.interfaceWidgetsAndroid ? 1 : 0;
            if (sub == widgetsSub) {
                applyWidgetsSection();
                return;
            }
            widgetsSub = sub;
            applyWidgetsSection();
        });
        tabs.check(tabId(selectedTab));
        showTab(selectedTab);
        tabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int tab = checkedId == R.id.interfaceTabStatus ? 1
                    : checkedId == R.id.interfaceTabAppearance ? 2
                    : checkedId == R.id.interfaceTabProfiles ? 3 : 0;
            if (tab == selectedTab && getChildFragmentManager().findFragmentByTag(TAGS[tab]) != null) {
                return;
            }
            selectedTab = tab;
            showTab(tab);
        });
    }

    @Override
    public void openSearchTarget(String target) {
        if (tabs == null) return;
        int tab;
        int sub = 0;
        if ("status".equals(target)) tab = 1;
        else if ("appearance".equals(target)) tab = 2;
        else if ("profiles".equals(target)) tab = 3;
        else {
            tab = 0;
            if ("widgets_android".equals(target)) sub = 1;
        }
        selectedTab = tab;
        widgetsSub = sub;
        if (widgetsSubTabs != null) {
            widgetsSubTabs.check(sub == 1 ? R.id.interfaceWidgetsAndroid
                    : R.id.interfaceWidgetsOverlay);
        }
        tabs.check(tabId(tab));
        showTab(tab);
        if (tab == 0) applyWidgetsSection();
    }

    private int tabId(int tab) {
        if (tab == 1) return R.id.interfaceTabStatus;
        if (tab == 2) return R.id.interfaceTabAppearance;
        if (tab == 3) return R.id.interfaceTabProfiles;
        return R.id.interfaceTabWidgets;
    }

    private Fragment createTab(int tab) {
        if (tab == 1) return new StatusBarFragment();
        if (tab == 2) return new AppearanceFragment();
        if (tab == 3) return new ProfilesFragment();
        return new WidgetsFragment();
    }

    private void showTab(int tab) {
        if (getActivity() instanceof MainActivity activity) {
            activity.onSettingsTabChanged(this, tab);
        }
        FragmentManager fm = getChildFragmentManager();
        String tag = TAGS[tab];
        Fragment target = fm.findFragmentByTag(tag);
        if (target == null) {
            target = createTab(tab);
            fm.beginTransaction().add(R.id.interfaceContent, target, tag).commitNowAllowingStateLoss();
        }
        FragmentTransaction tx = fm.beginTransaction();
        for (int i = 0; i < TAGS.length; i++) {
            Fragment f = fm.findFragmentByTag(TAGS[i]);
            if (f == null) continue;
            if (f == target) {
                tx.show(f);
                tx.setMaxLifecycle(f, Lifecycle.State.RESUMED);
            } else {
                tx.hide(f);
                tx.setMaxLifecycle(f, Lifecycle.State.STARTED);
            }
        }
        tx.commitNowAllowingStateLoss();
        if (widgetsSubTabs != null) {
            widgetsSubTabs.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        }
        if (tab == 0) applyWidgetsSection();
    }

    private void applyWidgetsSection() {
        if (!isAdded()) return;
        Fragment f = getChildFragmentManager().findFragmentByTag(TAGS[0]);
        if (f instanceof WidgetsFragment) {
            ((WidgetsFragment) f).showSection(widgetsSub == 0);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, selectedTab);
        outState.putInt(STATE_WIDGETS_SUB, widgetsSub);
    }
}
