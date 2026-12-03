package dev.navi.dash;

/**
 * 上から見た「車線レーダー」。見つけたものを、どの車線にいるか（横）と、おおよその距離（縦）で置く。
 * 映像の中の足元の高さから、遠近を戻して求める。距離は測っていないので、目安にすぎない。
 *
 * ものさしは、2026-12-03の高速の録画で、破線（線8m・すき間12m）から測った：
 * 地平線は映像の高さの0.589、距離 = 1.185 ÷（足元 − 0.589）m、
 * 自分の車線の真ん中は映像の幅の0.47、車線1本（約3.5m）は、映像の幅で（足元 − 0.589）÷ 0.69。
 * カメラの付け方を変えたら、測り直す。
 */
final class Radar {
    static final float HORIZON = 0.589f, SCALE_M = 1.185f, CENTER_X = 0.47f, LANE_K = 0.69f;
    /** これより遠いものは、レーダーに出さない（m）。 */
    static final float MAX_M = 50;

    /** 危険の段階。0=なし、1=注意（黄）、2=危険（赤）。 */
    static final int CLEAR = 0, CAUTION = 1, DANGER = 2;
    /** 自分の車線の半分の幅（車線1本＝1）。 */
    static final float OWN_HALF = 0.55f;
    /** 自分の車線で、赤は12mまで、黄は25mまで。 */
    static final float DANGER_M = 12, CAUTION_M = 25;
    /** となりの車線は、すぐ横（7m）だけ黄（割り込み）。 */
    static final float SIDE_HALF = 1.3f, SIDE_M = 7;

    private Radar() { }

    /** 足元の高さ（映像の上からの割合）から、距離（m）。地平線より上は MAX_M より遠い。 */
    static float meters(float bottom) {
        float b = Math.min(1, bottom) - HORIZON;
        return b <= SCALE_M / 1000 ? 1000 : SCALE_M / b;
    }

    /** 横の位置（車線の数）。自分の車線の真ん中が0、右がプラス。 */
    static float lane(float centerX, float bottom) {
        float b = Math.max(Math.min(1, bottom) - HORIZON, 0.01f);
        return (centerX - CENTER_X) / b * LANE_K;
    }

    static int zone(float lane, float meters) {
        float a = Math.abs(lane);
        if (a < OWN_HALF && meters < DANGER_M) return DANGER;
        if (a < OWN_HALF && meters < CAUTION_M) return CAUTION;
        if (a < SIDE_HALF && meters < SIDE_M) return CAUTION;
        return CLEAR;
    }

    static int zone(Tracker.Track t) {
        return zone(lane((t.left + t.right) / 2, t.bottom), meters(t.bottom));
    }

    /** 道に重ねるとき：距離 m の地面が、映像のどの高さか（上からの割合）。 */
    static float rowAt(float meters) { return HORIZON + SCALE_M / meters; }

    /** 道に重ねるとき：車線 lane・距離 m の地面が、映像のどの横の位置か（左からの割合）。 */
    static float xAt(float lane, float meters) { return CENTER_X + lane * (SCALE_M / meters) / LANE_K; }
}
