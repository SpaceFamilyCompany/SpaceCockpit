package dev.navi.dash;

import java.util.HashMap;
import java.util.Map;

/**
 * 知らせの係（V2）。判定する部品が出した知らせの候補を、優先順位と、うるさくしない決まりで並べ、
 * 音（ピ・ピピ・ピピピ）と声と画面の短い文字で出す。知らせは運転の補助で、鳴らないことは安全の意味ではない。
 *
 * 順位：危険（ピピピ、声は重ねない）＞ 注意（ピピ）＞ 標識（ピのあとに短い声）＞ 近くの場所（声だけ）。
 */
final class Notifier {
    static final int PLACE = 0, SIGN = 1, CAUTION = 2, DANGER = 3;
    /** 同じ知らせを、もう一度出すまでの時間。 */
    static final long REPEAT_ALERT_MS = 5000, REPEAT_SIGN_MS = 60000, REPEAT_PLACE_MS = 10 * 60000;
    /** 画面の文字を出しておく時間。 */
    static final long SHOW_MS = 3000;

    /** 実際に音や声を出すところ。テストでは、ここを差し替える。 */
    interface Out {
        void beep(int count);
        void say(String text);
        void hush();
        boolean speaking();
        boolean inCall();
        void show(String text, int kind);
    }

    private final Out out;
    private final Alarm alarm = new Alarm();
    private final Map<String, Long> last = new HashMap<>();
    boolean voiceOn = true;

    Notifier(Out out) { this.out = out; }

    /** 知らせの候補。key は同じ知らせを見分ける名前。出したら true。 */
    boolean post(int kind, String key, String text, long now) {
        Long before = last.get(key);
        long repeat = kind >= CAUTION ? REPEAT_ALERT_MS : kind == SIGN ? REPEAT_SIGN_MS : REPEAT_PLACE_MS;
        if (before != null && now - before < repeat) return false;
        boolean call = out.inCall();
        if (kind >= CAUTION) {
            // 通話中は、危険の音だけ。
            if (call && kind < DANGER) return false;
            int count = alarm.ask(kind == DANGER ? Alarm.DANGER : Alarm.WARNING, now);
            if (count == 0) return false;
            // 声の途中なら、声を止めて、警告の音を先に出す。
            if (out.speaking()) out.hush();
            out.beep(count);
        } else {
            if (call) return false;
            // 危険や注意の直後は、声を重ねない。
            if (out.speaking()) return false;
            if (kind == SIGN) out.beep(1);
            if (voiceOn) out.say(text);
        }
        last.put(key, now);
        out.show(text, kind);
        return true;
    }
}
