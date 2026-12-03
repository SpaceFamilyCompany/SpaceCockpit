package dev.navi.dash;

/**
 * 車が止まっているかを、道の行の明るさの変わり方で見る（GPSがないときの代わり）。
 * 1秒前の行と比べる。差が QUIET 未満の状態が STILL_MS 続いたら「止まっている」。
 * 「動いている」に戻すのは、差が MOVE 以上の状態が MOVE_N 回（約3秒）続いたときだけ。
 * 雨粒や明かりのちらつきで一瞬だけ差が出ても、動いたとは見ない（2026-12-03 夜、雨の駐車場で誤って戻ったため）。
 * 車線の知らせは、動き出して SETTLE_MS たってから出す（{@link #settled}）。
 * 決め方（2026-12-03 の録画、1秒ごとの静止画 2937枚）：走っている動画では差がおよそ 5〜17、
 * 駐車場ではおよそ 2〜3。この決め方で、走行中に知らせが出せる時間は 100%、駐車中に出せてしまう時間は約3%。
 */
final class Stillness {
    static final float QUIET = 3.5f, MOVE = 6f;
    static final int MOVE_N = 3;
    static final long STILL_MS = 3000, GAP_MS = 1000, SETTLE_MS = 10000;

    private int[][] prev;
    private long prevAt = -1, quietSince = -1, movingSince = -1;
    private int moves;
    private boolean still;

    /** rows は道の行（灰色 0〜255）。止まっていれば true。 */
    boolean step(int[][] rows, long now) {
        // 1秒たつまでは比べない（短い間では、走っていても差が小さいため）。
        if (prevAt >= 0 && now - prevAt < GAP_MS) return still;
        float diff = diff(rows);
        copy(rows);
        prevAt = now;
        if (Float.isNaN(diff)) return still;
        if (diff < QUIET) {
            if (quietSince < 0) quietSince = now;
            if (now - quietSince >= STILL_MS) {
                still = true;
                movingSince = -1;
            }
        } else {
            quietSince = -1;
        }
        moves = diff >= MOVE ? moves + 1 : 0;
        if (moves >= MOVE_N && (still || movingSince < 0)) {
            still = false;
            movingSince = now;
        }
        return still;
    }

    boolean still() { return still; }

    /** 動き出してから SETTLE_MS 以上たっていれば true（車線の知らせを出してよい）。 */
    boolean settled(long now) {
        return !still && movingSince >= 0 && now - movingSince >= SETTLE_MS;
    }

    private float diff(int[][] rows) {
        if (prev == null || prev.length != rows.length) return Float.NaN;
        long sum = 0;
        int n = 0;
        for (int i = 0; i < rows.length; i++) {
            int[] a = rows[i], b = prev[i];
            if (a == null || b == null || a.length != b.length) continue;
            for (int x = 0; x < a.length; x++) sum += Math.abs(a[x] - b[x]);
            n += a.length;
        }
        return n == 0 ? Float.NaN : sum / (float) n;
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
