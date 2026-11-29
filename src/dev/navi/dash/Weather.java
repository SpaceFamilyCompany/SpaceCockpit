package dev.navi.dash;

import android.content.SharedPreferences;
import android.location.Location;
import android.os.Handler;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * 今の天気を30分に1回だけ取りに行く。
 * 所長が「使う」を押すまで通信しない。送るのは、0.1度（約10km）に丸めた緯度と経度だけ。
 * 追加のライブラリは使わず、通信のたびに短いスレッドを1本だけ動かす。
 */
class Weather implements Runnable {
    interface Listener { void onWeather(); }

    interface Locator { Location get(); }

    static final int OFF = -1, GPS = 0;
    static final String HOST = "api.open-meteo.com";

    /** 0番は現在地（GPS）。 */
    static final String[] PLACES = {"現在地（GPS）", "大阪", "京都", "神戸", "奈良", "和歌山",
            "名古屋", "東京", "横浜", "札幌", "仙台", "広島", "高松", "福岡", "那覇"};
    private static final double[][] POINTS = {null, {34.7, 135.5}, {35.0, 135.8}, {34.7, 135.2},
            {34.7, 135.8}, {34.2, 135.2}, {35.2, 136.9}, {35.7, 139.7}, {35.4, 139.6},
            {43.1, 141.4}, {38.3, 140.9}, {34.4, 132.5}, {34.3, 134.0}, {33.6, 130.4}, {26.2, 127.7}};

    private static final long EVERY_MS = 30 * 60000L, RETRY_MS = 10 * 60000L, CHECK_MS = 60000L;
    /** これより古い天気は使わない。 */
    private static final long STALE_MS = 2 * 3600000L;
    private static final long FIX_MS = 30 * 60000L;
    private static final int MAX_BYTES = 8192;

    private final SharedPreferences prefs;
    private final Handler handler;
    private final Locator locator;
    private final Listener listener;

    private boolean running, busy, failed;
    /** 場所を変えたら増やし、前の場所の返事を無視する。 */
    private int generation;
    private long nextAt, fetchedAt = -1;
    private double temperature;
    private int code = -1;

    Weather(SharedPreferences prefs, Handler handler, Locator locator, Listener listener) {
        this.prefs = prefs;
        this.handler = handler;
        this.locator = locator;
        this.listener = listener;
    }

    int place() {
        int p = prefs.getInt("weather_place", OFF);
        return p >= GPS && p < PLACES.length ? p : OFF;
    }

    void setPlace(int place) {
        prefs.edit().putInt("weather_place", place).apply();
        generation++;
        busy = failed = false;
        code = -1;
        fetchedAt = -1;
        nextAt = 0;
        listener.onWeather();
        if (running) start();
    }

    void start() {
        running = true;
        handler.removeCallbacks(this);
        handler.post(this);
    }

    void stop() {
        running = false;
        handler.removeCallbacks(this);
    }

    @Override
    public void run() {
        if (!running) return;
        listener.onWeather();
        if (place() == OFF) return;
        if (!busy && SystemClock.elapsedRealtime() >= nextAt) {
            double[] point = point(place());
            if (point != null) fetch(point);
        }
        handler.postDelayed(this, CHECK_MS);
    }

    /** 送る位置。約10km単位に丸める。GPSの新しい位置がなければ null。 */
    double[] point(int place) {
        if (place != GPS) return place == OFF ? null : POINTS[place];
        Location l = locator.get();
        if (l == null || SystemClock.elapsedRealtime()
                - l.getElapsedRealtimeNanos() / 1000000L > FIX_MS) return null;
        return new double[] {Math.round(l.getLatitude() * 10) / 10.0,
                Math.round(l.getLongitude() * 10) / 10.0};
    }

    private boolean fresh() {
        return place() != OFF && fetchedAt >= 0
                && SystemClock.elapsedRealtime() - fetchedAt <= STALE_MS;
    }

    /** 天ノ音に渡す種類。 */
    String kind() {
        if (!fresh()) return "none";
        if (code == 0 || code == 1) return "clear";
        if (code == 2 || code == 3 || code == 45 || code == 48) return "cloud";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "snow";
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82) || code >= 95) return "rain";
        return "none";
    }

    /** ホームに出す短い文。 */
    String text() {
        if (place() == OFF) return "オフ";
        if (fresh()) return String.format(Locale.JAPAN, "%s %.0f℃", name(), temperature);
        if (place() == GPS && point(GPS) == null) return "GPS待ち";
        return failed ? "取得できません" : "確認中";
    }

    private String name() {
        if (code >= 95) return "雷雨";
        if (code == 45 || code == 48) return "霧";
        switch (kind()) {
            case "clear": return "晴れ";
            case "cloud": return "くもり";
            case "rain": return "雨";
            case "snow": return "雪";
            default: return "--";
        }
    }

    private void fetch(double[] point) {
        busy = true;
        final int current = generation;
        final String url = String.format(Locale.US, "https://%s/v1/forecast?latitude=%.1f"
                + "&longitude=%.1f&current=temperature_2m,weather_code&timezone=GMT&forecast_days=1",
                HOST, point[0], point[1]);
        new Thread(new Runnable() {
            @Override public void run() {
                double t = 0;
                int c = -1;
                try {
                    JSONObject now = new JSONObject(download(url)).getJSONObject("current");
                    t = now.getDouble("temperature_2m");
                    c = now.getInt("weather_code");
                } catch (IOException | JSONException | RuntimeException e) {
                    // つながらないときや、返事の形が違うときは、天気なしで続ける。
                    c = -1;
                }
                final double gotT = t;
                final int gotC = c >= 0 && c <= 99 && t > -80 && t < 70 ? c : -1;
                handler.post(new Runnable() {
                    @Override public void run() { finish(current, gotT, gotC); }
                });
            }
        }, "weather").start();
    }

    private void finish(int from, double t, int c) {
        if (from != generation) return;
        busy = false;
        failed = c < 0;
        long now = SystemClock.elapsedRealtime();
        nextAt = now + (failed ? RETRY_MS : EVERY_MS);
        if (!failed) {
            temperature = t;
            code = c;
            fetchedAt = now;
        }
        listener.onWeather();
    }

    private static String download(String url) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            // 機種名が入る標準の名前は送らない。
            c.setRequestProperty("User-Agent", "weather-client");
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
                byte[] buffer = new byte[1024];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    if (out.size() + n > MAX_BYTES) throw new IOException("返事が大きすぎます");
                    out.write(buffer, 0, n);
                }
                return out.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}
