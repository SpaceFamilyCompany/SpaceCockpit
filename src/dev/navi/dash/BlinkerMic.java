package dev.navi.dash;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;

/**
 * マイクでウインカーの音を聞く（試し）。音は保存も送信もしない。
 * ほかのアプリ（CarPlay の通話や Siri）がマイクを使うときは、そちらが優先され、こちらは無音になる。
 */
final class BlinkerMic {
    private final Blinker blinker = new Blinker();
    private volatile boolean running;
    private volatile long lastOn = -1;
    private Thread thread;

    /** ウインカーが鳴っているか、鳴り終わって HOLD_MS 以内か。 */
    boolean active(long now) {
        long t = lastOn;
        return t >= 0 && now - t < Blinker.HOLD_MS;
    }

    void start(Context context) {
        if (running) return;
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Health.event("BLINK mic no permission");
            return;
        }
        running = true;
        thread = new Thread(new Runnable() {
            @Override public void run() { listen(); }
        }, "blinker");
        thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void listen() {
        AudioRecord rec = null;
        try {
            int min = AudioRecord.getMinBufferSize(Blinker.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, Blinker.RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(min, Blinker.FRAME * 2 * 8));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                Health.event("BLINK mic unavailable");
                return;
            }
            rec.startRecording();
            Health.event("BLINK mic start");
            short[] buf = new short[Blinker.FRAME];
            boolean was = false;
            while (running) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) continue;
                boolean on = blinker.step(buf, n);
                long now = SystemClock.elapsedRealtime();
                if (on) lastOn = now;
                if (on != was) {
                    Health.event("BLINK " + (on ? "on" : "off") + " score=" + String.format(java.util.Locale.US, "%.2f", blinker.score()));
                    was = on;
                }
            }
        } catch (RuntimeException e) {
            Health.error("blinker", e);
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (RuntimeException ignored) { }
                rec.release();
            }
            Health.event("BLINK mic stop");
        }
    }
}
