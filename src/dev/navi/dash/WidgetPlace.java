package dev.navi.dash;

/**
 * カメラの上に浮かぶ部品（レーダー、速さ、見つけた数、本体の様子、録画の印）の、置き場所と大きさ。
 * 指で動かし、2本指で大きさを変える。位置は、映像の幅と高さを1とした左上。-1 は最初の場所。
 */
final class WidgetPlace {
    static final int LEFT = 0, CENTER = 1, RIGHT = 2;
    static final float MIN_SCALE = 0.6f, MAX_SCALE = 2.5f;
    /** 保存に使う名前。 */
    final String key;
    /** 大きさが1のときの、幅と高さ（dp）。 */
    final float baseW, baseH;
    /** 最初の場所：横の寄せ方と、端からのずれ（dp）、上からの位置（dp、余白の下から）。 */
    private final int align;
    private final float dx, top;
    float x = -1, y = -1, scale = 1;

    WidgetPlace(String key, float baseW, float baseH, int align, float dx, float top) {
        this.key = key;
        this.baseW = baseW;
        this.baseH = baseH;
        this.align = align;
        this.dx = dx;
        this.top = top;
    }

    float width(float d) { return baseW * d * scale; }
    float height(float d) { return baseH * d * scale; }

    float ox(float w, float m, float d) {
        if (x >= 0) return x * w;
        if (align == CENTER) return w / 2 - width(d) / 2 + dx * d;
        if (align == RIGHT) return w - m - width(d) - dx * d;
        return m + dx * d;
    }

    float oy(float h, float m, float d) { return y >= 0 ? y * h : m + top * d; }

    /** 指で動かす。画面から出ないようにする。 */
    void move(float mx, float my, float w, float h, float m, float d) {
        float nx = Math.max(0, Math.min(w - width(d), ox(w, m, d) + mx));
        float ny = Math.max(0, Math.min(h - height(d), oy(h, m, d) + my));
        x = nx / w;
        y = ny / h;
    }

    void zoom(float factor) { scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * factor)); }

    /** 最初の場所と大きさに戻す。 */
    void reset() {
        x = -1;
        y = -1;
        scale = 1;
    }

    /** 部品の上（少し広め）を押したか。 */
    boolean hit(float px, float py, float w, float h, float m, float d) {
        float l = ox(w, m, d), t = oy(h, m, d), pad = 10 * d;
        return px > l - pad && px < l + width(d) + pad && py > t - pad && py < t + height(d) + pad;
    }
}
