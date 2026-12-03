package dev.navi.dash;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

/**
 * スペースミュージックを表示する。Tailscale につながっているときだけ使える。
 * 開けるのは LocalConfig に書いた接続先だけで、サーバーの内容を変える通信は、URLを追加するものだけ（所長の希望）。
 * 削除や、名前の変更などはできない。
 */
class Music {
    interface Listener {
        void onMessage(String message);
        void onLoaded(boolean ok);
        void onGone();
    }

    private static final String HOST = LocalConfig.MUSIC_HOST;
    private static final int PORT = LocalConfig.MUSIC_PORT;
    static final String HOME = "https://" + HOST + ":" + PORT + "/";
    private static final int MAX_PAGE = 256 * 1024;

    /**
     * 前の版で登録された Service Worker を消す。
     * このアプリの保存領域の中だけが対象。最初の WebView を作る前に呼ぶ。
     */
    static void clearServiceWorker(Context context) {
        delete(new File(context.getDataDir(), "app_webview/Default/Service Worker"));
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }

    @SuppressLint("SetJavaScriptEnabled")
    static WebView create(final Context context, final Listener listener) {
        // Service Worker は使わない。残っていても、通信はすべて断る。
        ServiceWorkerController.getInstance().setServiceWorkerClient(new ServiceWorkerClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebResourceRequest r) {
                return refused();
            }
        });

        WebView web = new WebView(context);
        web.setBackgroundColor(0xFF0B0B10);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(true);

        web.setWebViewClient(new WebViewClient() {
            private boolean failed;

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!allowed(r)) return refused();
                String path = r.getUrl().getPath();
                if ("/".equals(path) || "/index.html".equals(path)) return page();
                if ("/navi-music.js".equals(path) || "/navi-volume.js".equals(path)) return asset(context, path, "text/javascript");
                if ("/navi-music.css".equals(path)) return asset(context, path, "text/css");
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !ours(r.getUrl());
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                failed = false;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) failed = true;
            }

            @Override
            public void onReceivedSslError(WebView v, android.webkit.SslErrorHandler handler,
                    android.net.http.SslError error) {
                // 証明書がおかしいときは、絶対に続けない。
                handler.cancel();
                failed = true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (failed || !ours(Uri.parse(url))) {
                    listener.onLoaded(false);
                    return;
                }
                // ナビ用の処理が入っていない画面は見せない。
                v.evaluateJavascript("!!window.__navi", new ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        listener.onLoaded("true".equals(value));
                    }
                });
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                listener.onGone();
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                listener.onMessage(m.message());
                return false;
            }
        });
        web.loadUrl(HOME);
        return web;
    }

    private static boolean ours(Uri u) {
        return "https".equals(u.getScheme()) && HOST.equals(u.getHost()) && u.getPort() == PORT;
    }

    /** 読み込みと、URLの追加（POST /api/tracks）だけを許可する。 */
    private static boolean allowed(WebResourceRequest r) {
        String scheme = r.getUrl().getScheme();
        if ("data".equals(scheme) || "blob".equals(scheme)) return true;
        if ("/sw.js".equals(r.getUrl().getPath())) return false;
        String method = r.getMethod();
        if (!ours(r.getUrl())) return false;
        if ("GET".equals(method) || "HEAD".equals(method)) return true;
        return "POST".equals(method) && "/api/tracks".equals(r.getUrl().getEncodedPath())
                && r.getUrl().getEncodedQuery() == null;
    }

    /** 最初の画面を取りに行き、ナビ用の処理を元の処理より先に入れる。 */
    private static WebResourceResponse page() {
        try {
            String html = download();
            int head = html.indexOf("<head>"), end = html.indexOf("</head>");
            if (head < 0 || end < head) return refused();
            head += "<head>".length();
            html = html.substring(0, head) + "<script src=\"/navi-volume.js\"></script>"
                    + "<script src=\"/navi-music.js\"></script>"
                    + html.substring(head, end)
                    + "<link rel=\"stylesheet\" href=\"/navi-music.css\">" + html.substring(end);
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("Content-Security-Policy", "default-src 'self'; script-src 'self'; "
                    + "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; "
                    + "media-src 'self' blob:; connect-src 'self'; worker-src 'none'; "
                    + "form-action 'none'; frame-src 'none'");
            return new WebResourceResponse("text/html", "utf-8", 200, "OK", headers,
                    new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        } catch (IOException e) {
            return refused();
        }
    }

    private static String download() throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL(HOME).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    if (out.size() + n > MAX_PAGE) throw new IOException("画面が大きすぎます");
                    out.write(buffer, 0, n);
                }
                return out.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    private static WebResourceResponse asset(Context context, String path, String type) {
        try {
            return new WebResourceResponse(type, "utf-8", context.getAssets().open("music" + path));
        } catch (IOException e) {
            return refused();
        }
    }

    private static WebResourceResponse refused() {
        return new WebResourceResponse("text/plain", "utf-8", 403, "Forbidden",
                Collections.<String, String>emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
}
