package dev.navi.dash;

/**
 * 車内のカメラが上下逆に付いているかを、AIの自信で決める。今の向きと、180度回した向きで
 * 同じ映像を調べ、物の見つかり方が良いほうを正しい向きとする（録画90コマで、1コマは97%、
 * 5コマの多数決は100%正しかった）。暗くて物が見えないときなど、はっきりしないときは決めない。
 */
final class Upright {
    /** 調べるコマの数と、その間隔。 */
    static final int FRAMES = 6;
    static final long EVERY_MS = 3000;
    /** 決めるのに要る、合計の差と、そろった数。物の少ない場面で、正しい向きを回したことがあり（13:15）、厳しくした。 */
    static final float MIN_SUM = 1.0f;
    static final int MIN_AGREE = 6;

    private int frames, ahead;
    private float sum;
    private boolean done;

    /** margin は、今の向きの自信から、回した向きの自信を引いたもの。 */
    void add(float margin) {
        if (done) return;
        frames++;
        sum += margin;
        if (margin > 0) ahead++;
        if (frames >= FRAMES) done = true;
    }

    boolean done() { return done; }

    /** もう調べない（手で向きを変えたときなど）。 */
    void stop() { done = true; }

    /** 調べ終わって、回したほうがはっきり良いときだけ true。 */
    boolean shouldFlip() {
        return done && frames >= FRAMES && sum <= -MIN_SUM && frames - ahead >= MIN_AGREE;
    }

    /** 調べ終わって、今の向きがはっきり正しいとき。 */
    boolean sure() {
        return done && frames >= FRAMES && (shouldFlip() || (sum >= MIN_SUM && ahead >= MIN_AGREE));
    }

    /** 上位5つの自信の合計（0.2未満は数えない）。 */
    static float confidence(float[] scores) {
        float[] top = new float[5];
        for (float s : scores) {
            if (!(s >= 0.2f)) continue;
            for (int i = 0; i < top.length; i++) {
                if (s > top[i]) {
                    System.arraycopy(top, i, top, i + 1, top.length - i - 1);
                    top[i] = s;
                    break;
                }
            }
        }
        float sum = 0;
        for (float s : top) sum += s;
        return sum;
    }
}
