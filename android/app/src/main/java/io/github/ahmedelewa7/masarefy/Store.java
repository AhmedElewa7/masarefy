package io.github.ahmedelewa7.masarefy;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The saved data, in three places:
 * masarefy.json, the live data;
 * history/, the last state of each of the previous days, on the phone only;
 * one backup file the user chose (usually on Drive), rewritten after every change.
 */
final class Store {
    private static final int KEEP = 14;
    private static final Object LOCK = new Object();
    private static final ScheduledExecutorService BACKUP = Executors.newSingleThreadScheduledExecutor();
    private static ScheduledFuture<?> next;
    /** Told on a background thread when a backup finished or failed. */
    static volatile Consumer<String> listener;

    private Store() { }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("app", Context.MODE_PRIVATE);
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "masarefy.json");
    }

    private static File historyDir(Context c) {
        return new File(c.getFilesDir(), "history");
    }

    /** The live data, or null on first run. Throws if it can't be read, so nothing is ever saved over it. */
    static String load(Context c) throws IOException {
        synchronized (LOCK) {
            File f = file(c);
            if (!f.exists() && !new File(f.getPath() + ".bak").exists()) return null;
            return new String(new AtomicFile(f).readFully(), StandardCharsets.UTF_8);
        }
    }

    static boolean save(Context c, String json) {
        synchronized (LOCK) {
            File f = file(c);
            // first save of a new day: keep how the previous day ended
            if (f.exists()) {
                String day = day(f.lastModified());
                if (!day.equals(day(System.currentTimeMillis()))) keep(c, day);
            }
            AtomicFile a = new AtomicFile(f);
            FileOutputStream out = null;
            try {
                out = a.startWrite();
                out.write(json.getBytes(StandardCharsets.UTF_8));
                a.finishWrite(out);
            } catch (IOException e) {
                a.failWrite(out);
                return false;
            }
        }
        prefs(c).edit().putBoolean("dirty", true).apply();
        backup(c, 1500);
        return true;
    }

    private static String day(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms));
    }

    /** Copies the live data into the history under this name. */
    private static void keep(Context c, String name) {
        File dir = historyDir(c);
        dir.mkdirs();
        try {
            String now = load(c);
            if (now == null) return;
            Files.write(new File(dir, name + ".json").toPath(), now.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return; // the history is an extra, saving goes on without it
        }
        String[] all = history(c);
        for (int i = KEEP; i < all.length; i++) new File(dir, all[i] + ".json").delete();
    }

    /** Called right before a restore replaces everything, so the restore can be undone. */
    static void keepBeforeRestore(Context c) {
        synchronized (LOCK) {
            keep(c, new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date()));
        }
    }

    /** Names in the history, newest first. */
    static String[] history(Context c) {
        String[] names = historyDir(c).list((d, n) -> n.endsWith(".json"));
        if (names == null) return new String[0];
        for (int i = 0; i < names.length; i++) names[i] = names[i].substring(0, names[i].length() - 5);
        // a day's file is how the day ended, so it comes after that day's "before a restore" copies
        Arrays.sort(names, (a, b) -> (b + "~").compareTo(a + "~"));
        return names;
    }

    static String readHistory(Context c, String name) throws IOException {
        return new String(Files.readAllBytes(new File(historyDir(c), new File(name).getName() + ".json").toPath()), StandardCharsets.UTF_8);
    }

    /* ---------- the one backup file ---------- */

    static void setBackup(Context c, Uri uri) {
        prefs(c).edit().putString("backup", uri == null ? null : uri.toString())
                .remove("backupAt").remove("backupState").putBoolean("dirty", true).apply();
        backup(c, 0);
    }

    /** Writes the backup file after a short wait, so a burst of changes makes one write. */
    static synchronized void backup(Context context, long delay) {
        Context c = context.getApplicationContext();
        if (prefs(c).getString("backup", null) == null || !prefs(c).getBoolean("dirty", false)) return;
        if (next != null) next.cancel(false);
        next = BACKUP.schedule(() -> write(c), delay, TimeUnit.MILLISECONDS);
    }

    /** For the job: sends the backup if one is still owed, then calls done. */
    static void retry(Context context, Runnable done) {
        Context c = context.getApplicationContext();
        BACKUP.execute(() -> {
            if (prefs(c).getBoolean("dirty", false)) write(c);
            done.run();
        });
    }

    /** OK: written, and there was internet to upload it. WAITING: it will be sent when there is. FAILED: couldn't write. */
    static final String OK = "ok", WAITING = "waiting", FAILED = "failed";

    static String state(Context c) {
        return prefs(c).getString("backupState", OK);
    }

    /** A file on the phone itself needs no internet. Anything else is a cloud app such as Drive. */
    static boolean remote(Uri uri) {
        return pretendRemote || !String.valueOf(uri.getAuthority()).startsWith("com.android.");
    }

    static boolean pretendRemote; // for the tests, which have no Drive account

    private static boolean online(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private static void write(Context c) {
        SharedPreferences p = prefs(c);
        String target = p.getString("backup", null);
        if (target == null) return;
        Uri uri = Uri.parse(target);
        p.edit().putBoolean("dirty", false).apply(); // a save during the write sets it again
        boolean written = false;
        try {
            String json = load(c);
            if (json == null || !json.startsWith("{")) return;
            byte[] data = ("{\"app\":\"masarefy\"," + json.substring(1)).getBytes(StandardCharsets.UTF_8);
            // "wt" empties the file first, or a shorter backup would leave the end of the old one
            try (OutputStream out = c.getContentResolver().openOutputStream(uri, "wt")) {
                out.write(data);
            }
            written = true;
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("masarefy", "backup failed", e);
        }
        boolean online = !remote(uri) || online(c);
        String state = !online ? WAITING : written ? OK : FAILED;
        SharedPreferences.Editor e = p.edit().putString("backupState", state);
        if (state.equals(OK)) e.putLong("backupAt", System.currentTimeMillis());
        else e.putBoolean("dirty", true); // written again once online, whatever the cloud app did with it offline
        e.apply();
        if (!state.equals(OK)) BackupJob.whenOnline(c);
        Consumer<String> l = listener;
        if (l != null) l.accept(state);
    }
}
