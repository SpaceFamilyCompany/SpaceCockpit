package dev.navi.dash;

/** 画面の左上の角を、3秒以内に7回押したかを数える。どの画面に触れても、同じ数を使う。 */
final class CornerTaps {
    static final int TAPS = 7, SIZE_PX = 120;
    static final long WITHIN_MS = 3000;

    private int count;
    private long firstAt;

    /** 指を置いたとき（画面全体の座標）。7回目なら true。 */
    boolean down(float rawX, float rawY, long now) {
        if (rawX > SIZE_PX || rawY > SIZE_PX) {
            count = 0;
            return false;
        }
        if (count == 0 || now - firstAt > WITHIN_MS) {
            count = 0;
            firstAt = now;
        }
        if (++count < TAPS) return false;
        count = 0;
        return true;
    }

    static final CornerTaps SHARED = new CornerTaps();
}
