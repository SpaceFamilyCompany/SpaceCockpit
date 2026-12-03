package dev.navi.dash;

/**
 * 車線レーダーの置き場所と大きさ。指で動かし、2本指で大きさを変える。
 * 位置は、映像の幅と高さを1とした、レーダーの左上の場所。-1 は最初の場所（左上）。
 */
final class RadarPlace {
    /** 大きさが1のときの、幅と高さ（dp）。 */
    static final float W = 110, H = 165;
    static final float MIN_SCALE = 0.7f, MAX_SCALE = 2.5f;
    float x = -1, y = -1, scale = 1;
    boolean full;

    /** 左上の場所（画素）。最初は、映像の左上（ナビ本体の丸いボタンの下）。 */
    float ox(float w, float m, float d) { return x < 0 ? m : x * w; }
    float oy(float h, float m, float d) { return y < 0 ? m + 40 * d : y * h; }

    /** 指で動かす。画面から出ないようにする。 */
    void move(float dx, float dy, float w, float h, float m, float d) {
        float pw = W * d * scale, ph = H * d * scale;
        float nx = Math.max(0, Math.min(w - pw, ox(w, m, d) + dx));
        float ny = Math.max(0, Math.min(h - ph, oy(h, m, d) + dy));
        x = nx / w;
        y = ny / h;
    }

    void zoom(float factor) { scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * factor)); }

    /** レーダーの上（少し広め）を押したか。 */
    boolean hit(float px, float py, float w, float h, float m, float d) {
        float l = ox(w, m, d), t = oy(h, m, d), pad = 10 * d;
        return px > l - pad && px < l + W * d * scale + pad && py > t - pad && py < t + H * d * scale + pad;
    }
}
