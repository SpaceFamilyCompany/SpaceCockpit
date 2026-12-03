package dev.navi.dash;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * スペファミニュース（スペース放送局）の公開ページを、左の画面で開く。
 * 会社の公開サイト（spefami.com）の中だけを開き、ほかのサイトへは移らない。
 */
final class Station {
    static final String URL = "https://spefami.com/station";
    private static final String HOST = "spefami.com";

    private Station() { }

    static WebView create(Context context) {
        WebView web = new WebView(context);
        web.setBackgroundColor(0xFF0B0B10);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        // 再生は、所長が押したときだけ始める。
        s.setMediaPlaybackRequiresUserGesture(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !allowed(r.getUrl());
            }
        });
        web.loadUrl(URL);
        return web;
    }

    /** 会社の公開サイトの https だけを開く。 */
    static boolean allowed(Uri u) {
        if (u == null || !"https".equals(u.getScheme()) || u.getHost() == null) return false;
        String h = u.getHost();
        return h.equals(HOST) || h.endsWith("." + HOST);
    }
}
