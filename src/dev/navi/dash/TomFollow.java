package dev.navi.dash;

/**
 * 車内カメラの中で猫を追い、大きく見せる範囲を決める。位置は映像の左上を0、右下を1とした割合。
 * カメラは動かせないので、映像の切り出し位置と拡大率をなめらかに動かす。
 */
class TomFollow {
    static final float MAX_ZOOM = 2f;
    /** 見失っても、この間は同じ場所を映し続ける。 */
    static final long HOLD_MS = 2000;
    /** これだけ続けて、はっきり映っていれば、残す場面とみなす。 */
    static final long SHOT_MS = 2000, GAP_MS = 1500;
    static final float SHOT_SCORE = 0.5f, SHOT_AREA = 0.03f;

    /** これより小さい位置と拡大の変化は追わない。AIの枠の細かい揺れで、画面が揺れないようにする。 */
    static final float STILL = 0.05f, STILL_ZOOM = 0.2f;
    /** 追いつく速さ（ミリ秒）。拡大は、位置よりゆっくり変える。 */
    private static final float PAN_MS = 350, ZOOM_MS = 700;

    private float x = 0.5f, y = 0.5f, zoom = 1f;
    private float vx, vy, vz;
    private float goalX = 0.5f, goalY = 0.5f, goalZoom = 1f;
    private long seen = -1, moved = -1, goodFrom = -1, goodAt = -1;
    private Detection last;

    /** AIの結果を1回渡す。found がなければ null。残す場面になったら true。 */
    boolean found(Detection cat, long now) {
        if (cat == null) return false;
        last = cat;
        seen = now;
        float cx = (cat.left + cat.right) / 2, cy = (cat.top + cat.bottom) / 2;
        if (Math.abs(cx - goalX) > STILL) goalX = cx;
        if (Math.abs(cy - goalY) > STILL) goalY = cy;
        // 猫が映像の高さの6割ほどに見える拡大率。
        float size = Math.max(cat.right - cat.left, cat.bottom - cat.top);
        float wanted = Math.max(1f, Math.min(MAX_ZOOM, 0.6f / size));
        if (Math.abs(wanted - goalZoom) > STILL_ZOOM) goalZoom = wanted;
        boolean clear = cat.score >= SHOT_SCORE
                && (cat.right - cat.left) * (cat.bottom - cat.top) >= SHOT_AREA;
        if (!clear) return false;
        if (goodAt < 0 || now - goodAt > GAP_MS) goodFrom = now;
        goodAt = now;
        return now - goodFrom >= SHOT_MS;
    }

    /** 画面を描き直す前に呼ぶ。 */
    void move(long now) {
        if (seen < 0 || now - seen > HOLD_MS) {
            goalX = goalY = 0.5f;
            goalZoom = 1f;
            last = null;
        }
        // 動き出しと止まり際がなめらかで、行き過ぎないばね。
        float dt = moved < 0 ? 0 : Math.min(100, now - moved);
        moved = now;
        float[] p = spring(x, vx, goalX, dt / PAN_MS), q = spring(y, vy, goalY, dt / PAN_MS);
        float[] z = spring(zoom, vz, goalZoom, dt / ZOOM_MS);
        x = p[0];
        vx = p[1];
        y = q[0];
        vy = q[1];
        zoom = z[0];
        vz = z[1];
    }

    private static float[] spring(float at, float speed, float goal, float t) {
        float d = at - goal, e = (float) Math.exp(-t), c = speed + d;
        return new float[] {goal + (d + c * t) * e, (speed - c * t) * e};
    }

    float zoom() { return zoom; }

    /** 拡大した映像の左上をずらす量（幅 size に対して）。端より外は見せない。 */
    static float shift(float center, float zoom, float size) {
        return Math.max(size - zoom * size, Math.min(0, size / 2 - zoom * center * size));
    }

    float shiftX(float width) { return shift(x, zoom, width); }

    float shiftY(float height) { return shift(y, zoom, height); }

    Detection cat() { return last; }

    void clear() {
        x = y = goalX = goalY = 0.5f;
        zoom = goalZoom = 1f;
        vx = vy = vz = 0;
        seen = moved = goodFrom = goodAt = -1;
        last = null;
    }
}
