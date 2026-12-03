package dev.navi.dash;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Googleカレンダーの「非公開URL（iCal形式）」から、予定を読むだけ。書き換えはできない。
 * URLを知っている人は予定を読めるので、アプリの中だけに保存し、画面にもログにも出さない。
 * 予定は保存せず、単体版が見えている間だけ15分ごとに読む。
 */
class CalendarFeed {
    interface Listener { void onCalendar(); }

    enum State { NOT_LINKED, LOADING, OK, FAILED }

    private static final long EVERY_MS = 15 * 60000, RETRY_MS = 60000;
    private static final int MAX_BYTES = 20 << 20;
    private static final String KEY = "ics";
    private static final String ALLOWED =
            "https://calendar\\.google\\.com/calendar/ical/[A-Za-z0-9%._@+/-]{1,500}/basic\\.ics";

    private final Context context;
    private final SharedPreferences prefs;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable load = new Runnable() {
        @Override public void run() { load(); }
    };
    private boolean running, loading;
    /** 今出している予定のURL。 */
    private String shown;

    List<Ics.Event> events = new ArrayList<>();
    State state = State.NOT_LINKED;
    /** 最後に読めた時刻（ミリ秒）。まだなら 0。 */
    long updated;

    CalendarFeed(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        prefs = context.getSharedPreferences("calendar", Context.MODE_PRIVATE);
    }

    static boolean linked(Context context) {
        return context.getSharedPreferences("calendar", Context.MODE_PRIVATE).contains(KEY);
    }

    /** 形が正しいときだけ保存する。 */
    static boolean save(Context context, String url) {
        boolean ok = url.matches(ALLOWED);
        if (ok) {
            context.getSharedPreferences("calendar", Context.MODE_PRIVATE)
                    .edit().putString(KEY, url).apply();
        }
        Health.event("CALENDAR save ok=" + ok);
        return ok;
    }

    static void unlink(Context context) {
        context.getSharedPreferences("calendar", Context.MODE_PRIVATE).edit().remove(KEY).apply();
        Health.event("CALENDAR unlink");
    }

    void start() {
        running = true;
        handler.removeCallbacks(load);
        load();
    }

    void stop() {
        running = false;
        handler.removeCallbacks(load);
    }

    void close() {
        stop();
        worker.shutdown();
    }

    /** パソコンから渡されたURLを取り込み、渡すためのファイルは必ず消す。画面のスレッドでは呼ばない。 */
    private void importUrl() {
        String url = HandOff.take(context, "calendar-url.txt", ALLOWED);
        if (url != null) prefs.edit().putString(KEY, url).commit();
    }

    private void load() {
        if (!running || loading || worker.isShutdown()) return;
        loading = true;
        if (updated == 0 && prefs.contains(KEY)) state = State.LOADING;
        listener.onCalendar();
        worker.execute(new Runnable() {
            @Override public void run() {
                importUrl();
                List<Ics.Event> found = null;
                String url = prefs.getString(KEY, null);
                if (url != null) {
                    try {
                        found = fetch(url);
                        Health.event("CALENDAR ok");
                    } catch (IOException | RuntimeException e) {
                        // 例外の文にはURLが入ることがあるので、種類だけを残す。
                        Health.event("CALENDAR failed " + e.getClass().getSimpleName());
                    }
                }
                finish(url, found);
            }
        });
    }

    private void finish(final String url, final List<Ics.Event> found) {
        handler.post(new Runnable() {
            @Override public void run() {
                loading = false;
                if (!TextUtils.equals(url, prefs.getString(KEY, null))) {
                    // 読んでいる間にURLが変わったら、古い結果は使わない。
                    load();
                    return;
                }
                if (!TextUtils.equals(url, shown)) {
                    // 別のカレンダーや、解除したカレンダーの予定は残さない。
                    events = new ArrayList<>();
                    updated = 0;
                    shown = url;
                }
                if (found != null) {
                    events = found;
                    updated = System.currentTimeMillis();
                }
                state = url == null ? State.NOT_LINKED : found != null ? State.OK : State.FAILED;
                if (running) {
                    listener.onCalendar();
                    handler.removeCallbacks(load);
                    handler.postDelayed(load, state == State.OK ? EVERY_MS : RETRY_MS);
                }
            }
        });
    }

    private static List<Ics.Event> fetch(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            // ほかの場所へ転送されても、追いかけない。
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) throw new IOException("status");
            LocalDate first = LocalDate.now().withDayOfMonth(1);
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    new Limited(c.getInputStream()), StandardCharsets.UTF_8))) {
                return Ics.read(in, first, first.plusMonths(2), ZoneId.systemDefault());
            }
        } finally {
            c.disconnect();
        }
    }

    /** 大きすぎるものを読み続けない。 */
    private static class Limited extends FilterInputStream {
        private long left = MAX_BYTES;

        Limited(InputStream in) { super(in); }

        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0) used(1);
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) used(n);
            return n;
        }

        private void used(int n) throws IOException {
            left -= n;
            if (left < 0) throw new IOException("大きすぎます");
        }
    }
}
