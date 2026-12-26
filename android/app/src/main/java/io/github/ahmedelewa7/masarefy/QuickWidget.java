package io.github.ahmedelewa7.masarefy;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.widget.RemoteViews;

/** Home screen buttons: log an expense, close the day. Shows no amounts, so nothing private is on the screen. */
public class QuickWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setOnClickPendingIntent(R.id.add, MainActivity.open(c, MainActivity.ADD));
        v.setOnClickPendingIntent(R.id.close, MainActivity.open(c, MainActivity.CLOSE_DAY));
        m.updateAppWidget(ids, v);
    }
}
