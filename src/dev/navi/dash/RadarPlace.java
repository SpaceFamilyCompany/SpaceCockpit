package dev.navi.dash;

/**
 * レーダーの置き場所と大きさ。指で動かし、2本指で大きさを変える。
 * 位置は、映像の幅と高さを1とした、扇の要（自分の車）の場所。-1 は最初の場所（左上）。
 */
final class RadarPlace {
    static final float MIN_SCALE = 0.6f, MAX_SCALE = 3f;
    float x = -1, y = -1, scale = 1;
    boolean full;

    /** 要の場所（画素）。最初は、左上の今までの場所。 */
    float ox(float w, float m, float d) { return x < 0 ? m + 100 * d : x * w; }
    float oy(float h, float m, float d) { return y < 0 ? m + 150 * d : y * h; }

    /** 指で動かす。扇が画面から出ないように、要を画面の中にとどめる。 */
    void move(float dx, float dy, float w, float h, float m, float d) {
        float r = 90 * d * scale;
        float nx = ox(w, m, d) + dx, ny = oy(h, m, d) + dy;
        nx = Math.max(r * 0.75f, Math.min(w - r * 0.75f, nx));
        ny = Math.max(r, Math.min(h - 10 * d, ny));
        x = nx / w;
        y = ny / h;
    }

    void zoom(float factor) { scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * factor)); }

    /** 扇の上（少し広め）を押したか。全画面のときは、どこでもレーダーではない（映像の操作を残す）。 */
    boolean hit(float px, float py, float w, float h, float m, float d) {
        if (full) return false;
        float r = 90 * d * scale, ox = ox(w, m, d), oy = oy(h, m, d), pad = 12 * d;
        return px > ox - r - pad && px < ox + r + pad && py > oy - r - pad && py < oy + 16 * d;
    }
}
