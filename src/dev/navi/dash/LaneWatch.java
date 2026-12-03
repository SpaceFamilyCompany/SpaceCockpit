package dev.navi.dash;

/**
 * 車線のはみ出しに気づく。真ん中を走っているときの白線の位置を覚えておき、
 * 内側の線が車の真ん中に近づいたら、知らせる段階を返す（補助。見逃しと間違いがある）。
 * 位置は、前のカメラの映像全体を幅480・高さ270に直したときの画素で扱う。
 * 2026-12-03の高速の録画（約5分）で決めた値。一般道を含む約10分で、誤報は0回だった。
 */
final class LaneWatch {
    static final int W = 480;
    /** 調べる行（映像の高さ270のうち）。ボンネットと、カメラの文字より上。 */
    static final int[] ROWS = {184, 190, 196, 202, 208, 214, 220};
    private static final int REF = 204;
    /** 1行下がると、線は外へ約2.2画素ずれる。 */
    private static final float SLOPE = 2.2f;
    /** 窓の映り込みなどを拾わないように、両端は見ない。 */
    private static final int X0 = 60, X1 = 400;
    /** 学ぶ前の、左右の線の位置（基準の行）。 */
    static final float LEFT0 = 158, RIGHT0 = 304;
    /** 線が車の真ん中から、車線の半分のこの割合より近いとき。 */
    static final float NOTICE_AT = 0.45f, WARNING_AT = 0.2f;
    /** 続けてこの回数そうなったら知らせる（5回/秒で約0.6秒）。 */
    static final int HOLD = 3;
    /** 真ん中にいたのが、この回数（5秒）より前なら、寄っていったのではないので鳴らさない（駐車場の白線など）。 */
    static final int APPROACH = 25;
    /** 1回の知らせは、この回数（8秒）で終える。止まったまま線の上にいるときに鳴り続けないように。 */
    static final int EPISODE = 40;
    private int sinceCentered = 999, episode = -1;
    /**
     * 今の道の車線を覚えたか。最初と、線が GAP 回（2秒）続けて見えなかった後（交差点など）は、覚え直す。
     * 両方の線がもっともらしい幅で LEARN_N 回（2秒）続けて見えたら、その平均を覚える。覚えるまでは鳴らさない。
     * 交差点を渡ると道の幅や線の位置が変わるのに、前の道の車線と比べて鳴っていた（2026-12-03 夜）。
     */
    private boolean learned;
    private int pairRun, gapRun;
    private float sumL, sumR;
    static final int GAP = 10, LEARN_N = 10;

    boolean learned() { return learned; }

    /** 曲がった後などに、今の道の車線を覚え直させる。 */
    void forget() {
        learned = false;
        pairRun = 0;
        sumL = 0;
        sumR = 0;
    }

    private float left = LEFT0, right = RIGHT0, lastL = LEFT0, lastR = RIGHT0;
    private int missL = 99, missR = 99, noticeRun, warningRun;
    private final float[] candL = new float[64], candR = new float[64];

    float left() { return left; }
    float right() { return right; }
    /** 今のコマで見えた線（基準の行での位置）。見えなければ NaN。 */
    float seenLeft = Float.NaN, seenRight = Float.NaN;
    /** 基準の行（映像の高さの割合）。 */
    static final float REF_ROW = REF / 270f;

    /** 覚えた車線の真ん中から、車がどれだけずれたか（車線1本＝1、右がプラス）。見えなければ NaN。 */
    float offset() {
        float width = right - left, c = (left + right) / 2;
        if (!Float.isNaN(seenLeft) && !Float.isNaN(seenRight)) return (c - (seenLeft + seenRight) / 2) / width;
        if (!Float.isNaN(seenLeft)) return (left - seenLeft) / width;
        if (!Float.isNaN(seenRight)) return (right - seenRight) / width;
        return Float.NaN;
    }

