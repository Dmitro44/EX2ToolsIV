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

/** Раздел «Автомобиль»: Движение · Комфорт · Кнопки и голос. */
public final class CarHubFragment extends Fragment implements SearchNavigable {

    private static final String STATE_TAB = "car_hub_tab";
    private static final String[] TAGS = {"car-hub-drive", "car-hub-comfort", "car-hub-buttons"};

    private FlymeSegmentedGroup tabs;
    private int selectedTab = 0;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_car_hub, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        tabs = view.findViewById(R.id.carHubTabs);
        if (savedInstanceState != null) {
            selectedTab = Math.max(0, Math.min(2, savedInstanceState.getInt(STATE_TAB, 0)));
        }
        tabs.check(tabId(selectedTab));
        showTab(selectedTab);
        tabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int tab = checkedId == R.id.carTabComfort ? 1
                    : checkedId == R.id.carTabButtons ? 2 : 0;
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
        int tab = "comfort".equals(target) ? 1 : ("buttons".equals(target) ? 2 : 0);
        selectedTab = tab;
        tabs.check(tabId(tab));
        showTab(tab);
    }

    private int tabId(int tab) {
        if (tab == 1) return R.id.carTabComfort;
        if (tab == 2) return R.id.carTabButtons;
        return R.id.carTabDrive;
    }

    private Fragment createTab(int tab) {
        if (tab == 1) return new CarComfortFragment();
        if (tab == 2) return new SteeringFragment();
        return new CarDriveFragment();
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
            fm.beginTransaction().add(R.id.carHubContent, target, tag).commitNowAllowingStateLoss();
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
        tx.commitAllowingStateLoss();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, selectedTab);
    }
}
