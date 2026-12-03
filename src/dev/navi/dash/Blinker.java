package dev.navi.dash;

/**
 * ウインカーの「カチ、カチ」を音から見つける（試し）。
 * 音は保存しない。20ミリ秒ごとの高い音の強さだけを使い、
 * 0.5〜1.0秒の一定の間隔でくり返す、短い音が続いているかを見る。
 * 法令の点滅は毎分60〜120回なので、この間隔に入る。
 * 一定のテンポの音楽でも「ウインカー」と思うことがある（そのときは、はみ出しの音が鳴らないほうに外れる）。
 */
final class Blinker {
    static final int RATE = 16000, FRAME = 320;           // 20ミリ秒
    static final int HISTORY = 200;                       // 4秒
    static final int MIN_LAG = 25, MAX_LAG = 50;          // 0.5〜1.0秒
    static final float ON_AT = 0.45f, OFF_AT = 0.25f;
    /** 最後に見つけてから、この時間はウインカー中とみなす（車線を変え終わるまで）。 */
    static final long HOLD_MS = 3000;

    private final float[] energy = new float[HISTORY];
    private final float[] onset = new float[HISTORY];
    private int at, filled;
    private short last;
    private boolean on;
    private float score;

    boolean on() { return on; }
    float score() { return score; }

    /** 20ミリ秒分（FRAME個）の音を入れる。ウインカーが鳴っていそうなら true。 */
    boolean step(short[] pcm, int n) {
        double hf = 0;
        short prev = last;
        for (int i = 0; i < n; i++) {
            double d = pcm[i] - prev;
            hf += d * d;
            prev = pcm[i];
        }
        last = prev;
        float e = (float) Math.log10(hf / Math.max(1, n) + 1);
        // 直前の0.1秒の平均より、急に大きくなった分だけを「カチ」の強さとする。
        float base = 0;
        int k = Math.min(5, filled);
        for (int j = 1; j <= k; j++) base += energy[(at - j + HISTORY) % HISTORY];
        base = k > 0 ? base / k : e;
        energy[at] = e;
        onset[at] = Math.max(0, e - base - 0.08f);
        at = (at + 1) % HISTORY;
        if (filled < HISTORY) filled++;
        if (filled < HISTORY || at % 5 != 0) return on;
        score = periodic();
        if (!on && score > ON_AT) on = true;
        else if (on && score < OFF_AT) on = false;
        return on;
    }

    /** 0.5〜1.0秒の間隔で、どれだけ同じ形がくり返しているか（0〜1）。2周期目も合うことを求める。 */
    private float smooth(int i) {
        return 0.25f * onset[(i - 1 + HISTORY) % HISTORY] + 0.5f * onset[i % HISTORY]
                + 0.25f * onset[(i + 1) % HISTORY];
    }

    private float periodic() {
        float mean = 0;
        for (int i = 0; i < HISTORY; i++) mean += smooth(i);
        mean /= HISTORY;
        float var = 0;
        for (int i = 0; i < HISTORY; i++) var += (smooth(i) - mean) * (smooth(i) - mean);
        if (var < 1e-3f) return 0;
        float best = 0;
        for (int lag = MIN_LAG; lag <= MAX_LAG; lag++) {
            float r1 = corr(lag, mean, var), r2 = corr(2 * lag, mean, var);
            best = Math.max(best, Math.min(r1, r2));
        }
        return best;
    }

    private float corr(int lag, float mean, float var) {
        // 「カチ」は1コマ（20ミリ秒）の幅しかないので、間隔が半端なときにも合うよう、前後のコマにならす。
        float s = 0;
        for (int i = lag; i < HISTORY; i++) {
            s += (smooth(at + i) - mean) * (smooth(at + i - lag) - mean);
        }
        return s / var * HISTORY / (HISTORY - lag);
    }
}
