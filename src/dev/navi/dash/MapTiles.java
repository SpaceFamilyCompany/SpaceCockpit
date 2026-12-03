package dev.navi.dash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;

/**
 * 丸いミニマップの地図（OpenStreetMap のタイル）。所長が選んだ（2026-12-03）。
 * OpenStreetMap のタイルの使い方の決まりに合わせる：アプリの名前を名乗る、取ったものは保存して使い回す、
 * 見ている場所のまわりだけを1枚ずつ取る（まとめて先に取らない）、画面に「© OpenStreetMap」を出す。
 * 送るのはタイルの番号だけ（約600m四方の場所が相手に分かる）。保存は端末の中だけで、最大 MAX_BYTES。
 */
final class MapTiles {
    static final int ZOOM = 16;
    private static final String HOST = "https://tile.openstreetmap.org/";
    private static final String AGENT = "SpaceCockpit-navi/2 (personal in-car display; dev.navi.dash)";
    private static final long KEEP_MS = 30L * 24 * 3600 * 1000, RETRY_MS = 60_000, GAP_MS = 1000;
    private static final long MAX_BYTES = 60L * 1024 * 1024;

    interface Listener { void onTile(); }

    private final File dir;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(24);
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private final Set<String> asked = new HashSet<>();
    private final java.util.Map<String, Long> failedAt = new java.util.HashMap<>();
    private Thread worker;
    private volatile boolean on = true;
    /** 暗いゲーム風の色にする（明るさを反転して、青みを足す）。 */
    final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

    MapTiles(Context context, Listener listener) {
        dir = new File(context.getCacheDir(), "tiles");
        this.listener = listener;
        ColorMatrix invert = new ColorMatrix(new float[] {
            -1, 0, 0, 0, 255,  0, -1, 0, 0, 255,  0, 0, -1, 0, 255,  0, 0, 0, 1, 0});
        ColorMatrix gray = new ColorMatrix();
        gray.setSaturation(0.15f);
        ColorMatrix tint = new ColorMatrix(new float[] {
            0.55f, 0, 0, 0, 0,  0, 0.68f, 0, 0, 4,  0, 0, 0.85f, 0, 12,  0, 0, 0, 1, 0});
        invert.postConcat(gray);
        invert.postConcat(tint);
        paint.setColorFilter(new ColorMatrixColorFilter(invert));
        // 宇宙のスキン：明るさを反転して紫に寄せ、道が星雲の筋のように光る。
        ColorMatrix space = new ColorMatrix(new float[] {
            -1, 0, 0, 0, 255,  0, -1, 0, 0, 255,  0, 0, -1, 0, 255,  0, 0, 0, 1, 0});
        ColorMatrix gray2 = new ColorMatrix();
        gray2.setSaturation(0);
        ColorMatrix violet = new ColorMatrix(new float[] {
            0.62f, 0, 0, 0, 6,  0, 0.48f, 0, 0, 0,  0, 0, 0.95f, 0, 18,  0, 0, 0, 0.85f, 0});
        space.postConcat(gray2);
        space.postConcat(violet);
        spacePaint.setColorFilter(new ColorMatrixColorFilter(space));
    }

    final Paint spacePaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    /** 画面のスレッドで呼ぶ。あればすぐ返し、なければ取りに行く（null を返す）。 */
    Bitmap get(int x, int y) {
        String key = ZOOM + "/" + x + "/" + y;
        Bitmap b = memory.get(key);
        if (b != null) return b;
        File f = file(key);
        if (f.exists()) {
            b = BitmapFactory.decodeFile(f.getPath());
            if (b != null) {
                memory.put(key, b);
                if (System.currentTimeMillis() - f.lastModified() > KEEP_MS) ask(key);
                return b;
            }
        }
        ask(key);
        return null;
    }

    void close() {
        on = false;
        if (worker != null) worker.interrupt();
    }

    private void ask(String key) {
        Long failed = failedAt.get(key);
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return;
        synchronized (queue) {
            if (!asked.add(key)) return;
            queue.add(key);
            queue.notifyAll();
        }
        if (worker == null) {
            worker = new Thread(new Runnable() { @Override public void run() { loop(); } }, "map-tiles");
            worker.setDaemon(true);
            worker.start();
        }
    }

    private void loop() {
        while (on) {
            String key;
            synchronized (queue) {
                while (queue.isEmpty() && on) {
                    try { queue.wait(); } catch (InterruptedException e) { return; }
                }
                key = queue.poll();
            }
            if (key == null) continue;
            boolean ok = fetch(key);
            synchronized (queue) { asked.remove(key); }
            if (!ok) {
                final String k = key;
                main.post(new Runnable() { @Override public void run() { failedAt.put(k, System.currentTimeMillis()); } });
            } else {
                main.post(new Runnable() { @Override public void run() { listener.onTile(); } });
            }
            try { Thread.sleep(GAP_MS); } catch (InterruptedException e) { return; }
        }
    }

    private boolean fetch(String key) {
        HttpsURLConnection c = null;
        try {
            c = (HttpsURLConnection) new URL(HOST + key + ".png").openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", AGENT);
            if (c.getResponseCode() != 200) return false;
            ByteArrayOutputStream out = new ByteArrayOutputStream(32 * 1024);
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > 512 * 1024) return false;
                }
            }
            byte[] data = out.toByteArray();
            if (BitmapFactory.decodeByteArray(data, 0, data.length) == null) return false;
            File f = file(key);
            File parent = f.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            File tmp = new File(f.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(data); }
            if (!tmp.renameTo(f)) return false;
            main.post(new Runnable() { @Override public void run() { memory.remove(key); } });
            trim();
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private File file(String key) { return new File(dir, key + ".png"); }

    /** 古いものから消して、MAX_BYTES 以下にする。 */
    private void trim() {
        java.util.List<File> all = new java.util.ArrayList<>();
        collect(dir, all);
        long total = 0;
        for (File f : all) total += f.length();
        if (total <= MAX_BYTES) return;
        File[] sorted = all.toArray(new File[0]);
        Arrays.sort(sorted, new Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
        });
        for (File f : sorted) {
            if (total <= MAX_BYTES * 0.8) break;
            total -= f.length();
            f.delete();
        }
    }

    private static void collect(File d, java.util.List<File> out) {
        File[] list = d.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collect(f, out);
            else out.add(f);
        }
    }
}
