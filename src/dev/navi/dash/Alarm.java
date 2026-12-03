package dev.navi.dash;

/**
 * 全部の警告で共通の鳴らし方。危険度はピの回数（1〜3）。鳴りすぎると聞かなくなるので間隔を空け、
 * より危険なものだけが先に鳴らせる。録画で確かめていない判定は、ここにつながない。
 */
class Alarm {
    static final int NOTICE = 1, WARNING = 2, DANGER = 3;
    /** 同じか低い危険度を、次に鳴らすまでの時間。 */
    static final long QUIET_MS = 5000;
    static final int BEEP_MS = 100, PAUSE_MS = 80;

    private long at = -1;
    private int level;

    /** 鳴らすピの回数。鳴らさないときは 0。 */
    int ask(int wanted, long now) {
        if (wanted < NOTICE || wanted > DANGER) return 0;
        if (at >= 0) {
            long since = now - at;
            if (since < QUIET_MS && wanted <= level) return 0;
        }
        at = now;
        level = wanted;
        return wanted;
    }
}
