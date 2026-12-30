package com.ex2tools.iv.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;

import com.ex2tools.iv.R;

public final class DisplayFragment extends Fragment {

    private static final String TAG_STATUS = "display-status";
    private static final String TAG_WIDGETS = "display-widgets";
    private static final String STATE_TAB = "display_tab";

    private FlymeSegmentedGroup tabs;
    private StatusBarFragment statusFragment;
    private WidgetsFragment widgetsFragment;
    private int selectedTab = 0;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_display, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        tabs = view.findViewById(R.id.displayTabs);
        if (savedInstanceState != null) {
            selectedTab = savedInstanceState.getInt(STATE_TAB, 0);
        }
        androidx.fragment.app.FragmentManager fm = getChildFragmentManager();
        statusFragment = (StatusBarFragment) fm.findFragmentByTag(TAG_STATUS);
        widgetsFragment = (WidgetsFragment) fm.findFragmentByTag(TAG_WIDGETS);
        FragmentTransaction tx = fm.beginTransaction();
        boolean changed = false;
        if (statusFragment == null) {
            statusFragment = new StatusBarFragment();
            tx.add(R.id.displayContent, statusFragment, TAG_STATUS);
            changed = true;
        }
        if (widgetsFragment == null) {
            widgetsFragment = new WidgetsFragment();
            tx.add(R.id.displayContent, widgetsFragment, TAG_WIDGETS);
            changed = true;
        }
        if (changed) tx.commitNowAllowingStateLoss();

        tabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.displayTabStatus) selectedTab = 0;
            else if (checkedId == R.id.displayTabOverlay) selectedTab = 1;
            else selectedTab = 2;
            applyTab();
        });
        int id = selectedTab == 0 ? R.id.displayTabStatus
                : selectedTab == 1 ? R.id.displayTabOverlay : R.id.displayTabAppWidget;
        tabs.check(id);
        applyTab();
    }

    private void applyTab() {
        if (!isAdded() || statusFragment == null || widgetsFragment == null) return;
        FragmentTransaction tx = getChildFragmentManager().beginTransaction();
        if (selectedTab == 0) {
            tx.show(statusFragment);
            tx.hide(widgetsFragment);
        } else {
            tx.hide(statusFragment);
            tx.show(widgetsFragment);
        }
        // Pause the hidden tab so its live preview ticks and listeners stop.
        tx.setMaxLifecycle(statusFragment,
                selectedTab == 0 ? Lifecycle.State.RESUMED : Lifecycle.State.STARTED);
        tx.setMaxLifecycle(widgetsFragment,
                selectedTab == 0 ? Lifecycle.State.STARTED : Lifecycle.State.RESUMED);
        tx.commitAllowingStateLoss();
        if (selectedTab != 0) {
            widgetsFragment.showSection(selectedTab == 1);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, selectedTab);
    }
}
