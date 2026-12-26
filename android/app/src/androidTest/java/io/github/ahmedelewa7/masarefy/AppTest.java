package io.github.ahmedelewa7.masarefy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.view.View;
import android.provider.DocumentsContract;
import android.app.NotificationManager;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Runs the real app on a device with made-up data. */
@RunWith(AndroidJUnit4.class)
public class AppTest {
    private static final String BACKUP = "{\"app\":\"masarefy\",\"settings\":{\"wallets\":[{\"id\":\"w1\",\"name\":\"محفظة تجربة\",\"opening\":1000,\"include\":true,\"color\":\"#17a957\"}],"
            + "\"exp\":[{\"id\":\"e1\",\"name\":\"الغذاء\",\"pri\":\"أساسي\",\"subs\":[],\"det\":{},\"budget\":0,\"color\":\"#17a957\"}],\"inc\":[],\"people\":[],\"jam\":[],\"v\":3},"
            + "\"tx\":[{\"id\":\"t1\",\"type\":\"exp\",\"amount\":250,\"date\":\"2026-12-20\",\"cat\":\"e1\",\"wallet\":\"w1\"}]}";

    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final Context app = ins.getTargetContext();
    private final UiDevice ui = UiDevice.getInstance(ins);
    private final File data = new File(app.getFilesDir(), "masarefy.json");
    private MainActivity activity;

