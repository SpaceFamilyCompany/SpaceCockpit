package dev.navi.dash;

import android.os.Handler;
import android.os.HandlerThread;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 前のカメラで見つけたもの（枠とレーダーの範囲）と、はみ出しの知らせを、時刻つきで残す。
 * 録画には描き込まず、あとでMacで、録画のファイル名の時刻と合わせて、枠とレーダーを重ねた動画を作る。
 * 1時間ごとに1つのファイル（trace-yyyyMMdd-HH.txt）。3日より古いものは消す。
 *
 * 1行の形：時刻（エポックミリ秒） 種類,左,上,右,下,範囲;... （位置は映像の幅と高さを1とする）
 * はみ出し：時刻 LANE 段階
 */
final class Trace {
    static final long KEEP_MS = 3L * 24 * 3600 * 1000;
    private final File dir;
    private final HandlerThread thread = new HandlerThread("trace");
    private final Handler worker;
    private Writer out;
    private String hour;

    Trace(File dir) {
        this.dir = dir;
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(new Runnable() {
            @Override public void run() { prune(); }
        });
    }

    void objects(long wall, List<Tracker.Track> tracks) {
        if (tracks.isEmpty()) return;
        write(wall, line(tracks));
    }

    void lane(long wall, int level) { write(wall, "LANE " + level); }

    static String line(List<Tracker.Track> tracks) {
        StringBuilder b = new StringBuilder();
        for (Tracker.Track t : tracks) {
            if (b.length() > 0) b.append(';');
            int zone = Radar.zone(Radar.angle((t.left + t.right) / 2), Radar.range(t.bottom));
            b.append(String.format(Locale.US, "%d,%.3f,%.3f,%.3f,%.3f,%d",
                    t.kind, t.left, t.top, t.right, t.bottom, zone));
        }
        return b.toString();
    }

    private void write(final long wall, final String text) {
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    String h = new SimpleDateFormat("yyyyMMdd-HH", Locale.US).format(new Date(wall));
                    if (!h.equals(hour)) {
                        close();
                        if (!dir.isDirectory() && !dir.mkdirs()) return;
                        out = new FileWriter(new File(dir, "trace-" + h + ".txt"), true);
                        hour = h;
                    }
                    out.write(wall + " " + text + "\n");
                } catch (IOException e) {
                    Health.error("trace", e);
                    close();
                }
            }
        });
    }

    /** 書きためたものを、ファイルへ出す。数秒ごとに呼ぶ。 */
    void flush() {
        worker.post(new Runnable() {
            @Override public void run() {
                try { if (out != null) out.flush(); } catch (IOException e) { close(); }
            }
        });
    }

    void release() {
        worker.post(new Runnable() {
            @Override public void run() { close(); }
        });
        thread.quitSafely();
    }

    private void close() {
        if (out != null) {
            try { out.close(); } catch (IOException ignored) { }
        }
        out = null;
        hour = null;
    }

    private void prune() {
        File[] files = dir.listFiles();
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File f : files) {
            if (f.getName().startsWith("trace-") && now - f.lastModified() > KEEP_MS && !f.delete()) {
                Health.event("TRACE could not delete " + f.getName());
            }
        }
    }
}
