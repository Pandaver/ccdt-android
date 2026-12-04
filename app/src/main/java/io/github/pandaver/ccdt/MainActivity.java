package io.github.pandaver.ccdt;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.OutputStream;

// CC Desk Tunnel's web client in a window of its own: the site's pages stay here, any other link opens where the system
// opens it. The site is opened by its own links and by <scheme>://open, ?session=<id> or ?path=/... (see README).
// The site, the scheme and the name are given when the app is built (app/build.gradle).
public class MainActivity extends Activity {
    private static final Uri SITE = Uri.parse(BuildConfig.SITE_URL);
    private static final String HOME = BuildConfig.SITE_URL;
    private static final String ORIGIN = SITE.getScheme() + "://" + SITE.getEncodedAuthority();
    private static final int CHOOSE_FILE = 1;
    // What a browser gives the page and a WebView does not: a file kept from a blob link, and the clipboard.
    private static final String SHIM = "(() => {"
        + "if (window.__ccdesk) return; window.__ccdesk = true;"
        + "const blobs = new Map(), create = URL.createObjectURL, revoke = URL.revokeObjectURL;"
        + "URL.createObjectURL = (o) => { const url = create.call(URL, o); if (o instanceof Blob) blobs.set(url, o); return url; };"
        + "URL.revokeObjectURL = (url) => { blobs.delete(url); revoke.call(URL, url); };"
        + "const click = HTMLAnchorElement.prototype.click;"
        + "HTMLAnchorElement.prototype.click = function () {"
        + "  const blob = this.download && blobs.get(this.href);"
        + "  if (!blob) return click.call(this);"
        + "  const name = this.download, reader = new FileReader();"
        + "  reader.onload = () => CCDeskAndroid.saveFile(name, blob.type || 'application/octet-stream', String(reader.result).split(',')[1] || '');"
        + "  reader.readAsDataURL(blob);"
        + "};"
        // A sign-in on the page keeps the credential for signing in again; signing out forgets it.
        + "const fetch0 = window.fetch;"
        + "window.fetch = async function (input, init) {"
        + "  const response = await fetch0.apply(this, arguments);"
        + "  try {"
        + "    const path = new URL(String(input && input.url || input), location.href).pathname;"
        + "    const post = String(init && init.method || '').toUpperCase() === 'POST';"
        + "    if (post && path.endsWith('/api/login') && response.ok && typeof init.body === 'string')"
        + "      CCDeskAndroid.remember(JSON.parse(init.body).password || '');"
        + "    if (post && path.endsWith('/api/logout')) CCDeskAndroid.forget();"
        + "  } catch (e) {}"
        + "  return response;"
        + "};"
        // Opens a session the way the page's own back and forward do: a history entry of its place, then popstate.
        // Waits for the page to have put its place in history, which it does once it is running.
        + "window.__ccdeskOpen = (id) => {"
        + "  let tries = 0;"
        + "  const go = () => {"
        + "    const entry = history.state && history.state.ccDesk;"
        + "    if (!entry) { if (tries++ < 60) setTimeout(go, 250); return; }"
        + "    const next = { place: { ...entry.place, page: 'chat', sessionId: id, settingsIndex: false, article: undefined }, index: entry.index + 1 };"
        + "    history.pushState({ ...history.state, ccDesk: next }, '');"
        + "    dispatchEvent(new PopStateEvent('popstate', { state: history.state }));"
        + "    CCDeskAndroid.opened();"
        + "  };"
        + "  go();"
        + "};"
        + "if (navigator.clipboard) navigator.clipboard.writeText = (text) => { CCDeskAndroid.copyText(String(text)); return Promise.resolve(); };"
        // The system bars take the colour of the page at the top and at the bottom, light or dark as it is.
        + "const paint = (y) => {"
        + "  for (let e = document.elementFromPoint(innerWidth / 2, y); e; e = e.parentElement) {"
        + "    const c = getComputedStyle(e).backgroundColor;"
        + "    if (c && c !== 'transparent' && !/,\\s*0\\)$/.test(c)) return c;"
        + "  }"
        + "  return 'rgb(255, 255, 255)';"
        + "};"
        + "let bars = '';"
        + "setInterval(() => {"
        + "  const top = paint(1), bottom = paint(innerHeight - 1);"
        + "  if (top + bottom !== bars) { bars = top + bottom; CCDeskAndroid.setBars(top, bottom); }"
        + "}, 500);"
        + "})();";

