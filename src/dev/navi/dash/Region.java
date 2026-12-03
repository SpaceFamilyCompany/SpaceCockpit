package dev.navi.dash;

/**
 * AIに渡す範囲。画面に出ている映像の、左上を0、右下を1とした割合。
 * 全体を縮めると遠くの人が小さくなりすぎるので、左と右を交互に拡大して調べる。
 * 夜の録画で比べ、人を見つけた数と、前の車が切れにくいことの両方から大きさを決めた。
 */
final class Region {
    static final Region ALL = new Region(0, 0, 1, 1);
    static final Region LEFT = new Region(0, 0.171f, 0.605f, 0.842f);
    static final Region RIGHT = new Region(0.395f, 0.171f, 1, 0.842f);
    /** 左と右が重なる幅。これより細いものは、どちらかに全体が入る。 */
    static final float SHARED = LEFT.right - RIGHT.left;
    private static final float TOUCH = 0.004f;

    final float left, top, right, bottom;

    private Region(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    float width() { return right - left; }

    float height() { return bottom - top; }

    /** 画面の端ではなく、範囲の境目で切れた枠か。反対側に全体が入らないほど大きいものは残す。 */
    boolean cut(float l, float r) {
        boolean touches = (left > 0 && l <= left + TOUCH) || (right < 1 && r >= right - TOUCH);
        return touches && r - l < SHARED;
    }

    /** その範囲を調べれば、全体が見えるはずのものか。左右と上下の境目に近いものは、あてにしない。 */
    boolean covers(Detection d) {
        float m = 0.01f;
        return (left <= 0 || d.left >= left + m) && (right >= 1 || d.right <= right - m)
                && (top <= 0 || d.top >= top) && (bottom >= 1 || (d.top + d.bottom) / 2 <= bottom);
    }
}
