package dev.navi.dash;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.view.View;
import android.webkit.GeolocationPermissions;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** 天ノ音を、アプリの中のファイルだけで動かす。外部には接続しない。 */
class AmaNoNe {
    interface Listener {
        void onMessage(String message);
        void onGone();
    }

    // Androidがアプリ内のファイル用に予約しているドメイン。実際の通信はしない。
    private static final String HOST = "appassets.androidplatform.net";
    private static final String ORIGIN = "https://" + HOST + "/";

    @SuppressLint("SetJavaScriptEnabled")
    static WebView create(final Context context, final Listener listener) {
        final WebView web = new WebView(context);
        // Macからの動作確認は、テスト用にビルドしたときだけ許可する。
        WebView.setWebContentsDebuggingEnabled((context.getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        web.setBackgroundColor(0xFF101F24);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(true);
        // アプリに通信の権限があっても、天ノ音からは外部に接続させない。
        s.setBlockNetworkLoads(true);
        // 読み込んだだけでは鳴らさず、▶を押したときに鳴らす。
        s.setMediaPlaybackRequiresUserGesture(true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return serve(context, r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !HOST.equals(r.getUrl().getHost());
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                // メモリ不足などで表示が止まっても、ダッシュボード全体は落とさない。
                listener.onGone();
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                listener.onMessage(m.message());
                return false;
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(
                    String origin, GeolocationPermissions.Callback callback) {
                boolean ours = HOST.equals(Uri.parse(origin).getHost());
                boolean granted = context.checkSelfPermission(
                        android.Manifest.permission.ACCESS_FINE_LOCATION)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
                callback.invoke(origin, ours && granted, false);
            }
        });
        // 大きさが決まる前に読み込むと、画面の高さが0として扱われることがある。
        web.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                    int ol, int ot, int or, int ob) {
                if (r - l <= 0 || b - t <= 0) return;
                web.removeOnLayoutChangeListener(this);
                web.post(new Runnable() {
                    @Override public void run() { web.loadUrl(ORIGIN); }
                });
            }
        });
        return web;
    }

    private static WebResourceResponse serve(Context context, Uri uri) {
        String path = uri.getPath();
        if (!HOST.equals(uri.getHost()) || path == null || path.contains("..")) return missing();
        if (path.isEmpty() || path.equals("/")) path = "/index.html";
        // aapt2 は「_」で始まるフォルダを省くことがあるので、ビルド時に名前を変えている。
        path = path.replaceFirst("^/_astro/", "/astro/");
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("Content-Security-Policy", "default-src 'self'; connect-src 'none'; "
                    + "media-src 'self' blob:; img-src 'self' data:; "
                    + "style-src 'self' 'unsafe-inline'; worker-src 'none'; form-action 'none'");
            return new WebResourceResponse(mime(path), "utf-8", 200, "OK", headers,
                    context.getAssets().open("amanone" + path));
        } catch (IOException e) {
            return missing();
        }
    }

    private static WebResourceResponse missing() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                Collections.<String, String>emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private static String mime(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js")) return "text/javascript";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".webp")) return "image/webp";
        if (path.endsWith(".webmanifest")) return "application/manifest+json";
        return "application/octet-stream";
    }
}
