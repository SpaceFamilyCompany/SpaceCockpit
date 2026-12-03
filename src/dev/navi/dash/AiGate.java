package dev.navi.dash;

/**
 * 空きメモリと熱から、AIを動かしてよいかを決める。
 * AIを始めると空きが減るので、止める値と始める値を分け、止めた後はしばらく休ませる。
 * 境目で、重い読み込みを何度も繰り返さないため。
 */
class AiGate {
    /** 録画の画質を下げる800MBより先に、AIを止める（MB）。 */
    static final int KEEP = 1000, START = 1200;
    static final long REST_MS = 60000;

    private boolean on, stopped;
    private long stoppedAt;
    /** 止めている理由（画面の札とログに出す）。動いているときは空。 */
    String reason = "";

    boolean check(long now, int freeMb, boolean low, int thermal) {
        boolean safe = !low && thermal < QualityPolicy.WARM;
        if (on) {
            if (!safe || freeMb < KEEP) {
                on = false;
                stopped = true;
                stoppedAt = now;
                reason = thermal >= QualityPolicy.WARM ? "熱を冷ましています" : "メモリを空けています";
            }
        } else if (safe && freeMb >= START && (!stopped || now - stoppedAt >= REST_MS)) {
            on = true;
            reason = "";
        }
        return on;
    }
}
