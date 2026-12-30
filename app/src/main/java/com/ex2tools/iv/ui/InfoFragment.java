package com.ex2tools.iv.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.R;

public final class InfoFragment extends Fragment {

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_info, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        TextView version = view.findViewById(R.id.infoVersion);
        String ver = "0.8.0";
        try {
            Context c = requireContext();
            ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        version.setText(getString(R.string.info_version, ver));

        // Скрытый вход в локальный веб-интерфейс (PWA): 5 нажатий по логотипу.
        View logo = view.findViewById(R.id.infoLogo);
        logo.setOnClickListener(new View.OnClickListener() {
            private int taps;
            private long firstTapAt;

            @Override
            public void onClick(View v) {
                long now = android.os.SystemClock.uptimeMillis();
                if (taps == 0 || now - firstTapAt > 3000L) {
                    taps = 0;
                    firstTapAt = now;
                }
                taps++;
                if (taps >= 5) {
                    taps = 0;
                    firstTapAt = 0L;
                    if (isAdded()) {
                        try {
                            com.ex2tools.iv.LogStore.add(requireContext(), "web ui dialog open");
                            WebUiDialog.show(requireContext());
                        } catch (Throwable t) {
                            com.ex2tools.iv.LogStore.add(requireContext(),
                                    "web ui dialog open failed: " + android.util.Log.getStackTraceString(t));
                        }
                    }
                }
            }
        });
    }
}
