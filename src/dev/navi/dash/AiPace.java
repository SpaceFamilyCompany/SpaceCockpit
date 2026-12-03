package dev.navi.dash;

/**
 * AIを動かす間隔を決める。計算の後に必ず休ませて、録画とCarPlayの余裕を残す。
 * 涼しいときは計算の7割、熱いときと温度が分からないときは、計算と同じ時間だけ休む。
 * 遅すぎると丸が古い場所に残るので、続けて遅いときは止める。
 */
class AiPace {
    static final long MIN_CYCLE_MS = 200;
    /** これより遅いと、印が実際の場所から遅れすぎる。 */
    static final long SLOW_MS = 600;
    /** これより低い温度なら、休みを短くする。80度になる前に負荷を下げるため、余裕をとる。 */
    static final int COOL_C = 70;
    private static final float COOL_REST = 0.7f;
    private boolean cool;

    /** チップの温度。分からないときは -1。 */
    void temperature(int celsius) { cool = celsius > 0 && celsius < COOL_C; }

    private int turn;

    /**
     * 次に信号を調べるか。1回動かすたびに呼ぶ。
     * 信号はログに残すだけなので、熱いときと温度が分からないときは調べず、人や車を優先する。
     */
    boolean signalTurn() { return ++turn % SIGNAL_EVERY == 0 && cool; }

    private long cycle(long ms) {
        return Math.max(MIN_CYCLE_MS, cool ? Math.round(ms * (1 + COOL_REST)) : ms * 2);
    }
    static final int MAX_SLOW = 5;
    /** 信号を調べるのは、この回数に1回だけ。人や車を追いかけるほうを優先する。 */
    static final int SIGNAL_EVERY = 10;

    private long next, lastMs = -1;
    private int slow;

    boolean due(long now) { return now >= next; }

    /** at は画像を渡した時刻、now は結果が届いた時刻。使い続けてよければ true。 */
    boolean finished(long at, long now) {
        lastMs = Math.max(0, now - at);
        next = at + cycle(lastMs);
        slow = lastMs > SLOW_MS ? slow + 1 : 0;
        return slow < MAX_SLOW;
    }

    /** 信号を調べた後の休み。人や車の計算が遅いかどうかには数えない。 */
    void rest(long at, long now) {
        next = at + cycle(Math.max(0, now - at));
    }

    long lastMs() { return lastMs; }
}
