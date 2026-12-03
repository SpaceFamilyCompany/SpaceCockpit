package dev.navi.dash;

/**
 * 空きメモリと熱から、AIを動かしてよいかを決める。
 * AIを始めると空きが減るので、止める値と始める値を分け、止めた後はしばらく休ませる。
 * 境目で、重い読み込みを何度も繰り返さないため。
 */
class AiGate {
    /** 録画の画質を下げる800MBより先に、AIを止める（MB）。 */
    /**
     * 録画の画質を下げる800MBより先に、AIを止める（MB）。
     * 前は 1000／1200 だったが、音楽や放送局のページ（WebView）と声の読み上げで空きが約1000MBに減り、
     * AIが始められないまま「AI 休み中」が続いた（2026-12-03 19:27〜）。空き1030〜1140MBでもAIは問題なく動いていた。
     */
    static final int KEEP = 880, START = 1000;
    static final long REST_MS = 60000;
    /**
     * 空きの不足や熱が、この時間続いたら止める。AIを読み込む瞬間やカメラを開き直す瞬間の一時的な落ち込みでは止めない。
     * CarPlayから戻った直後に一瞬だけ足りなくなり、そのあと60秒休んで「AI 休み中」が続いた（2026-12-03 18:19）。
     * 本体が「メモリ不足」と言うときは、すぐ止める。
     */
    static final long HOLD_MS = 5000;
    private long badSince = -1;

    private boolean on, stopped;
    private long stoppedAt;
    /** 止めている理由（画面の札とログに出す）。動いているときは空。 */
    String reason = "";

    boolean check(long now, int freeMb, boolean low, int thermal) {
        boolean safe = !low && thermal < QualityPolicy.WARM;
        if (on) {
            boolean bad = !safe || freeMb < KEEP;
            if (!bad) badSince = -1;
            else if (badSince < 0) badSince = now;
            if (bad && (low || now - badSince >= HOLD_MS)) {
                badSince = -1;
                on = false;
                stopped = true;
                stoppedAt = now;
                reason = thermal >= QualityPolicy.WARM ? "熱を冷ましています" : "メモリを空けています";
            }
        } else if (safe && freeMb >= START && (!stopped || now - stoppedAt >= REST_MS)) {
            on = true;
            reason = "";
        } else {
            // 始められない理由を出す（「準備中」のまま分からなくならないように）。
            reason = thermal >= QualityPolicy.WARM ? "熱を冷ましています"
                    : low || freeMb < START ? "メモリを空けています" : "休憩中";
        }
        return on;
    }
}
