package com.ex2tools.iv.widgets;

import android.content.Context;
import android.widget.RemoteViews;

/** AppWidget «Профили»: переключение профилей водителей. */
public final class ProfilesWidgetProvider extends BaseWidgetProvider {

    @Override
    protected RemoteViews build(Context context) {
        return WidgetsRenderer.profiles(context);
    }
}
