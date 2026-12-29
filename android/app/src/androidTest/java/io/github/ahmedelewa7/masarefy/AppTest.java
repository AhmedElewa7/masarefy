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
import androidx.test.uiautomator.BySelector;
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

    @Test public void firstRunThenSharedBackupIsRestoredAndKept() throws Exception {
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

    @Test public void openedByShare() throws Exception {
        open(shareBackup());
        for (int n = 0; n < 20 && !"true".equals(js("!!document.querySelector('#rsok')")); n++) Thread.sleep(250);
        assertEquals("true", js("!!document.querySelector('#rsok')"));
    }

    @Test public void restoreFromFilePicker() throws Exception {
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

    @Test public void backupOpensShareSheet() throws Exception {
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

    @Test public void backButtonClosesSheetThenLeaves() throws Exception {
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
    @Test public void backupFileFollowsEveryChange() throws Exception {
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
        assertEquals(Store.OK, Store.state(app));
        waitJs("document.querySelector('#toast').innerText.includes('اتحدّثت')");

        // no internet: it says so, and the job sends it by itself once the internet is back
        Store.pretendRemote = true;
        try {
            ui.executeShellCommand("cmd connectivity airplane-mode enable");
            Thread.sleep(3000);
            long before = Store.prefs(app).getLong("backupAt", 0);
            js("MasarefyApp.save('" + small + " ')");
            waitJs("document.querySelector('#toast').innerText.includes('مفيش نت')");
            shot("14-offline");
            assertEquals(Store.WAITING, Store.state(app));
            assertEquals(before, Store.prefs(app).getLong("backupAt", 0));
            assertTrue(Store.prefs(app).getBoolean("dirty", false));
            ui.executeShellCommand("cmd connectivity airplane-mode disable");
            for (int n = 0; n < 90 && !Store.OK.equals(Store.state(app)); n++) Thread.sleep(1000);
            assertEquals(Store.OK, Store.state(app));
            assertTrue(Store.prefs(app).getLong("backupAt", 0) > before);
            waitJs("document.querySelector('#toast').innerText.includes('Drive')");
        } finally {
            Store.pretendRemote = false;
            ui.executeShellCommand("cmd connectivity airplane-mode disable");
        }

        // the file is gone: the app says so instead of pretending
        DocumentsContract.deleteDocument(app.getContentResolver(), file);
        js("MasarefyApp.save('" + small + "')");
        for (int n = 0; n < 40 && !Store.FAILED.equals(Store.state(app)); n++) Thread.sleep(250);
        assertEquals(Store.FAILED, Store.state(app));
        waitJs("document.querySelector('#toast').innerText.includes('ماتحدّثتش')");
    }

    private String read(Uri u) throws Exception {
        try (InputStream in = app.getContentResolver().openInputStream(u)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Test public void previousDayIsKeptAndRestoreCanBeUndone() throws Exception {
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

    @Test public void reminderOpensCloseDayAndStaysQuietOnceClosed() throws Exception {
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

    /** A payment due tomorrow: the page hands it over, the morning notification says it once, and opens the list. */
    @Test public void dueDateIsNotifiedOnceTheDayBefore() throws Exception {
        ui.executeShellCommand("pm grant " + app.getPackageName() + " android.permission.POST_NOTIFICATIONS");
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        nm.cancelAll();
        String tomorrow = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(System.currentTimeMillis() + 86_400_000L));
        Files.write(data.toPath(), BACKUP.replace("\"v\":3", "\"v\":3,\"plan\":{\"day\":25,\"core\":4000,\"normal\":1500,\"sadaqa\":0}")
                .replace("\"people\":[]", "\"people\":[{\"id\":\"p1\",\"name\":\"شخص تجربة\",\"opening\":-600,\"due\":\"" + tomorrow + "\"}]")
                .getBytes(StandardCharsets.UTF_8));
        open(new Intent(Intent.ACTION_MAIN));
        waitJs("!!document.querySelector('#bgo')&&document.querySelector('#dgo').innerText.includes('شخص تجربة')");
        shot("15-budget");
        assertTrue(Store.prefs(app).getString("dues", "").contains("شخص تجربة 600"));
        assertTrue(ui.executeShellCommand("dumpsys alarm").contains("masarefy.REMIND_DUES"));

        Intent fire = new Intent(app, Reminder.class).setAction(Reminder.FIRE_DUES);
        app.sendBroadcast(fire);
        for (int n = 0; n < 20 && nm.getActiveNotifications().length == 0; n++) Thread.sleep(250);
        assertEquals(1, nm.getActiveNotifications().length);
        ui.pressHome();
        ui.openNotification();
        UiObject2 note = ui.wait(Until.findObject(By.textContains("شخص تجربة")), 10000);
        assertNotNull(note);
        shot("16-due-notification");
        note.click();
        waitJs("!!document.querySelector('#drm')&&document.querySelector('#panel').innerText.includes('شخص تجربة')");
        shot("17-due");

        nm.cancelAll();
        app.sendBroadcast(fire);
        Thread.sleep(2000);
        assertEquals("said once a day", 0, nm.getActiveNotifications().length);
    }

    /** The app was closed for three days: each one is logged with its own date, and a day that didn't happen can be taken back for good. */
    @Test public void dailyItemCatchesUpAndADayCanBeUndone() throws Exception {
        String last = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(System.currentTimeMillis() - 3 * 86_400_000L));
        Files.write(data.toPath(), BACKUP.replace("\"v\":3", "\"v\":3,\"rec\":[{\"id\":\"r1\",\"freq\":\"1\",\"mode\":\"auto\",\"lastDay\":\"" + last
                + "\",\"tpl\":{\"type\":\"exp\",\"amount\":10,\"fee\":0,\"cat\":\"e1\",\"wallet\":\"w1\",\"note\":\"يومي تجربة\"}}]")
                .getBytes(StandardCharsets.UTF_8));
        open(new Intent(Intent.ACTION_MAIN));
        assertEquals(3, saved().split("يومي تجربة", -1).length - 2); // once in the template
        assertEquals("720", js("bal('w1')"));
        shot("18-daily");
        js("document.querySelector('#chgo').click()");
        waitJs("document.querySelectorAll('[data-chno]').length===3");
        shot("19-daily-check");
        js("document.querySelector('[data-chno]').click()");
        waitJs("document.querySelectorAll('[data-chno]').length===2");
        js("document.querySelector('#chok').click()");
        waitJs("!document.querySelector('#chgo')&&bal('w1')===730");
        activity.finish();
        ins.waitForIdleSync();
        open(new Intent(Intent.ACTION_MAIN));
        assertEquals("the day taken back stays away", "730", js("bal('w1')"));
    }

    private int lockVisibility() {
        int[] v = new int[1];
        ins.runOnMainSync(() -> v[0] = activity.lock.getVisibility());
        return v[0];
    }

    private void launcher() throws Exception {
        ui.executeShellCommand("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "
                + app.getPackageName() + "/" + MainActivity.class.getName());
        Thread.sleep(2000);
    }

    private static final BySelector PIN = By.clazz("android.widget.EditText").focused(true);

    /** The app is covered, and there is a way in: the system prompt, or our button that brings it back. */
    private void passLock(String when) throws Exception {
        assertEquals(when + ": covered", View.VISIBLE, lockVisibility());
        BySelector pin = PIN;
        boolean asked = ui.wait(Until.hasObject(pin), 6000);
        android.util.Log.i("TestRunner", "LOCK " + when + (asked ? ": system prompt" : ": our button"));
        if (!asked) {
            UiObject2 b = ui.findObject(By.pkg(app.getPackageName()).text(app.getString(R.string.unlock)));
            assertNotNull(when + ": a way in", b);
            b.click();
            assertTrue(when + ": the button brings the prompt", ui.wait(Until.hasObject(pin), 10000));
        }
        for (int tries = 0; tries < 2 && lockVisibility() != View.GONE; tries++) {
            if (tries > 0) {
                // the first PIN can land in the phone's own lock screen or in a prompt that is just closing: the way in has to still be there
                android.util.Log.i("TestRunner", "LOCK " + when + ": asked again; keyguard " + app.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()
                        + ", front " + ui.getCurrentPackageName() + ", field " + ui.hasObject(pin) + ", button " + ui.hasObject(By.text(app.getString(R.string.unlock))));
                if (!ui.hasObject(pin)) {
                    UiObject2 b = ui.findObject(By.pkg(app.getPackageName()).text(app.getString(R.string.unlock)));
                    assertNotNull(when + ": still a way in", b);
                    b.click();
                    assertTrue(when + ": the button still brings the prompt", ui.wait(Until.hasObject(pin), 10000));
                }
            }
            ui.executeShellCommand("input text 1234");
            ui.executeShellCommand("input keyevent 66");
            for (int n = 0; n < 40 && lockVisibility() != View.GONE; n++) Thread.sleep(250);
        }
        assertEquals(when + ": open", View.GONE, lockVisibility());
        assertEquals(when + ": in front", app.getPackageName(), ui.getCurrentPackageName());
        assertTrue(when + ": page shows", js("document.body.innerText").contains("750"));
    }

    private void screenOffAndUnlockPhone() throws Exception {
        ui.sleep();
        Thread.sleep(1500);
        ui.wakeUp();
        Thread.sleep(800);
        ui.executeShellCommand("wm dismiss-keyguard");
        Thread.sleep(1000);
        ui.executeShellCommand("input text 1234");
        ui.executeShellCommand("input keyevent 66");
        Thread.sleep(3000);
    }

    @Test public void lockAlwaysHasAWayIn() throws Exception {
        seed();
        ui.executeShellCommand("locksettings set-pin 1234");
        try {
            Store.prefs(app).edit().putBoolean("lock", true).commit();
            Instrumentation.ActivityMonitor m = ins.addMonitor(MainActivity.class.getName(), null, false);
            launcher();
            activity = (MainActivity) ins.waitForMonitorWithTimeout(m, 15000);
            shot("9-lock");
            passLock("first open");

            ui.pressHome();
            launcher();
            assertEquals("back within a minute", View.GONE, lockVisibility());

            MainActivity.grace = -1; // from here every return asks
            ui.pressHome();
            launcher();
            passLock("return");

            ui.pressHome();
            launcher();
            assertTrue("prompt to refuse", ui.wait(Until.hasObject(PIN), 10000));
            // with the keyboard open, the first back only closes the keyboard
            for (int n = 1; n <= 3 && activity.prompt != null; n++) {
                ui.pressBack();
                for (int i = 0; i < 12 && activity.prompt != null; i++) Thread.sleep(250);
                android.util.Log.i("TestRunner", "LOCK back " + n + ": prompt gone " + (activity.prompt == null) + ", field seen " + ui.hasObject(PIN));
            }
            shot("12-prompt-dismissed");
            assertEquals("dismissed", View.VISIBLE, lockVisibility());
            assertNotNull("saying no leaves the button", ui.wait(Until.findObject(
                    By.pkg(app.getPackageName()).text(app.getString(R.string.unlock))), 5000));
            passLock("prompt dismissed");

            ui.pressHome();
            launcher();
            ui.pressHome();
            Thread.sleep(1500);
            launcher();
            launcher();
            passLock("left at the prompt, opened twice");

            ui.pressHome();
            launcher();
            screenOffAndUnlockPhone();
            passLock("screen off at the prompt");

            screenOffAndUnlockPhone();
            passLock("screen off in the app");

            m = ins.addMonitor(MainActivity.class.getName(), null, false);
            MainActivity.grace = 60_000;
            ui.executeShellCommand("cmd uimode night yes");
            Activity dark = ins.waitForMonitorWithTimeout(m, 10000);
            if (dark != null) activity = (MainActivity) dark;
            Thread.sleep(1500);
            shot("13-dark");
            assertEquals("theme change doesn't lock", View.GONE, lockVisibility());
        } catch (Throwable e) {
            shot("0-lock-failure");
            java.io.ByteArrayOutputStream tree = new java.io.ByteArrayOutputStream();
            ui.dumpWindowHierarchy(tree); // the system prompt is black in screenshots
            for (String l : tree.toString("UTF-8").split("<node")) if (l.contains("text=\"") && !l.contains("text=\"\"") || l.contains("EditText"))
                android.util.Log.i("TestRunner", "LOCK sees" + l.substring(0, Math.min(230, l.length())));
            throw e;
        } finally {
            MainActivity.grace = 60_000;
            ui.executeShellCommand("cmd uimode night no");
            ui.executeShellCommand("locksettings clear --old 1234");
        }
    }

    /** Own 750 + invested 500 + owed to me 3000 - owed 400 - my part of the card 2000. The 200 held for someone
     *  and the 1000 of the card that someone else will pay stay out; every line opens its details. */
    @Test public void netWorthLinesOpenTheirDetails() throws Exception {
        String b = BACKUP.replace("\"color\":\"#17a957\"}],\"exp\"", "\"color\":\"#17a957\"},"
                        + "{\"id\":\"w2\",\"name\":\"كارت تجربة\",\"opening\":7000,\"include\":true,\"credit\":true,\"limit\":10000,\"color\":\"#17a957\"},"
                        + "{\"id\":\"w3\",\"name\":\"استثمار تجربة\",\"opening\":500,\"include\":true,\"invest\":true,\"color\":\"#17a957\"}],\"exp\"")
                .replace("\"people\":[]", "\"people\":[{\"id\":\"p1\",\"name\":\"شخص أول\",\"opening\":3000},{\"id\":\"p2\",\"name\":\"شخص تاني\",\"opening\":-400},{\"id\":\"p3\",\"name\":\"شخص تالت\",\"opening\":1000,\"onCard\":true}]")
                .replace("\"tx\":[", "\"tx\":[{\"id\":\"t2\",\"type\":\"ain\",\"amount\":200,\"date\":\"2026-12-21\",\"person\":\"p2\",\"wallet\":\"w1\"},");
        Files.write(data.toPath(), b.getBytes(StandardCharsets.UTF_8));
        open(new Intent(Intent.ACTION_MAIN));
        js("document.querySelector('[data-tab=wallets]').click()");
        assertEquals("\"1850|750|500|3000|400|2000|200|1000\"", js("(n=>[n.net,n.own,n.inv,n.rec,n.pay,n.card,n.amana,n.others].join('|'))(netWorth())"));
        shot("14-net");
        String[][] lines = {{"own", "محفظة تجربة"}, {"inv", "استثمار تجربة"}, {"rec", "شخص أول"}, {"pay", "شخص تاني"}, {"card", "كارت تجربة"}, {"amana", "شخص تاني"}, {"others", "شخص تالت"}};
        for (String[] l : lines) {
            js("document.querySelector('[data-net=" + l[0] + "]').click()");
            waitJs("document.querySelectorAll('#panel .li').length===1&&document.querySelector('#panel .li').innerText.includes('" + l[1] + "')");
            js("document.querySelector('#panel .li').click()");
            waitJs("document.querySelector('#panel h3').innerText.includes('" + l[1] + "')");
            js("masarefyBack()");
        }
    }

    @Test public void widgetAndShortcutOpenNewEntry() throws Exception {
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
}
