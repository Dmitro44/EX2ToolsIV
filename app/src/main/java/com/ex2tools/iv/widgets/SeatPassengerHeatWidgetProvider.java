package com.ex2tools.iv.widgets;

import android.content.Context;
import android.widget.RemoteViews;

public final class SeatPassengerHeatWidgetProvider extends BaseWidgetProvider {
    @Override
    protected RemoteViews build(Context context) {
        return WidgetsRenderer.seatPassenger(context, WidgetsCommon.readSeatHeat(4));
    }
}