    private WebView web;
    private android.widget.ProgressBar loading;
    private ValueCallback<Uri[]> choosing;
    private Vault vault;
    private SignIn signIn;
    private long tried, wait = 30_000;
    // The session a link asked for, opened once the page is running.
    private volatile String session;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Asked once; a refusal is the user's to undo in the system's settings.
        if (Build.VERSION.SDK_INT >= 33 && saved == null
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 0);
        web = new WebView(this);
        // A thin bar along the top while a page loads, as a browser shows, so that loading is not a blank page.
        loading = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loading.setMax(100);
        loading.setIndeterminate(false);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(web);
        int height = Math.round(3 * getResources().getDisplayMetrics().density);
        frame.addView(loading, new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, height, android.view.Gravity.TOP));
        setContentView(frame);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        vault = new Vault(this);
        signIn = new SignIn(HOME, ORIGIN, settings.getUserAgentString());
        CookieManager.getInstance().setAcceptCookie(true);
        web.addJavascriptInterface(new Bridge(), "CCDeskAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (ours(url)) return false;
                outside(url);
                return true;
            }
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                view.evaluateJavascript(SHIM, null);
            }
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(SHIM, null);
                openSession();
                if (ours(Uri.parse(url))) keepSignedIn();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int progress) {
                loading.setProgress(progress);
                loading.setVisibility(progress < 100 ? android.view.View.VISIBLE : android.view.View.GONE);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (choosing != null) choosing.onReceiveValue(null);
                choosing = callback;
                try {
                    startActivityForResult(params.createIntent(), CHOOSE_FILE);
                } catch (Exception e) {
                    choosing = null;
                    return false;
                }
                return true;
            }
        });
        // A download from an address is the browser's to fetch; one from a blob is kept by the shim.
        web.setDownloadListener((url, agent, disposition, type, length) -> {
            if (url.startsWith("http")) outside(Uri.parse(url));
        });
        if (saved != null) web.restoreState(saved);
        else open(getIntent(), true);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        open(intent, false);
    }

    // The page a link asks for; from the launcher, the home page the first time and what is open after that.
    private void open(Intent intent, boolean first) {
        Uri data = intent.getData();
        String url = null;
        if (data != null && BuildConfig.SCHEME.equals(data.getScheme())) {
            String id = data.getQueryParameter("session");
            session = id != null && id.matches("[0-9A-Za-z-]{1,64}") ? id : null;
            String path = data.getQueryParameter("path");
            if (path != null) url = HOME + path.replaceFirst("^/+", "");
            else if (first) url = HOME;
            else openSession();
        } else if (data != null && ours(data)) url = data.toString();
        if (url == null && first) url = HOME;
        if (url != null) web.loadUrl(url);
    }

    private void openSession() {
        String id = session;
        if (id != null) web.evaluateJavascript("window.__ccdeskOpen && window.__ccdeskOpen('" + id + "')", null);
    }

    private static boolean ours(Uri url) {
        String path = url.getPath() == null ? "/" : url.getPath();
        return SITE.getScheme().equals(url.getScheme())
            && SITE.getEncodedAuthority().equalsIgnoreCase(url.getEncodedAuthority())
            && (path + "/").startsWith(SITE.getPath());
    }

    private void outside(Uri url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (Exception e) {
            Toast.makeText(this, "没有能打开它的应用", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CHOOSE_FILE || choosing == null) return;
        choosing.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
        choosing = null;
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    // Back from the background, where the system froze this app and the service let its connection go: the page is told
    // the network is back, as a browser would, so that it reconnects at once instead of waiting its turn to retry. It
    // may learn of the lost connection only a moment after this, so it is told again shortly.
    private static final String RECONNECT = "[0, 800, 2500].forEach((ms) => setTimeout(() => dispatchEvent(new Event('online')), ms));";

    @Override
    protected void onResume() {
        super.onResume();
        web.evaluateJavascript(RECONNECT, null);
        keepSignedIn();
    }

    // When the service has let the login run out, sign in again with the kept credential and show the page anew.
    // Each try that does not end signed in, as when the service is down or failing, doubles the wait before the next,
    // up to ten minutes; a sign-in is also followed by ten minutes without another, so that a service which keeps
    // losing logins does not have the page shown anew again and again.
    private void keepSignedIn() {
        if (!vault.has() || System.currentTimeMillis() - tried < wait) return;
        tried = System.currentTimeMillis();
        new Thread(() -> {
            String credential = vault.get();
            if (credential == null) return;
            SignIn.Result result = signIn.run(credential);
            runOnUiThread(() -> {
                wait = result == SignIn.Result.ALREADY ? 30_000
                        : result == SignIn.Result.SIGNED_IN ? 600_000 : Math.min(wait * 2, 600_000);
                if (result == SignIn.Result.SIGNED_IN) web.reload();
                if (result == SignIn.Result.REFUSED) {
                    vault.clear();
                    Toast.makeText(this, "服务凭据已更换，请重新登录", Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    // rgb(r, g, b) or rgba(r, g, b, a), as getComputedStyle gives it.
    private static int color(String css) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\D+(\\d+)\\D+(\\d+)").matcher(css);
        return m.find() ? android.graphics.Color.rgb(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))) : android.graphics.Color.WHITE;
    }

    private static boolean light(int c) {
        return android.graphics.Color.red(c) * 299 + android.graphics.Color.green(c) * 587 + android.graphics.Color.blue(c) * 114 > 128000;
    }

    private class Bridge {
        @JavascriptInterface
        public void remember(String credential) {
            if (!credential.isEmpty()) vault.put(credential);
        }

        @JavascriptInterface
        public void opened() {
            session = null;
        }

        @JavascriptInterface
        public void forget() {
            vault.clear();
        }

        @JavascriptInterface
        public void setBars(String top, String bottom) {
            int status = color(top), navigation = color(bottom);
            runOnUiThread(() -> {
                android.view.Window window = getWindow();
                window.setStatusBarColor(status);
                window.setNavigationBarColor(navigation);
                android.view.View decor = window.getDecorView();
                int flags = decor.getSystemUiVisibility();
                flags = light(status) ? flags | android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : flags & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26)
                    flags = light(navigation) ? flags | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : flags & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                decor.setSystemUiVisibility(flags);
            });
        }

        @JavascriptInterface
        public void copyText(String text) {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text));
        }

        // Into Downloads, where the system's Files app shows it.
        @JavascriptInterface
        public void saveFile(String name, String type, String base64) {
            String said;
            if (Build.VERSION.SDK_INT < 29) said = "这个系统版本不支持保存文件";
            else {
                try {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    values.put(MediaStore.Downloads.MIME_TYPE, type);
                    Uri file = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    try (OutputStream out = getContentResolver().openOutputStream(file)) {
                        out.write(Base64.decode(base64, Base64.DEFAULT));
                    }
                    said = "已保存到“下载”：" + name;
                } catch (Exception e) {
                    said = "保存失败：" + e.getMessage();
                }
            }
            String message = said;
            runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show());
        }
    }
}
