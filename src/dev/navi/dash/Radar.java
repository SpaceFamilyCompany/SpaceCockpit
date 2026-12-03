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
}
