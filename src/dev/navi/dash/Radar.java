package dev.navi.dash;

/**
 * 上から見た「車線レーダー」。見つけたものを、どの車線にいるか（横）と、おおよその距離（縦）で置く。
 * 映像の中の足元の高さから、遠近を戻して求める。距離は測っていないので、目安にすぎない。
 *
 * ものさしは、2026-12-03の高速の録画で、破線（線8m・すき間12m）から測った：
 * 地平線は映像の高さの0.589、距離 = 1.185 ÷（足元 − 0.589）m、
 * 自分の車線の真ん中は映像の幅の0.47、車線1本（約3.5m）は、映像の幅で（足元 − 0.589）÷ 0.69。
 * カメラの付け方を変えたら、測り直す。
 *
 * ものさしは「録画の映像全体」の割合。画面では、下の文字を隠すために映像の下を切り、横も少し切って出している。
 * 見つけた枠は画面の割合なので、{@link #view} で教えてもらった対応で、録画の割合に直してから測る。
 * これを忘れていて、遠くのものが近く出ていた（30mの車が約13m。2026-12-03 夜の走行で所長と気づいた）。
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

    /** 画面の割合 → 録画の割合：x = 画面x × sx + ox、y = 画面y × sy + oy。最初は同じ（テストと録画の解析）。 */
    private static float sx = 1, ox = 0, sy = 1, oy = 0;

    /** カメラの画面の大きさが決まったときに呼ぶ。vw×vh の画面に、frameW×frameH の映像を、上と横の真ん中をそろえて出している。 */
    static void view(float vw, float vh, float frameW, float frameH) { view(vw, vh, frameW, frameH, 0); }

    /** top は、画面の上端より上に隠れている映像の高さ（映像の画素）。下をそろえて出すときに使う。 */
    static void view(float vw, float vh, float frameW, float frameH, float top) {
        if (vw <= 0 || vh <= 0 || frameW <= 0 || frameH <= 0) return;
        sx = vw / frameW;
        ox = (frameW - vw) / 2 / frameW;
        sy = vh / frameH;
        oy = top / frameH;
    }

    /** 録画の割合に戻す前の状態（テスト用）。 */
    static void resetView() { sx = 1; ox = 0; sy = 1; oy = 0; }

    static float frameX(float viewX) { return viewX * sx + ox; }
    static float frameY(float viewY) { return viewY * sy + oy; }
    static float viewX(float frameX) { return (frameX - ox) / sx; }
    static float viewY(float frameY) { return (frameY - oy) / sy; }

    /** 足元の高さ（映像の上からの割合）から、距離（m）。地平線より上は MAX_M より遠い。 */
    static float meters(float bottom) {
        float b = Math.min(1, frameY(bottom)) - HORIZON;
        return b <= SCALE_M / 1000 ? 1000 : SCALE_M / b;
    }

    /** 横の位置（車線の数）。自分の車線の真ん中が0、右がプラス。 */
    static float lane(float centerX, float bottom) {
        float b = Math.max(Math.min(1, frameY(bottom)) - HORIZON, 0.01f);
        return (frameX(centerX) - CENTER_X) / b * LANE_K;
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
    static float rowAt(float meters) { return viewY(HORIZON + SCALE_M / meters); }

    /** 道に重ねるとき：車線 lane・距離 m の地面が、映像のどの横の位置か（左からの割合）。 */
    static float xAt(float lane, float meters) { return viewX(CENTER_X + lane * (SCALE_M / meters) / LANE_K); }
}
