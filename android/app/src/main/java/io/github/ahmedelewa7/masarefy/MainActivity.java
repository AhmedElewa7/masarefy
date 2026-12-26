package io.github.ahmedelewa7.masarefy;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

/** Shows index.html from the app's own files and gives it storage, sharing and restore. */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String SHARED = "io.github.ahmedelewa7.masarefy.SHARED";
    static final String ADD = "io.github.ahmedelewa7.masarefy.ADD";
    static final String CLOSE_DAY = "io.github.ahmedelewa7.masarefy.CLOSE_DAY";
    static final String DUE = "io.github.ahmedelewa7.masarefy.DUE";
    static final String REPORT = "io.github.ahmedelewa7.masarefy.REPORT";
    private static final int PICK = 1, BACKUP = 2, UNLOCK = 3, SET_LOCK = 4, NOTIFY = 5;
    /** Coming back within a minute doesn't ask to unlock again. */
    static long grace = 60_000;
    private static final int MAX_IMPORT = 20 * 1024 * 1024;

    WebView web;
    private ValueCallback<Uri[]> picker;
    private volatile String pendingImport, pendingOpen;
    View lock;

    private final BroadcastReceiver sharedReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            js("window.masarefyShared&&masarefyShared()");
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // status bar strip, page, then the navigation bar strip in the colour of the tab bar
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bar));
        View top = new View(this);
        top.setBackgroundColor(getColor(R.color.page));
        root.addView(top, new LinearLayout.LayoutParams(-1, 0));
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.page));
        FrameLayout page = new FrameLayout(this);
        page.addView(web);
        lock = lockScreen();
        page.addView(lock);
        root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 35) {
            // Android 15+ draws apps behind the system bars and the keyboard
            root.setOnApplyWindowInsetsListener((v, in) -> {
                Insets b = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(b.left, 0, b.right, b.bottom);
                top.getLayoutParams().height = b.top;
                top.requestLayout();
                return WindowInsets.CONSUMED;
            });
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "MasarefyApp");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());

        IntentFilter f = new IntentFilter(SHARED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(sharedReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(sharedReceiver, f);

        if (state == null) readIntent(getIntent());
        Reminder.schedule(this);
        web.loadUrl("https://" + HOST + "/index.html");
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readIntent(intent);
        js("window.masarefyImport&&masarefyImport()");
    }

    @Override protected void onStart() {
        super.onStart();
        Store.listener = state -> runOnUiThread(() -> {
            changed();
            if (!isDestroyed()) js("window.masarefyBackup&&masarefyBackup('" + state + "')");
        });
        Store.backup(this, 0); // anything that didn't reach the backup file last time
    }

    @Override protected void onStop() {
        super.onStop();
        if (refused) asked = refused = false;
        Store.backup(this, 0);
    }

    @Override protected void onResume() {
        super.onResume();
        web.onResume();
        applyLock();
    }

    @Override protected void onPause() {
        if (unlocked) leftAt = SystemClock.elapsedRealtime();
        if (prompt == null && !refused) asked = false; // ask by itself again next time
        web.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(sharedReceiver);
        ((FrameLayout) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }

    /** Back closes the open sheet, then returns to the home tab, then leaves the app. */
    @Override public void onBackPressed() {
        if (lock.getVisibility() == View.VISIBLE) {
            moveTaskToBack(true);
            return;
        }
        web.evaluateJavascript("!!(window.masarefyBack&&masarefyBack())", handled -> {
            if (!"true".equals(handled)) moveTaskToBack(true);
        });
    }

    /** Tells the page that something it shows about the app (backup, reminder, lock) changed. */
    private void changed() {
        if (!isDestroyed()) js("window.masarefyStatus&&masarefyStatus()");
    }

    /** For the notification and the widget: opens the app on "add" or "close the day". */
    static PendingIntent open(Context c, String action) {
        return PendingIntent.getActivity(c, 0, new Intent(action).setClass(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /* ---------- lock ---------- */

    // Kept for the whole process, so a rebuilt activity (theme change, low memory) doesn't ask again.
    private static boolean unlocked;
    private static long leftAt;

    volatile CancellationSignal prompt;
    private boolean asked, refused;

    /** An opaque cover with a button, so there is always a way in even if the system prompt never shows or never answers. */
    private View lockScreen() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setBackgroundColor(getColor(R.color.page));
        v.setClickable(true);
        v.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        float dp = getResources().getDisplayMetrics().density;
        TextView t = new TextView(this);
        t.setText(R.string.locked);
        t.setTextColor(getColor(R.color.ink));
        t.setTextSize(20);
        v.addView(t, new LinearLayout.LayoutParams(-2, -2));
        TextView b = new TextView(this);
        b.setText(R.string.unlock);
        b.setTextColor(0xffffffff);
        b.setTextSize(17);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundResource(R.drawable.widget_add);
        b.setOnClickListener(x -> {
            if (prompt == null) {
                unlock();
                return;
            }
            // a prompt that got lost: the system needs a moment to close it before it takes a new one
            CancellationSignal lost = prompt;
            prompt = null;
            lost.cancel();
            x.postDelayed(() -> {
                if (prompt == null && lock.getVisibility() == View.VISIBLE) unlock();
            }, 500);
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams((int) (220 * dp), (int) (56 * dp));
        p.topMargin = (int) (24 * dp);
        v.addView(b, p);
        return v;
    }

    private void applyLock() {
        boolean on = Store.prefs(this).getBoolean("lock", false);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!on);
        if (leftAt != 0 && SystemClock.elapsedRealtime() - leftAt > grace) unlocked = false;
        // no screen lock on the phone any more: there is nothing to ask for
        boolean locked = on && !unlocked && getSystemService(KeyguardManager.class).isDeviceSecure();
        lock.setVisibility(locked ? View.VISIBLE : View.GONE);
        web.setImportantForAccessibility(locked ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (locked && !asked) unlock();
    }

    private void unlock() {
        asked = true;
        confirm(UNLOCK, () -> {
            unlocked = true;
            leftAt = 0;
            applyLock();
        });
    }

    /** Asks for the phone's own fingerprint, face or PIN. Nothing happens if the user says no. */
    private void confirm(int code, Runnable ok) {
        if (Build.VERSION.SDK_INT < 30) {
            Intent ask = getSystemService(KeyguardManager.class).createConfirmDeviceCredentialIntent(getString(R.string.unlock), null);
            confirmed = ok;
            if (ask != null) startActivityForResult(ask, code);
            return;
        }
        if (prompt != null) prompt.cancel(); // the settings page asking while an old prompt is lost
        CancellationSignal mine = prompt = new CancellationSignal();
        new BiometricPrompt.Builder(this)
                .setTitle(getString(R.string.unlock))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .setConfirmationRequired(false)
                .build()
                .authenticate(mine, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                        if (prompt == mine) prompt = null;
                        if (!isDestroyed()) ok.run();
                    }

                    @Override public void onAuthenticationError(int e, CharSequence m) {
                        if (prompt != mine) return;
                        prompt = null;
                        // the system closed it (screen off, another app): ask again on the way back
                        if (e == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) asked = false;
                        // the user said no: leave them the button, don't ask again until they come back
                        else refused = true;
                    }
                });
    }

    private Runnable confirmed;

    private void setLock(boolean on) {
        Store.prefs(this).edit().putBoolean("lock", on).apply();
        unlocked = true;
        leftAt = 0;
        applyLock();
        changed();
    }

    private void js(String code) {
        web.evaluateJavascript(code, null);
    }

    /* ---------- restore ---------- */

    /** Keeps the text of a backup file shared into the app. The page asks before using it. */
    private void readIntent(Intent i) {
        // reopened from the recent apps list: the same intent is not a new request
        if (i == null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        if (ADD.equals(i.getAction())) pendingOpen = "add";
        if (CLOSE_DAY.equals(i.getAction())) pendingOpen = "close";
        if (DUE.equals(i.getAction())) pendingOpen = "due";
        if (REPORT.equals(i.getAction())) pendingOpen = "report";
        if (!Intent.ACTION_SEND.equals(i.getAction())) return;
        Uri uri = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            toast(R.string.not_backup);
            return;
        }
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > MAX_IMPORT) {
                    toast(R.string.not_backup);
                    return;
                }
            }
            pendingImport = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            toast(R.string.cant_open);
        }
    }

    private void toast(int text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == UNLOCK || code == SET_LOCK) { // only before Android 11
            if (result == RESULT_OK && confirmed != null) confirmed.run();
            confirmed = null;
            return;
        }
        if (code == BACKUP) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                try {
                    getContentResolver().takePersistableUriPermission(data.getData(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    Store.setBackup(this, data.getData());
                } catch (SecurityException e) {
                    toast(R.string.cant_open);
                }
            }
            changed();
            return;
        }
        if (code != PICK || picker == null) return;
        picker.onReceiveValue(result == RESULT_OK && data != null && data.getData() != null
                ? new Uri[]{data.getData()} : null);
        picker = null;
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        changed();
    }

    /* ---------- what the page can call ---------- */

    private final class Bridge {
        @JavascriptInterface public String load() throws IOException {
            return Store.load(MainActivity.this);
        }

        @JavascriptInterface public boolean save(String json) {
            return Store.save(MainActivity.this, json);
        }

        @JavascriptInterface public String history() {
            return new JSONArray(Arrays.asList(Store.history(MainActivity.this))).toString();
        }

        @JavascriptInterface public String readHistory(String name) throws IOException {
            return Store.readHistory(MainActivity.this, name);
        }

        @JavascriptInterface public void keepBeforeRestore() {
            Store.keepBeforeRestore(MainActivity.this);
        }

        /** What the page shows about the app: backup file, reminder, lock. */
        @JavascriptInterface public String status() throws JSONException {
            SharedPreferences p = Store.prefs(MainActivity.this);
            String uri = p.getString("backup", null);
            return new JSONObject()
                    .put("backup", uri != null)
                    .put("drive", uri != null && Store.remote(Uri.parse(uri)))
                    .put("backupState", Store.state(MainActivity.this))
                    .put("backupAt", p.getLong("backupAt", 0))
                    .put("reminder", p.getString("reminder", ""))
                    .put("notify", getSystemService(NotificationManager.class).areNotificationsEnabled())
                    .put("lock", p.getBoolean("lock", false))
                    .put("canLock", getSystemService(KeyguardManager.class).isDeviceSecure())
                    .put("canPin", AppWidgetManager.getInstance(MainActivity.this).isRequestPinAppWidgetSupported())
                    .toString();
        }

        /** Lets the user pick where the one backup file lives. */
        @JavascriptInterface public void chooseBackup(String name) {
            runOnUiThread(() -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE, name), BACKUP));
        }

        @JavascriptInterface public void stopBackup() {
            Store.setBackup(MainActivity.this, null);
        }

        /** "HH:mm", or "" for no reminder. */
        @JavascriptInterface public void setReminder(String time) {
            Store.prefs(MainActivity.this).edit().putString("reminder", time).apply();
            runOnUiThread(() -> Reminder.schedule(MainActivity.this));
            if (!time.isEmpty()) askNotify();
        }

        /** What to notify about on which day: [{d: "yyyy-MM-dd", t: title, x: text, o: "due" or "report"}]. */
        @JavascriptInterface public void setDues(String json) {
            Store.prefs(MainActivity.this).edit().putString("dues", json).apply();
            Reminder.schedule(MainActivity.this);
        }

        /** Asks for permission to notify; after a second refusal Android only allows it from its own settings page. */
        @JavascriptInterface public void askNotify() {
            runOnUiThread(() -> {
                if (getSystemService(NotificationManager.class).areNotificationsEnabled()) return;
                SharedPreferences p = Store.prefs(MainActivity.this);
                boolean first = !p.getBoolean("askedNotify", false);
                if (Build.VERSION.SDK_INT >= 33 && (first || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                    p.edit().putBoolean("askedNotify", true).apply();
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
                } else {
                    openNotificationSettings();
                }
            });
        }

        @JavascriptInterface public void openNotificationSettings() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }

        /** Turning the lock on or off both need the fingerprint or PIN first. */
        @JavascriptInterface public void toggleLock() {
            runOnUiThread(() -> {
                if (!getSystemService(KeyguardManager.class).isDeviceSecure()) {
                    setLock(false);
                    return;
                }
                confirm(SET_LOCK, () -> setLock(!Store.prefs(MainActivity.this).getBoolean("lock", false)));
            });
        }

        @JavascriptInterface public void addWidget() {
            runOnUiThread(() -> AppWidgetManager.getInstance(MainActivity.this).requestPinAppWidget(
                    new ComponentName(MainActivity.this, QuickWidget.class), null, null));
        }

        /** "add", "close", "due", "report" or null: what the notification, widget or shortcut asked for. */
        @JavascriptInterface public String takeOpen() {
            String s = pendingOpen;
            pendingOpen = null;
            return s;
        }

        @JavascriptInterface public String takeImport() {
            String s = pendingImport;
            pendingImport = null;
            return s;
        }

        @JavascriptInterface public String version() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (PackageManager.NameNotFoundException e) {
                return "";
            }
        }

        /** Opens the share sheet. masarefyShared() runs once the user picks where to send the file. */
        @JavascriptInterface public boolean share(String name, String mime, String title, String text) {
            Uri uri;
            try {
                uri = ShareProvider.write(MainActivity.this, name, text);
            } catch (IOException e) {
                return false;
            }
            Intent send = new Intent(Intent.ACTION_SEND).setType(mime)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, title)
                    .putExtra(Intent.EXTRA_TITLE, title)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri(title, uri));
            PendingIntent picked = PendingIntent.getBroadcast(MainActivity.this, 0,
                    new Intent(SHARED).setPackage(getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Intent chooser = Intent.createChooser(send, title, picked.getIntentSender())
                    // sharing a backup back into this app makes no sense
                    .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{getComponentName()});
            runOnUiThread(() -> startActivity(chooser));
            return true;
        }
    }

    /* ---------- web view ---------- */

    private final class Client extends WebViewClient {
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if ("fonts.googleapis.com".equals(u.getHost())) return asset("fonts/fonts.css");
            if (HOST.equals(u.getHost())) return asset(String.valueOf(u.getPath()).replaceFirst("^/", ""));
            return null;
        }

        private WebResourceResponse asset(String path) {
            String type = path.endsWith(".html") ? "text/html" : path.endsWith(".css") ? "text/css"
                    : path.endsWith(".json") ? "application/json" : path.endsWith(".png") ? "image/png"
                    : path.endsWith(".woff2") ? "font/woff2" : "text/plain";
            try {
                return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, getAssets().open(path));
            } catch (IOException e) {
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                        Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
            }
        }

        /** The page never leaves its own address, so nothing else can reach the bridge. */
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return !HOST.equals(r.getUrl().getHost());
        }

        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            recreate();
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (picker != null) picker.onReceiveValue(null);
            picker = cb;
            // any type: Drive and WhatsApp label the backup in different ways, the page checks the content
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK);
            return true;
        }
    }
}
