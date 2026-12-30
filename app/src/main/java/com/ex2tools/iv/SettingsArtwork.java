package com.ex2tools.iv;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.google.android.material.button.MaterialButton;

/** Read the matching day/night illustration from the system settings package, if installed. */
final class SettingsArtwork {
    private static final String SETTINGS = "com.flyme.auto.settings";
    private Resources resources;
    private boolean resolved;

    Drawable forSection(Context context, String section, int tab) {
        if ("overview".equals(section) || "info".equals(section)) {
            return context.getDrawable(R.drawable.hero_overview);
        }
        String name = switch (section) {
            case "car" -> tab == 0 ? "bg_car_driving" : "bg_car_control";
            case "interface" -> tab == 2 ? "bg_display" : null;
            case "journey" -> tab == 2 ? "bg_car_adas" : null;
            case "system" -> tab == 1 ? "bg_display" : null;
            case "climate", "sounds" -> "bg_sound";
            default -> null;
        };
        if (name != null) {
            Drawable illustration = systemDrawable(context, name);
            if (illustration != null) return illustration;
            if ("bg_sound".equals(name)) return context.getDrawable(R.drawable.hero_sounds);
            if ("bg_display".equals(name)) return context.getDrawable(R.drawable.hero_settings);
        }
        return new ColorDrawable(context.getColor(R.color.flyme_window_background));
    }

    void bindDriveIcons(View group) {
        // GeelyAutoSettings on EX2 uses the extend_range selector for the circular ECO badge.
        bindIcon(group.findViewById(R.id.driveEco), "seletor_drive_mode_extend_range");
        bindIcon(group.findViewById(R.id.driveComfort), "seletor_drive_mode_comfort");
        bindIcon(group.findViewById(R.id.driveSport), "seletor_drive_mode_performance");
    }

    private void bindIcon(MaterialButton button, String selector) {
        Drawable icon = systemDrawable(button.getContext(), selector);
        if (icon == null) return; // Keep the bundled XML icon on other firmware.
        button.setIconTint(null);
        button.setIcon(icon);
    }

    private Drawable systemDrawable(Context context, String name) {
        try {
            if (!resolved) {
                resolved = true;
                ApplicationInfo app = context.getPackageManager().getApplicationInfo(SETTINGS, 0);
                if ((app.flags & ApplicationInfo.FLAG_SYSTEM) == 0) return null;
                // Resources only. Respect the app theme even when it overrides system night mode.
                Configuration override = new Configuration();
                override.uiMode = context.getResources().getConfiguration().uiMode;
                resources = context.createPackageContext(SETTINGS, 0)
                        .createConfigurationContext(override).getResources();
            }
            if (resources == null) return null;
            int id = resources.getIdentifier(name, "drawable", SETTINGS);
            return id == 0 ? null : resources.getDrawable(id, null);
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException
                 | SecurityException ignored) {
            return null;
        }
    }
}
