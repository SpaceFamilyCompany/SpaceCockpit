package dev.navi.dash;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

/**
 * 日本語の声（端末の読み上げ）。声を出す間だけ、音楽の音を小さくする。
 * 日本語の声が入っていなければ、使えないままにして、音と画面の文字だけにする。
 */
final class Speaker {
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private TextToSpeech tts;
    private volatile boolean ready, speaking;

    Speaker(Context context) {
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs).build();
        tts = new TextToSpeech(context.getApplicationContext(), new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    Health.event("SPEAK init failed");
                    return;
                }
                int r = tts.setLanguage(Locale.JAPAN);
                ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                tts.setAudioAttributes(attrs);
                Health.event("SPEAK ready=" + ready + " lang=" + r);
            }
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { speaking = true; }
            @Override public void onDone(String id) { done(); }
            @Override public void onError(String id) { done(); }
        });
    }

    private void done() {
        speaking = false;
        audio.abandonAudioFocusRequest(focus);
    }

    boolean ready() { return ready; }
    boolean speaking() { return speaking; }

    void say(String text) {
        if (!ready || tts == null) return;
        audio.requestAudioFocus(focus);
        speaking = true;
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "n" + System.nanoTime());
    }

    void hush() {
        if (tts != null) tts.stop();
        done();
    }

    /** 通話中か（電話の音の状態から見る。権限は要らない）。 */
    boolean inCall() {
        int mode = audio.getMode();
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION;
    }

    void release() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        tts = null;
        ready = false;
        audio.abandonAudioFocusRequest(focus);
    }
}
