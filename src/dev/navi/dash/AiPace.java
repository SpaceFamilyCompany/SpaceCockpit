package dev.navi.dash;

/**
 * AIを動かす間隔を決める。計算した時間と同じだけは休ませて、録画とCarPlayの余裕を残す。
 * 遅すぎると丸が古い場所に残るので、続けて遅いときは止める。
 */
class AiPace {
    static final long MIN_CYCLE_MS = 200;
    /** 次の結果は約3回分の時間で届く。丸が消える0.9秒に間に合う上限。 */
    static final long SLOW_MS = Tracker.LOST_MS / 3;
    static final int MAX_SLOW = 5;

    private long next, lastMs = -1;
    private int slow;

    boolean due(long now) { return now >= next; }

    /** at は画像を渡した時刻、now は結果が届いた時刻。使い続けてよければ true。 */
    boolean finished(long at, long now) {
        lastMs = Math.max(0, now - at);
        next = at + Math.max(MIN_CYCLE_MS, lastMs * 2);
        slow = lastMs > SLOW_MS ? slow + 1 : 0;
        return slow < MAX_SLOW;
    }

    long lastMs() { return lastMs; }
}