    /**
     * 1コマ分を調べる。rows[i] は ROWS[i] の行の明るさ（0〜255、長さ W）。見えない行は null。
     * 返すのは、Alarm の段階（0=なし、1=注意、2=警告）。
     */
    int step(int[][] rows) {
        int nl = 0, nr = 0;
        float center = (left + right) / 2;
        for (int i = 0; i < ROWS.length; i++) {
            if (rows[i] == null) continue;
            int dy = ROWS[i] - REF;
            for (float x : lines(rows[i])) {
                if (nl < candL.length) candL[nl++] = x + dy * SLOPE;
                if (nr < candR.length) candR[nr++] = x - dy * SLOPE;
            }
        }
        float l = follow(candL, nl, lastL, missL);
        float r = follow(candR, nr, lastR, missR);
        // 両方見えたのに、車線の幅が覚えた幅と大きく違うときは、覚えた位置から遠いほうを捨てる。
        // 前の車の下に映る光（濡れた道）を、線と見間違えたとき（2026-12-03 夜）。
        if (!Float.isNaN(l) && !Float.isNaN(r)) {
            float width = right - left;
            if (Math.abs((r - l) - width) > width * WIDTH_TOL) {
                if (Math.abs(l - left) > Math.abs(r - right)) l = Float.NaN;
                else r = Float.NaN;
            }
        }
        seenLeft = l;
        seenRight = r;
        if (Float.isNaN(l)) { if (++missL > 25) lastL = left; } else { lastL = l; missL = 0; }
        if (Float.isNaN(r)) { if (++missR > 25) lastR = right; } else { lastR = r; missR = 0; }
        if (Float.isNaN(l) && Float.isNaN(r)) {
            if (++gapRun >= GAP) learned = false;
        } else {
            gapRun = 0;
        }
        if (!learned) {
            float w0 = RIGHT0 - LEFT0;
            boolean pair = !Float.isNaN(l) && !Float.isNaN(r) && r - l > w0 * 0.6f && r - l < w0 * 1.4f;
            if (pair) {
                pairRun++;
                sumL += l;
                sumR += r;
            } else if (!Float.isNaN(l) && !Float.isNaN(r) || Float.isNaN(l) && Float.isNaN(r)) {
                // 幅のおかしい2本や、何も見えないときは、数え直す。片方だけ見えたコマは飛ばす。
                pairRun = 0;
                sumL = 0;
                sumR = 0;
            }
            if (pairRun >= LEARN_N) {
                left = sumL / pairRun;
                right = sumR / pairRun;
                lastL = left;
                lastR = right;
                learned = true;
                sinceCentered = 0;
                episode = -1;
                pairRun = 0;
                sumL = 0;
                sumR = 0;
            }
            noticeRun = 0;
            warningRun = 0;
            if (!learned) return 0;
        }
        // 真ん中を走っているとき（線が覚えた位置の近く）だけ、ゆっくり覚え直す。
        float half = (right - left) / 2;
        if (!Float.isNaN(l) && Math.abs(l - left) < half * 0.2f) left += (l - left) * 0.01f;
        if (!Float.isNaN(r) && Math.abs(r - right) < half * 0.2f) right += (r - right) * 0.01f;
        float gap = Float.POSITIVE_INFINITY;
        if (!Float.isNaN(l)) gap = Math.min(gap, center - l);
        if (!Float.isNaN(r)) gap = Math.min(gap, r - center);
        noticeRun = gap < half * NOTICE_AT ? noticeRun + 1 : 0;
        warningRun = gap < half * WARNING_AT ? warningRun + 1 : 0;
        boolean centered = gap >= half * 0.6f && gap != Float.POSITIVE_INFINITY;
        sinceCentered = centered ? 0 : sinceCentered + 1;
        // 真ん中から寄っていったときだけ、1回の知らせを始める。真ん中に戻るか、8秒で終える。
        if (centered) episode = -1;
        else if (episode >= 0) episode = ++episode > EPISODE ? -2 : episode;
        if (episode == -1 && noticeRun >= HOLD && sinceCentered <= APPROACH) episode = 0;
        if (episode < 0) return 0;
        if (warningRun >= HOLD) return Alarm.WARNING;
        if (noticeRun >= HOLD) return Alarm.NOTICE;
        return 0;
    }

