package dev.navi.dash;

/**
 * 戦闘機のレーダーのような、上から見た小さな扇。自分の車を扇の要に置き、見つけたものを、
 * 向き（映像の左右の位置）と、おおよその遠さ（足元が映像の下にあるほど近い）で点にする。
 * 距離は測っていないので、目安にすぎない。
 */
final class Radar {
    /** 扇の半分の角度（度）。映像の左端と右端が、扇の両端になる。 */
    static final float HALF_DEG = 45;
    /** 足元がこの高さ（映像の上からの割合）より上なら、いちばん遠い所に置く。 */
    static final float FAR_BOTTOM = 0.45f;

    /** 危険の段階。0=なし、1=注意（黄）、2=危険（赤）。 */
    static final int CLEAR = 0, CAUTION = 1, DANGER = 2;
    /** 赤の範囲：すぐ前（遠さ0.25まで、正面から左右15度まで）。 */
    static final float DANGER_RANGE = 0.25f, DANGER_DEG = 15;
    /** 黄の範囲：少し先（遠さ0.5まで、左右25度まで）。 */
    static final float CAUTION_RANGE = 0.5f, CAUTION_DEG = 25;

    private Radar() { }

    /** 向きと遠さから、危険の段階を決める。距離は目安なので、見た目の補助にとどめる。 */
    static int zone(float angle, float range) {
        float a = Math.abs(angle);
        if (range <= DANGER_RANGE && a <= DANGER_DEG) return DANGER;
        if (range <= CAUTION_RANGE && a <= CAUTION_DEG) return CAUTION;
        return CLEAR;
    }

    /** 向き。真ん中が0度、右がプラス。 */
    static float angle(float centerX) {
        float x = Math.max(0, Math.min(1, centerX));
        return (x - 0.5f) * 2 * HALF_DEG;
    }

    /** 遠さ。0が自分の車のすぐ前、1が扇の端。 */
    static float range(float bottom) {
        float b = Math.max(FAR_BOTTOM, Math.min(1, bottom));
        return (1 - b) / (1 - FAR_BOTTOM);
    }

    // ---- メートルで出す計算（#7）。まだ画面にはつないでいない。距離は目安で、安全の判断に使わない ----

    /** 車の幅の仮定（m）。軽自動車は約1.48m。 */
    static final float VEHICLE_WIDTH_M = 1.7f;
    /** 足元から出した距離と、幅から出した距離が、この倍率より食い違ったら、幅のほうを使う。 */
    static final float DISAGREE = 1.5f;
    /** 足元が地平線より上、または地平線にほぼ重なるときに返す、いちばん遠い距離（m）。 */
    static final float FAR_M = 200;

    /** 縦の焦点距離（映像の高さを1とした値）。 */
    static float focal(float fovDeg) {
        return (float) (0.5 / Math.tan(Math.toRadians(fovDeg) / 2));
    }

    /**
     * 足元の高さから距離（m）を出す。平らな地面を仮定する。
     * @param bottom  足元の高さ（映像の上からの割合）
     * @param camH    カメラの地面からの高さ（m）
     * @param vFovDeg 縦の画角（度）
     * @param horizon 地平線が映る高さ（映像の上からの割合）
     */
    static float distanceFromFoot(float bottom, float camH, float vFovDeg, float horizon) {
        float dy = bottom - horizon;
        if (dy <= 0) return FAR_M;
        return Math.min(FAR_M, camH * focal(vFovDeg) / dy);
    }

    /** 向き（度）。真ん中が0度、右がプラス。実際の横の画角から、角度で出す。 */
    static float bearing(float centerX, float hFovDeg) {
        float x = Math.max(0, Math.min(1, centerX));
        return (float) Math.toDegrees(Math.atan((x - 0.5f) / focal(hFovDeg)));
    }

    /** 車の幅から距離（m）を出す。幅は映像の幅に対する割合。 */
    static float distanceFromWidth(float widthFrac, float hFovDeg, float vehicleWidthM) {
        if (widthFrac <= 0) return FAR_M;
        return Math.min(FAR_M, vehicleWidthM * focal(hFovDeg) / widthFrac);
    }

    /**
     * 車の距離。足元から出した値と幅から出した値が大きく食い違うときは、
     * 坂や揺れで地平線がずれたと見て、幅のほうを使う。
     */
    static float vehicleDistance(float foot, float byWidth) {
        float hi = Math.max(foot, byWidth), lo = Math.min(foot, byWidth);
        if (lo <= 0 || hi / lo > DISAGREE) return byWidth;
        return foot;
    }
}
