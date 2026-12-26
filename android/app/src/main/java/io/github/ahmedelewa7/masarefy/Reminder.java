package io.github.ahmedelewa7.masarefy;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** The nightly «قفلة اليوم» notification. Also set again after a restart, an update or a clock change. */
public class Reminder extends BroadcastReceiver {
    static final String FIRE = "io.github.ahmedelewa7.masarefy.REMIND";
    private static final String CHANNEL = "close";

    /** Sets the next alarm from the saved "HH:mm", or clears it when there is none. */
    static void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, Reminder.class).setAction(FIRE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String time = Store.prefs(c).getString("reminder", "");
        if (!time.matches("\\d\\d:\\d\\d")) {
            am.cancel(pi);
            return;
        }
        Calendar at = Calendar.getInstance();
        at.set(Calendar.HOUR_OF_DAY, Integer.parseInt(time.substring(0, 2)));
        at.set(Calendar.MINUTE, Integer.parseInt(time.substring(3)));
        at.set(Calendar.SECOND, 0);
        at.set(Calendar.MILLISECOND, 0);
        if (at.getTimeInMillis() <= System.currentTimeMillis()) at.add(Calendar.DATE, 1);
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.getTimeInMillis(), pi);
    }

    @Override public void onReceive(Context c, Intent i) {
        if (FIRE.equals(i.getAction())) show(c);
        schedule(c);
    }

    private static void show(Context c) {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        int n = 0;
        try {
            JSONObject d = new JSONObject(Store.load(c));
            if (today.equals(d.getJSONObject("settings").optString("lastClose"))) return; // already closed today
            JSONArray tx = d.getJSONArray("tx");
            for (int k = 0; k < tx.length(); k++) if (today.equals(tx.getJSONObject(k).optString("date"))) n++;
        } catch (Exception e) {
            // no data yet, or not readable: remind without the count
        }
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.close_day), NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(1, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_mono)
                .setColor(c.getColor(R.color.green))
                .setContentTitle(c.getString(R.string.close_day) + " 🌙")
                .setContentText(n == 0 ? c.getString(R.string.remind_none) : c.getString(R.string.remind_some, n))
                .setContentIntent(MainActivity.open(c, MainActivity.CLOSE_DAY))
                .setAutoCancel(true)
                .build());
    }
}
