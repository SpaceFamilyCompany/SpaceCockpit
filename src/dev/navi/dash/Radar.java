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

    private Radar() { }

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
