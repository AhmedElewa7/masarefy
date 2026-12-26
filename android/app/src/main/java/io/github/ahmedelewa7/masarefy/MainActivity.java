package io.github.ahmedelewa7.masarefy;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.AtomicFile;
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
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** Shows index.html from the app's own files and gives it storage, sharing and restore. */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String SHARED = "io.github.ahmedelewa7.masarefy.SHARED";
    private static final int PICK = 1;
    private static final int MAX_IMPORT = 20 * 1024 * 1024;

    WebView web;
    private ValueCallback<Uri[]> picker;
    private AtomicFile store;
    private volatile String pendingImport;

    private final BroadcastReceiver sharedReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            js("window.masarefyShared&&masarefyShared()");
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new AtomicFile(new File(getFilesDir(), "masarefy.json"));

        // status bar strip, page, then the navigation bar strip in the colour of the tab bar
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bar));
        View top = new View(this);
        top.setBackgroundColor(getColor(R.color.page));
        root.addView(top, new LinearLayout.LayoutParams(-1, 0));
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.page));
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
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

        if (state == null) readImport(getIntent());
        web.loadUrl("https://" + HOST + "/index.html");
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readImport(intent);
        js("window.masarefyImport&&masarefyImport()");
    }

    @Override protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(sharedReceiver);
        ((LinearLayout) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }

    /** Back closes the open sheet, then returns to the home tab, then leaves the app. */
    @Override public void onBackPressed() {
        web.evaluateJavascript("!!(window.masarefyBack&&masarefyBack())", handled -> {
            if (!"true".equals(handled)) moveTaskToBack(true);
        });
    }

    private void js(String code) {
        web.evaluateJavascript(code, null);
    }

    /* ---------- restore ---------- */

    /** Keeps the text of a backup file shared into the app. The page asks before using it. */
    private void readImport(Intent i) {
        // reopened from the recent apps list: the same share is not a new request
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())
                || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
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
        if (code != PICK || picker == null) return;
        picker.onReceiveValue(result == RESULT_OK && data != null && data.getData() != null
                ? new Uri[]{data.getData()} : null);
        picker = null;
    }

    /* ---------- what the page can call ---------- */

    private final class Bridge {
        /** The saved data, or null on first run. Throws if it can't be read, so the page never saves over it. */
        @JavascriptInterface public String load() throws IOException {
            synchronized (store) {
                File base = store.getBaseFile();
                if (!base.exists() && !new File(base.getPath() + ".bak").exists()) return null;
                return new String(store.readFully(), StandardCharsets.UTF_8);
            }
        }

        @JavascriptInterface public boolean save(String json) {
            synchronized (store) {
                FileOutputStream out = null;
                try {
                    out = store.startWrite();
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                    store.finishWrite(out);
                    return true;
                } catch (IOException e) {
                    store.failWrite(out);
                    return false;
                }
            }
        }

        @JavascriptInterface public String takeImport() {
            String s = pendingImport;
            pendingImport = null;
            return s;
        }

        @JavascriptInterface public String version() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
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
                    .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new android.content.ComponentName[]{getComponentName()});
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