    /** 前のコマの位置の近くにある点が2つ以上あれば、その真ん中へ寄せる。なければ NaN。 */
    private static float follow(float[] c, int n, float last, int miss) {
        float gate = miss < 10 ? 18 : 45;
        float[] near = new float[n];
        int k = 0;
        for (int i = 0; i < n; i++) if (Math.abs(c[i] - last) < gate) near[k++] = c[i];
        if (k < 2) return Float.NaN;
        java.util.Arrays.sort(near, 0, k);
        float mid = k % 2 == 1 ? near[k / 2] : (near[k / 2 - 1] + near[k / 2]) / 2;
        return 0.6f * mid + 0.4f * last;
    }

    private static int emit(float[] out, int n, int start, int end) {
        if (start < 0) return n;
        int w = end - start;
        float mid = (start + end) / 2f;
        if (w >= 2 && w <= 30 && mid > X0 && mid < X1 && n < out.length) out[n++] = mid;
        return n;
    }

    /** 1行の中の、白線らしい明るい帯の真ん中（周りより35以上明るく、130以上、幅2〜30画素）。 */
    /**
     * 色（0xRRGGBB）から、線を探すための明るさ。白と黄色の線は明るいまま、赤い光は暗くする。
     * 夜の雨で、濡れた道に映った前の車のブレーキランプを、白線と見間違えたため（2026-12-03 18:19）。
     */
    static int gray(int p) {
        int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
        int y = (r * 77 + g * 150 + b * 29) >> 8;
        // 赤が緑より大きく勝つ色は、線ではない。黄色（オレンジ寄り）の線は赤と緑の差がおよそ50までなので、80より大きいときだけ。
        if (r - g > RED_GAP) return Math.min(y, g);
        return y;
    }

    static final int RED_GAP = 80;

    /**
     * 車の枠（映像全体の割合）の真下では、線を探さない。前の車の下に映る光や、車の輪郭を線と見ないため。
     * 枠の下に、枠の高さの MASK_BELOW 倍まで（濡れた道の映り込み）も外す。外した所は、左隣の明るさで平らにする。
     */
    static void mask(int[][] rows, float l, float t, float r, float b) {
        float below = b + (b - t) * MASK_BELOW;
        // 光は車の幅より少し外へにじむので、横にも幅の MASK_SIDE 倍と8画素だけ広げる。
        int pad = Math.round((r - l) * W * MASK_SIDE) + 8;
        int x0 = Math.max(0, Math.round(l * W) - pad), x1 = Math.min(W - 1, Math.round(r * W) + pad);
        if (x1 <= x0) return;
        for (int i = 0; i < rows.length; i++) {
            if (rows[i] == null) continue;
            float y = ROWS[i] / 270f;
            if (y < t || y > below) continue;
            int fill = rows[i][Math.max(0, x0 - 1)];
            for (int x = x0; x <= x1; x++) rows[i][x] = fill;
        }
    }

    static final float MASK_BELOW = 0.5f, MASK_SIDE = 0.06f;
    /** 見えた車線の幅が、覚えた幅からこの割合より違えば、どちらかは線ではない。 */
    static final float WIDTH_TOL = 0.3f;

    static float[] lines(int[] row) {
        int[] base = new int[W];
        int[] window = new int[41];
        for (int x = 0; x < W; x++) {
            for (int j = 0; j < 41; j++) window[j] = row[Math.max(0, Math.min(W - 1, x + j - 20))];
            java.util.Arrays.sort(window);
            base[x] = window[20];
        }
        float[] out = new float[16];
        int n = 0, start = -1, prev = -10;
        for (int x = 0; x < W; x++) {
            if (!(row[x] - base[x] > 35 && row[x] > 130)) continue;
            if (start < 0 || x > prev + 2) {
                n = emit(out, n, start, prev);
                start = x;
            }
            prev = x;
        }
        n = emit(out, n, start, prev);
        return java.util.Arrays.copyOf(out, n);
    }
}
