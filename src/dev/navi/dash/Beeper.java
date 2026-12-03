package dev.navi.dash;

import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;

/** ピ、ピピ、ピピピを鳴らす。画面のスレッドだけで使う。 */
class Beeper {
    private final Handler handler;
    private final Alarm alarm = new Alarm();
    private ToneGenerator tone;
    private final Runnable beep = new Runnable() {
        @Override public void run() {
            if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, Alarm.BEEP_MS);
        }
    };

    Beeper(Handler handler) { this.handler = handler; }

    void warn(int level, long now) {
        int count = alarm.ask(level, now);
        if (count == 0) return;
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
        } catch (RuntimeException e) {
            Health.error("beeper", e);
            return;
        }
        handler.removeCallbacks(beep);
        for (int i = 0; i < count; i++) {
            handler.postDelayed(beep, i * (long) (Alarm.BEEP_MS + Alarm.PAUSE_MS));
        }
        Health.event("ALARM level=" + level);
    }

    /** 回数だけ鳴らす（知らせの係が、うるさくしない決まりを済ませたあとに使う）。 */
    void play(int count) {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
        } catch (RuntimeException e) {
            Health.error("beeper", e);
            return;
        }
        handler.removeCallbacks(beep);
        for (int i = 0; i < count; i++) {
            handler.postDelayed(beep, i * (long) (Alarm.BEEP_MS + Alarm.PAUSE_MS));
        }
    }

    void release() {
        handler.removeCallbacks(beep);
        if (tone != null) tone.release();
        tone = null;
    }
}
