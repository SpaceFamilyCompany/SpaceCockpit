package dev.navi.dash;

/** 録画を1分ごとに区切る時刻を決める。動画は、キーフレームからしか始められない。 */
class SegmentClock {
    enum Action { WRITE, NEW_FILE, SKIP }

    static final long SEGMENT_US = 60_000_000L;

    private long start = -1;
    private boolean asked;

    /** 次のコマをどうするか。時刻はマイクロ秒。 */
    Action next(long time, boolean key) {
        // 最初のキーフレームまでは、保存しても再生できない。
        if (start < 0 && !key) return Action.SKIP;
        if (start < 0 || (key && time - start >= SEGMENT_US)) {
            start = time;
            asked = false;
            return Action.NEW_FILE;
        }
        return Action.WRITE;
    }

    /** 1分たったら、次のファイルの先頭にするキーフレームを1回だけ頼む。 */
    boolean askKey(long time) {
        if (start < 0 || asked || time - start < SEGMENT_US) return false;
        asked = true;
        return true;
    }

    /** ファイルの中での時刻。どのファイルも0から始める。 */
    long inFile(long time) { return time - start; }
}
