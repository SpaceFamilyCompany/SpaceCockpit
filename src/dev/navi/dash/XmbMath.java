package dev.navi.dash;

/** スペースダッシュボード（026）のメニューと同じ、指の動きの決め方。画面の部品とは分けて、テストする。 */
final class XmbMath {
    /** 種類1つの幅（dp）。 */
    static final float STEP = 76;
    /** 1回のはじきで進むのは、3つまで。 */
    static final int MAX_STEPS = 3;

    private XmbMath() { }

    /** 両端では、ゴムのように重くする。 */
    static float rubber(int at, int count, float dx) {
        return (at == 0 && dx > 0) || (at == count - 1 && dx < 0) ? dx * 0.35f : dx;
    }

    /** 指を離したときに進む数。dx は動いた量、v は離す直前の速さ（dp/ms）。 */
    static int steps(int at, int count, float dx, float v) {
        return steps(at, count, dx, v, STEP);
    }

    /** 種類1つの幅を指定する版（列を固定して、枠だけを動かすとき）。 */
    static int steps(int at, int count, float dx, float v, float step) {
        float go = rubber(at, count, dx) + v * 150;
        int s = Math.max(-MAX_STEPS, Math.min(MAX_STEPS, -Math.round(go / step)));
        return Math.max(-at, Math.min(count - 1 - at, s));
    }

    /** 引きずらなかったときの、短いスワイプ。左右なら ±1、上下なら ±10、ほかは 0。 */
    static int swipe(float dx, float dy) {
        if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy) * 1.5f) return dx < 0 ? 1 : -1;
        if (Math.abs(dy) > 40 && Math.abs(dy) > Math.abs(dx) * 1.5f) return dy < 0 ? 10 : -10;
        return 0;
    }
}
