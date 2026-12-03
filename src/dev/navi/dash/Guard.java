package dev.navi.dash;

/**
 * 止まっているときの見張り（防犯）。所長「停車中こそ AI 見守りやろ！防犯の意味で」（2026-12-03）。
 * 車のすぐ前（NEAR_M 以内、横は WIDE 車線分まで）に人がいたら、知らせと記録をする。
 * 同じ人で何度も鳴らないように、一度出したら QUIET_MS は出さない。
 */
final class Guard {
    static final float NEAR_M = 6f, WIDE = 1.6f;
    static final long QUIET_MS = 60000;

    private long lastAt = -QUIET_MS;
    /** 最後に見つけた人の距離（m）。 */
    float lastMeters = Float.NaN;

    /** 止まっているとき、近くに人がいれば true（知らせて記録する）。 */
    boolean step(boolean stopped, int[] kinds, float[] meters, float[] lanes, int n, long now) {
        if (!stopped) return false;
        float best = Float.NaN;
        for (int i = 0; i < n; i++) {
            if (kinds[i] != Detection.PERSON) continue;
            if (meters[i] > NEAR_M || Math.abs(lanes[i]) > WIDE) continue;
            if (Float.isNaN(best) || meters[i] < best) best = meters[i];
        }
        if (Float.isNaN(best) || now - lastAt < QUIET_MS) return false;
        lastAt = now;
        lastMeters = best;
        return true;
    }
}
