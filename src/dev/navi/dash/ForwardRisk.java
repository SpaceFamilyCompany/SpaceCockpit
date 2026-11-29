package dev.navi.dash;

/**
 * 前の車が急に近づいているかを、映像の中での大きさの変わり方から見積もる。
 * 実験用で、結果は記録して後で確かめるだけ。音・表示・車の操作にはつなげない。
 * 「NONE」は安全という意味ではない。見つけられないときも、分からないときも NONE になる。
 */
class ForwardRisk {
    enum Level { NONE, CAUTION, DANGER }

    private static final int SIZE = 12;            // 使う記録の数
    private static final long WINDOW_MS = 900;     // 大きさの変化を見る時間
    private static final long MIN_SPAN_MS = 400;
    private static final long GAP_MS = 350;        // これ以上見失ったら、最初からやり直す
    private static final float MIN_HEIGHT = 0.06f; // 画面の高さに対する割合。遠すぎる車は使わない
    private static final float MAX_JUMP = 1.35f;   // 1コマでこれ以上変わったら、別の車とみなす
    private static final float DANGER_S = 1.6f, CAUTION_S = 2.8f;
    private static final int CONFIRM = 3;          // 続けて確かめる回数

    private final long[] at = new long[SIZE];
    private final double[] logHeight = new double[SIZE];
    private int count, dangerHits, cautionHits;
    private float ttc = Float.POSITIVE_INFINITY;

    void reset() {
        count = dangerHits = cautionHits = 0;
        ttc = Float.POSITIVE_INFINITY;
    }

    /** 今の近づき方のまま進んだときに、ぶつかるまでの秒数の目安。近づいていなければ無限大。 */
    float ttc() { return ttc; }

    /** height は、前の車の高さ（画面の高さに対する 0〜1）。見つからないときは 0。 */
    Level push(float height, float confidence, long now) {
        if (count > 0 && (now <= at[count - 1] || now - at[count - 1] > GAP_MS)) reset();
        if (!(height >= MIN_HEIGHT && height <= 1f) || !(confidence >= 0.5f)) return Level.NONE;
        double value = Math.log(height);
        if (count > 0 && Math.abs(value - logHeight[count - 1]) > Math.log(MAX_JUMP)) reset();

        int from = 0;
        while (from < count && (now - at[from] > WINDOW_MS || count - from >= SIZE)) from++;
        for (int i = from; i < count; i++) {
            at[i - from] = at[i];
            logHeight[i - from] = logHeight[i];
        }
        count -= from;
        at[count] = now;
        logHeight[count++] = value;
        if (count < 4 || now - at[0] < MIN_SPAN_MS) return Level.NONE;

        // 距離が縮むと、大きさは 1/距離 で増える。log(大きさ) の増え方の逆数が、残り時間の目安。
        double mt = 0, mv = 0;
        for (int i = 0; i < count; i++) { mt += at[i] - at[0]; mv += logHeight[i]; }
        mt /= count;
        mv /= count;
        double top = 0, bottom = 0;
        for (int i = 0; i < count; i++) {
            double t = at[i] - at[0] - mt;
            top += t * (logHeight[i] - mv);
            bottom += t * t;
        }
        double perSecond = top / bottom * 1000;
        // 傾きは真ん中の時刻の値なので、今までに過ぎた時間を引く。
        double middle = (now - at[0] - mt) / 1000;
        ttc = perSecond > 0.05 ? (float) Math.max(0, 1 / perSecond - middle)
                : Float.POSITIVE_INFINITY;

        dangerHits = ttc < DANGER_S ? dangerHits + 1 : 0;
        cautionHits = ttc < CAUTION_S ? cautionHits + 1 : 0;
        if (dangerHits >= CONFIRM) return Level.DANGER;
        return cautionHits >= CONFIRM ? Level.CAUTION : Level.NONE;
    }
}