    @Before public void clean() {
        data.delete();
        Store.prefs(app).edit().clear().commit();
        File[] old = new File(app.getFilesDir(), "history").listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    @After public void close() {
        if (activity != null) activity.finish();
        ins.waitForIdleSync();
    }

    private void open(Intent i) throws Exception {
        activity = (MainActivity) ins.startActivitySync(i.setClass(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        for (int n = 0; n < 60 && !"true".equals(js("!!window.masarefyBack")); n++) Thread.sleep(500);
        assertEquals("true", js("!!window.masarefyBack"));
    }

    private Intent shareBackup() throws Exception {
        return new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, ShareProvider.write(app, "b.txt", BACKUP));
    }

    private String js(String code) throws Exception {
        String[] out = new String[1];
        CountDownLatch done = new CountDownLatch(1);
        ins.runOnMainSync(() -> activity.web.evaluateJavascript(code, v -> { out[0] = v; done.countDown(); }));
        assertTrue(done.await(20, TimeUnit.SECONDS));
        return out[0];
    }

    private void waitJs(String code) throws Exception {
        for (int n = 0; n < 40 && !"true".equals(js(code)); n++) Thread.sleep(250);
        assertEquals(code, "true", js(code));
    }

    private void seed() throws Exception {
        Files.write(data.toPath(), BACKUP.getBytes(StandardCharsets.UTF_8));
    }

    private void shot(String name) throws Exception {
        Thread.sleep(1200);
        ui.executeShellCommand("mkdir -p /sdcard/shots");
        ui.executeShellCommand("screencap -p /sdcard/shots/" + name + ".png");
    }

    private String saved() throws Exception {
        Thread.sleep(500);
        return new String(Files.readAllBytes(data.toPath()), StandardCharsets.UTF_8);
    }

    @org.junit.Ignore @Test public void firstRunThenSharedBackupIsRestoredAndKept() throws Exception {
        open(new Intent());
        shot("1-first-run");
        assertEquals("true", js("[...document.fonts].filter(f=>f.status==='loaded').length>=4"));

        // share into the running app: it asks first
        app.startActivity(shareBackup().setClass(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        for (int n = 0; n < 40 && !"true".equals(js("!!document.querySelector('#rsok')")); n++) Thread.sleep(250);
        shot("2-confirm");
        assertFalse(saved().contains("محفظة تجربة"));
        js("document.querySelector('#rsok').click()");
        assertTrue(saved().contains("محفظة تجربة"));
        shot("3-restored");

        // the data is still there after the app is closed and opened again
        activity.finish();
        ins.waitForIdleSync();
        open(new Intent());
        assertTrue(js("document.body.innerText").contains("750"));
    }

    @org.junit.Ignore @Test public void openedByShare() throws Exception {
        open(shareBackup());
        for (int n = 0; n < 20 && !"true".equals(js("!!document.querySelector('#rsok')")); n++) Thread.sleep(250);
        assertEquals("true", js("!!document.querySelector('#rsok')"));
    }

    @org.junit.Ignore @Test public void restoreFromFilePicker() throws Exception {
        Uri file = ShareProvider.write(app, "b.txt", BACKUP);
        IntentFilter f = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        f.addCategory(Intent.CATEGORY_OPENABLE);
        f.addDataType("*/*");
        Instrumentation.ActivityMonitor m = new Instrumentation.ActivityMonitor(f,
                new Instrumentation.ActivityResult(Activity.RESULT_OK, new Intent().setData(file)), true);
        ins.addMonitor(m);
        open(new Intent());
        UiObject2 b = ui.wait(Until.findObject(By.textContains("استرجاع نسخة")), 15000);
        assertNotNull(b);
        b.click();
        waitJs("!!document.querySelector('#rsok')");
        ins.removeMonitor(m);
        js("document.querySelector('#rsok').click()");
        assertEquals(1, m.getHits());
        assertTrue(saved().contains("محفظة تجربة"));
    }

    @org.junit.Ignore @Test public void backupOpensShareSheet() throws Exception {
        Files.write(data.toPath(), BACKUP.getBytes(StandardCharsets.UTF_8));
        open(new Intent());
        js("document.querySelector('[data-tab=more]').click();document.querySelector('#bak').click()");
        shot("4-share");
        File[] out = new File(app.getCacheDir(), "shared").listFiles();
        assertNotNull(out);
        assertEquals(1, out.length);
        assertTrue(out[0].getName().startsWith("masarefy-backup-"));
        assertTrue(new String(Files.readAllBytes(out[0].toPath()), StandardCharsets.UTF_8).contains("محفظة تجربة"));
        // nothing was picked yet, so the app must not say a backup was made
        assertFalse(saved().contains("lastBackup\":\"20"));
        ui.pressBack();
    }

    @org.junit.Ignore @Test public void backButtonClosesSheetThenLeaves() throws Exception {
        open(new Intent());
        js("document.querySelector('#fab').click()");
        shot("5-add");
        assertEquals("true", js("document.querySelector('#sheet').classList.contains('open')"));
        ui.pressBack();
        Thread.sleep(800);
        assertEquals("false", js("document.querySelector('#sheet').classList.contains('open')"));
        assertEquals(app.getPackageName(), ui.getCurrentPackageName());
        ui.pressBack();
        Thread.sleep(1500);
        assertFalse(app.getPackageName().equals(ui.getCurrentPackageName()));
    }

    /** Uses the phone's real file picker to choose the backup file, then checks every change reaches it. */
    @org.junit.Ignore @Test public void backupFileFollowsEveryChange() throws Exception {
        seed();
        open(new Intent());
        String name = "backup-test-" + System.currentTimeMillis() + ".txt";
        js("MasarefyApp.chooseBackup('" + name + "')");
        UiObject2 save = ui.wait(Until.findObject(By.text(Pattern.compile("save", Pattern.CASE_INSENSITIVE)).enabled(true)), 20000);
        assertNotNull(save);
        shot("6-picker");
        save.click();
        for (int n = 0; n < 60 && Store.prefs(app).getLong("backupAt", 0) == 0; n++) Thread.sleep(250);
        Uri file = Uri.parse(Store.prefs(app).getString("backup", ""));
        String first = read(file);
        assertTrue(first.startsWith("{\"app\":\"masarefy\","));
        assertEquals(1, new JSONObject(first).getJSONArray("tx").length());

        // a much shorter save must replace the whole file, with nothing left of the longer one
        String small = "{\"settings\":{\"wallets\":[]},\"tx\":[]}";
        js("MasarefyApp.save('" + small + "')");
        for (int n = 0; n < 40 && read(file).length() >= first.length(); n++) Thread.sleep(250);
        assertEquals("{\"app\":\"masarefy\"," + small.substring(1), read(file));
        assertTrue(Store.prefs(app).getBoolean("backupOk", false));

        // the file is gone: the app says so instead of pretending
        DocumentsContract.deleteDocument(app.getContentResolver(), file);
        js("MasarefyApp.save('" + small + "')");
        for (int n = 0; n < 40 && Store.prefs(app).getBoolean("backupOk", true); n++) Thread.sleep(250);
        assertFalse(Store.prefs(app).getBoolean("backupOk", true));
    }

    private String read(Uri u) throws Exception {
        try (InputStream in = app.getContentResolver().openInputStream(u)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @org.junit.Ignore @Test public void previousDayIsKeptAndRestoreCanBeUndone() throws Exception {
        seed();
        assertTrue(data.setLastModified(System.currentTimeMillis() - 86400000L));
        assertTrue(Store.save(app, "{\"settings\":{\"wallets\":[]},\"tx\":[]}"));
        assertEquals(1, Store.history(app).length);
        assertEquals(BACKUP, Store.readHistory(app, Store.history(app)[0]));
        Store.keepBeforeRestore(app);
        assertEquals(2, Store.history(app).length);
        assertTrue(Store.history(app)[0].contains("_"));
        for (int n = 0; n < 20; n++) {
            data.setLastModified(System.currentTimeMillis() - (n + 2) * 86400000L);
            Store.save(app, BACKUP);
        }
        assertEquals(14, Store.history(app).length);
    }

    @org.junit.Ignore @Test public void reminderOpensCloseDayAndStaysQuietOnceClosed() throws Exception {
        ui.executeShellCommand("pm grant " + app.getPackageName() + " android.permission.POST_NOTIFICATIONS");
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        nm.cancelAll();
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        Files.write(data.toPath(), BACKUP.replace("\"v\":3", "\"v\":3,\"lastClose\":\"" + today + "\"").getBytes(StandardCharsets.UTF_8));
        Store.prefs(app).edit().putString("reminder", "22:00").commit();
        Intent fire = new Intent(app, Reminder.class).setAction(Reminder.FIRE);
        app.sendBroadcast(fire);
        Thread.sleep(2000);
        assertEquals(0, nm.getActiveNotifications().length);
        assertTrue(ui.executeShellCommand("dumpsys alarm").contains("masarefy.REMIND"));

        seed();
        app.sendBroadcast(fire);
        for (int n = 0; n < 20 && nm.getActiveNotifications().length == 0; n++) Thread.sleep(250);
        assertEquals(1, nm.getActiveNotifications().length);
        ui.openNotification();
        shot("7-notification");
        Instrumentation.ActivityMonitor m = ins.addMonitor(MainActivity.class.getName(), null, false);
        ui.wait(Until.findObject(By.textContains("قفلة اليوم")), 10000).click();
        activity = (MainActivity) ins.waitForMonitorWithTimeout(m, 15000);
        assertNotNull(activity);
        waitJs("!!document.querySelector('#panel h3')&&document.querySelector('#panel h3').innerText.includes('قفلة اليوم')");
        shot("8-close-day");
    }

    @org.junit.Ignore @Test public void lockHidesThePageUntilThePin() throws Exception {
        seed();
        ui.executeShellCommand("locksettings set-pin 1234");
        try {
            Store.prefs(app).edit().putBoolean("lock", true).commit();
            activity = (MainActivity) ins.startActivitySync(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Thread.sleep(3000);
            assertEquals(View.INVISIBLE, activity.web.getVisibility());
            shot("9-lock");
            ui.executeShellCommand("input text 1234");
            ui.executeShellCommand("input keyevent 66");
            for (int n = 0; n < 40 && activity.web.getVisibility() != View.VISIBLE; n++) Thread.sleep(250);
            assertEquals(View.VISIBLE, activity.web.getVisibility());
        } finally {
            ui.executeShellCommand("locksettings clear --old 1234");
        }
    }

    @org.junit.Ignore @Test public void widgetAndShortcutOpenNewEntry() throws Exception {
        seed();
        open(new Intent(MainActivity.ADD));
        waitJs("!!document.querySelector('#panel h3')&&document.querySelector('#panel h3').innerText.includes('عملية جديدة')");
        js("masarefyBack();document.querySelector('[data-tab=more]').click();document.querySelector('#n-bk').scrollIntoView()");
        shot("10-more");
        js("MasarefyApp.addWidget()");
        Thread.sleep(2000);
        shot("11-widget");
        ui.pressBack();
    }

    private void state(String when) throws Exception {
        for (int n = 0; n < 5; n++) {
            Thread.sleep(900);
            Object[] v = new Object[4];
            ins.runOnMainSync(() -> {
                try {
                    java.lang.reflect.Field a = MainActivity.class.getDeclaredField("asking"), u = MainActivity.class.getDeclaredField("unlocked");
                    a.setAccessible(true); u.setAccessible(true);
                    v[0] = activity.web.getVisibility(); v[1] = a.get(activity); v[2] = u.get(activity); v[3] = activity.isDestroyed();
                } catch (Exception e) { v[0] = e; }
            });
            android.util.Log.i("TestRunner", "LOCKSTATE " + when + " web=" + v[0] + " asking=" + v[1] + " unlocked=" + v[2] + " destroyed=" + v[3]
                    + " front=" + ui.executeShellCommand("dumpsys activity activities").replaceAll("(?s).*?topResumedActivity=(\\S+ \\S+ \\S+).*", "$1"));
        }
    }

    private void launcher() throws Exception {
        ui.executeShellCommand("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n io.github.ahmedelewa7.masarefy/.MainActivity");
    }

    private void pin() throws Exception {
        ui.executeShellCommand("input text 1234");
        ui.executeShellCommand("input keyevent 66");
    }

    @Test public void lockRepro() throws Exception {
        seed();
        ui.executeShellCommand("locksettings set-pin 1234");
        try {
            Store.prefs(app).edit().putBoolean("lock", true).commit();
            Instrumentation.ActivityMonitor m = ins.addMonitor(MainActivity.class.getName(), null, false);
            launcher();
            activity = (MainActivity) ins.waitForMonitorWithTimeout(m, 15000);
            state("A0 first");
            ui.pressBack(); state("A1 back");
            launcher(); state("A2 reopened"); pin(); state("A3 pin");
            Thread.sleep(500);
            ui.pressHome(); Thread.sleep(62000);
            launcher(); state("B0 after a minute");
            ui.pressHome(); Thread.sleep(1500); launcher(); state("B1 home at prompt, reopened"); launcher(); state("B2 again"); pin(); state("B3 pin");
            ui.pressHome(); Thread.sleep(62000);
            launcher(); state("C0 after a minute");
            ui.sleep(); Thread.sleep(1500); ui.wakeUp(); Thread.sleep(800);
            ui.executeShellCommand("wm dismiss-keyguard"); Thread.sleep(800); pin(); state("C1 screen off at prompt, phone unlocked"); pin(); state("C2 pin");
            ui.sleep(); Thread.sleep(62000); ui.wakeUp(); Thread.sleep(800);
            ui.executeShellCommand("wm dismiss-keyguard"); Thread.sleep(800); pin(); state("D1 screen off in app, phone unlocked"); pin(); state("D2 pin");
            ui.executeShellCommand("cmd uimode night yes"); state("E night");
            ui.pressHome(); Thread.sleep(62000); launcher(); Thread.sleep(1500); ui.executeShellCommand("cmd uimode night no"); state("F1 theme change at prompt"); pin(); state("F2 pin");
        } finally {
            ui.executeShellCommand("locksettings clear --old 1234");
        }
    }
}
