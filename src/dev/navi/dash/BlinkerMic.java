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
 * ほかのアプリ（CarPlay の通話、Siri、iPhoneの音声入力）がマイクを使い始めたら、すぐにマイクを手放し、
 * 使い終わって30秒たってから、また聞き始める。
 */
final class BlinkerMic {
    private static final long BACK_MS = 30000;
    private Context context;
    private android.media.AudioManager audio;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile int mySession = -1;
    private boolean wanted, yielded;
    private final Runnable resume = new Runnable() {
        @Override public void run() {
            if (wanted && yielded && !othersRecording()) { yielded = false; begin(); }
        }
    };
    private final android.media.AudioManager.AudioRecordingCallback watch =
            new android.media.AudioManager.AudioRecordingCallback() {
        @Override public void onRecordingConfigChanged(java.util.List<android.media.AudioRecordingConfiguration> list) {
            if (!wanted) return;
            if (othersRecording()) {
                main.removeCallbacks(resume);
                if (!yielded) {
                    yielded = true;
                    halt();
                    Health.event("BLINK mic yield (other app)");
                }
            } else if (yielded) {
                main.removeCallbacks(resume);
                main.postDelayed(resume, BACK_MS);
            }
        }
    };

    /** 自分以外に、マイクを使っているものがあるか。 */
    private boolean othersRecording() {
        if (audio == null) return false;
        for (android.media.AudioRecordingConfiguration c : audio.getActiveRecordingConfigurations()) {
            if (c.getClientAudioSessionId() != mySession) return true;
        }
        return false;
    }
    private final Blinker blinker = new Blinker();
    private volatile boolean running;
    /** 聞き始めるたびに増やす。古いスレッドが、新しく始めた後も聞き続けないように。 */
    private volatile int generation;
    private volatile long lastOn = -1;
    private Thread thread;

    /** ウインカーが鳴っているか、鳴り終わって HOLD_MS 以内か。 */
    boolean active(long now) {
        long t = lastOn;
        return t >= 0 && now - t < Blinker.HOLD_MS;
    }

    void start(Context context) {
        this.context = context.getApplicationContext();
        if (audio == null) {
            audio = (android.media.AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
            audio.registerAudioRecordingCallback(watch, main);
        }
        wanted = true;
        if (othersRecording()) { yielded = true; Health.event("BLINK mic wait (other app)"); return; }
        begin();
    }

    private void begin() {
        Context context = this.context;
        if (running || context == null) return;
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Health.event("BLINK mic no permission");
            return;
        }
        running = true;
        final int gen = ++generation;
        thread = new Thread(new Runnable() {
            @Override public void run() { listen(gen); }
        }, "blinker");
        thread.start();
    }

    /** 覚えたウインカーの間隔を消して、最初の数回から覚え直す。 */
    void relearn() {
        relearnAsked = true;
        Health.event("BLINK relearn");
    }
    private volatile boolean relearnAsked;

    void stop() {
        wanted = false;
        yielded = false;
        main.removeCallbacks(resume);
        if (audio != null) audio.unregisterAudioRecordingCallback(watch);
        audio = null;
        halt();
    }

    private void halt() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void listen(int gen) {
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
            mySession = rec.getAudioSessionId();
            rec.startRecording();
            Health.event("BLINK mic start");
            final android.content.SharedPreferences prefs =
                    context.getSharedPreferences("dash", Context.MODE_PRIVATE);
            blinker.learned = prefs.getInt(OverlayService.BLINK_LAG, 0);
            int saved = blinker.learned;
            short[] buf = new short[Blinker.FRAME];
            boolean was = false;
            while (running && gen == generation) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) continue;
                if (relearnAsked) {
                    relearnAsked = false;
                    blinker.relearn();
                }
                boolean on = blinker.step(buf, n);
                if (blinker.learned != saved) {
                    saved = blinker.learned;
                    prefs.edit().putInt(OverlayService.BLINK_LAG, saved).apply();
                    Health.event("BLINK learned lag=" + saved + " perMin=" + Blinker.perMinute(saved));
                }
                long now = SystemClock.elapsedRealtime();
                if (on) lastOn = now;
                if (on != was) {
                    Health.event("BLINK " + (on ? "on" : "off") + " score=" + String.format(java.util.Locale.US, "%.2f", blinker.score())
                            + " lag=" + blinker.bestLag());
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
