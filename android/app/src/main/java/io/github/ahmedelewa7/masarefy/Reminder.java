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
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** The nightly «قفلة اليوم» notification, and the morning one for payment dates and the monthly report. Set again after a restart, an update or a clock change. */
public class Reminder extends BroadcastReceiver {
    static final String FIRE = "io.github.ahmedelewa7.masarefy.REMIND";
    static final String FIRE_DUES = "io.github.ahmedelewa7.masarefy.REMIND_DUES";
    private static final String CHANNEL = "close", DUES = "dues";
    private static final int MORNING = 10;

    /** Sets the next alarms, or clears those with nothing to say. */
    static void schedule(Context c) {
        String time = Store.prefs(c).getString("reminder", "");
        boolean on = time.matches("\\d\\d:\\d\\d");
        alarm(c, FIRE, on, on ? Integer.parseInt(time.substring(0, 2)) : 0, on ? Integer.parseInt(time.substring(3)) : 0);
        alarm(c, FIRE_DUES, Store.prefs(c).getString("dues", "[]").length() > 2, MORNING, 0);
    }

    private static void alarm(Context c, String action, boolean on, int hour, int minute) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, Reminder.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (!on) {
            am.cancel(pi);
            return;
        }
        Calendar at = Calendar.getInstance();
        at.set(Calendar.HOUR_OF_DAY, hour);
        at.set(Calendar.MINUTE, minute);
        at.set(Calendar.SECOND, 0);
        at.set(Calendar.MILLISECOND, 0);
        if (at.getTimeInMillis() <= System.currentTimeMillis()) at.add(Calendar.DATE, 1);
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.getTimeInMillis(), pi);
    }

    @Override public void onReceive(Context c, Intent i) {
        if (FIRE.equals(i.getAction())) show(c);
        // also after a restart, in case the phone was off in the morning
        if (FIRE_DUES.equals(i.getAction()) || Calendar.getInstance().get(Calendar.HOUR_OF_DAY) >= MORNING) showDues(c);
        schedule(c);
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    /** What the page asked to say today, once. */
    private static void showDues(Context c) {
        String today = today();
        if (today.equals(Store.prefs(c).getString("duesShown", ""))) return;
        try {
            JSONArray a = new JSONArray(Store.prefs(c).getString("dues", "[]"));
            for (int k = 0; k < a.length(); k++) {
                JSONObject o = a.getJSONObject(k);
                if (!today.equals(o.getString("d"))) continue;
                boolean report = "report".equals(o.optString("o"));
                notify(c, report ? 3 : 2, DUES, R.string.dues, o.getString("t"), o.getString("x"), report ? MainActivity.REPORT : MainActivity.DUE);
            }
        } catch (JSONException e) {
            return; // the page writes this list again the next time the app opens
        }
        Store.prefs(c).edit().putString("duesShown", today).apply();
    }

    private static void show(Context c) {
        String today = today();
        int n = 0;
        try {
            JSONObject d = new JSONObject(Store.load(c));
            if (today.equals(d.getJSONObject("settings").optString("lastClose"))) return; // already closed today
            JSONArray tx = d.getJSONArray("tx");
            for (int k = 0; k < tx.length(); k++) if (today.equals(tx.getJSONObject(k).optString("date"))) n++;
        } catch (Exception e) {
            // no data yet, or not readable: remind without the count
        }
        notify(c, 1, CHANNEL, R.string.close_day, c.getString(R.string.close_day) + " 🌙",
                n == 0 ? c.getString(R.string.remind_none) : c.getString(R.string.remind_some, n), MainActivity.CLOSE_DAY);
    }

    private static void notify(Context c, int id, String channel, int channelName, String title, String text, String opens) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(channel, c.getString(channelName), NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(id, new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_mono)
                .setColor(c.getColor(R.color.green))
                .setContentTitle(title)
                .setContentText(text.replace('\n', '،'))
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(MainActivity.open(c, opens))
                .setAutoCancel(true)
                .build());
    }
}
