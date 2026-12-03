package dev.navi.dash;

/**
 * 車が止まっているかを、景色が横に流れているかで見る（GPSがないときの代わり）。
 * 映像の上のほう（建物や電柱の帯）の左と右を、1秒前の帯と比べる。ずらさずに重ねたときの差と、
 * 左右に少しずらして一番よく重なるときの差の比（RATIO）が1に近ければ、景色は流れていない＝止まっている。
 * 走ると景色が外へ流れるので、ずらしたほうがよく重なり、比が大きくなる。
 * 明るさ全体の差は、雨粒・ワイパー・ブレーキランプでも大きくなり、夜の雨の信号待ちで「止まっている」と見えなかった
 * （2026-12-03 18:22）。比なら、そうした変化は両方に同じように入るので、ほぼ1のまま。
 * 決め方（2026-12-03 の録画、1秒ごと）：止まっていると 1.00、走っていると多くは 1.05〜1.4。
 * 「止まっている」は QUIET 未満が4回（約3秒）続いたとき。「動いている」に戻すのは MOVE 以上が MOVE_N 回続いたとき。
 */
final class Stillness {
    /** 帯の行（映像の高さ270のうち）。 */
    static final int Y0 = 90, Y1 = 170, YSTEP = 2;
    static final int ROWS = (Y1 - Y0) / YSTEP;
    static final float QUIET = 1.02f, MOVE = 1.02f;
    static final int MOVE_N = 3, SHIFT = 24;
    /** 左右の帯がどちらも同じ向きにこれ以上（画素、1秒で）流れたら、曲がっている。 */
    static final int TURN_SHIFT = 10;
    static final long TURN_HOLD_MS = 3000;
    private long turnAt = -TURN_HOLD_MS - 1;
    private final int[] shiftOut = new int[1];
    static final long STILL_MS = 3000, GAP_MS = 1000, SETTLE_MS = 10000;

    private int[][] prev;
    private long prevAt = -1, quietSince = -1, movingSince = -1;
    private int moves;
    private boolean still;
    /** 最後に測った比（ログ用）。 */
    float lastRatio = Float.NaN;

    /** band は帯の行（灰色 0〜255、幅 LaneWatch.W）。止まっていれば true。 */
    boolean step(int[][] band, long now) {
        if (prevAt >= 0 && now - prevAt < GAP_MS) return still;
        float ratio = Float.NaN;
        if (prev != null) {
            float rl = ratio(band, prev, 30, 190, shiftOut);
            int sl = shiftOut[0];
            float rr = ratio(band, prev, 290, 450, shiftOut);
            int sr = shiftOut[0];
            ratio = Math.max(rl, rr);
            // まっすぐ走ると景色は左右へ広がる（左はマイナス、右はプラス）。曲がると両方が同じ向きに流れる。
            if (Math.abs(sl) >= TURN_SHIFT && Math.abs(sr) >= TURN_SHIFT && Integer.signum(sl) == Integer.signum(sr)) turnAt = now;
        }
        copy(band);
        prevAt = now;
        lastRatio = ratio;
        if (Float.isNaN(ratio)) return still;
        if (ratio < QUIET) {
            if (quietSince < 0) quietSince = now;
            if (now - quietSince >= STILL_MS) {
                still = true;
                movingSince = -1;
            }
        } else {
            quietSince = -1;
        }
        moves = ratio >= MOVE ? moves + 1 : 0;
        if (moves >= MOVE_N && (still || movingSince < 0)) {
            still = false;
            movingSince = now;
        }
        return still;
    }

    boolean still() { return still; }

    /** 曲がっている最中か、曲がってから TURN_HOLD_MS 以内か。車線の知らせを出さず、車線を覚え直す。 */
    boolean turning(long now) { return now - turnAt <= TURN_HOLD_MS; }

    /** 動き出してから SETTLE_MS 以上たっていれば true（車線の知らせを出してよい）。 */
    boolean settled(long now) {
        return !still && movingSince >= 0 && now - movingSince >= SETTLE_MS;
    }

    /** ずらさない差 ÷ 一番よく重なる差。分からなければ NaN。 */
    static float ratio(int[][] a, int[][] b, int x0, int x1) { return ratio(a, b, x0, x1, null); }

    /** shift[0] に、一番よく重なったずれ（画素）を入れる。 */
    static float ratio(int[][] a, int[][] b, int x0, int x1, int[] shift) {
        double zero = Double.NaN, best = Double.MAX_VALUE;
        int bestS = 0;
        for (int s = -SHIFT; s <= SHIFT; s++) {
            long sum = 0;
            int n = 0;
            for (int i = 0; i < a.length && i < b.length; i++) {
                int[] ra = a[i], rb = b[i];
                if (ra == null || rb == null) continue;
                for (int x = x0; x < x1; x++) {
                    int xb = x + s;
                    if (xb < 0 || xb >= rb.length) continue;
                    sum += Math.abs(ra[x] - rb[xb]);
                    n++;
                }
            }
            if (n == 0) return Float.NaN;
            double v = sum / (double) n;
            if (s == 0) zero = v;
            if (v < best) { best = v; bestS = s; }
        }
        if (shift != null) shift[0] = zero < 1 ? 0 : bestS;
        // ほとんど同じ絵なら、止まっている。
        if (zero < 1) return 1;
        return (float) (zero / Math.max(best, 0.5));
    }

    private void copy(int[][] rows) {
        if (prev == null || prev.length != rows.length) prev = new int[rows.length][];
        for (int i = 0; i < rows.length; i++) {
            if (rows[i] == null) { prev[i] = null; continue; }
            if (prev[i] == null || prev[i].length != rows[i].length) prev[i] = new int[rows[i].length];
            System.arraycopy(rows[i], 0, prev[i], 0, rows[i].length);
        }
    }
}
