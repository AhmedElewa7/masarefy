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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
        assertEquals("true", js("document.fonts.check('16px \"IBM Plex Sans Arabic\"')&&[...document.fonts].some(f=>f.status==='loaded')"));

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
        for (int n = 0; n < 40 && !saved().contains("محفظة تجربة"); n++) Thread.sleep(250);
        ins.removeMonitor(m);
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
}
