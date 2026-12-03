package dev.navi.dash;

/**
 * 車が止まっているかを、道の行の明るさの変わり方で見る（GPSがないときの代わり）。
 * 1秒前の行と比べて、ほとんど変わらない時間が STILL_MS 続いたら「止まっている」。
 * 大きく変われば、すぐ「動いている」に戻す。
 * 決め方（2026-12-03 の録画、1秒ごとの静止画 2937枚）：走っている動画では差がおよそ 5〜17、
 * 駐車場ではおよそ 2〜3。3.5 未満が3秒続いたら止まっているとすると、走行中は 0%、駐車中は 88% が「止まっている」。所長「停車中は AI 見守り中の札を出しておこう」（2026-12-03）。
 */
final class Stillness {
    /** 1画素あたりの平均の差（0〜255）。これより小さければ「変わっていない」。 */
    static final float QUIET = 3.5f;
    static final long STILL_MS = 3000, GAP_MS = 1000;

    private int[][] prev;
    private long prevAt = -1;
    private long quietSince = -1;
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
            if (now - quietSince >= STILL_MS) still = true;
        } else {
            quietSince = -1;
            still = false;
        }
        return still;
    }

    boolean still() { return still; }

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
