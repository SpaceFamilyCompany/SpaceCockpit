package dev.navi.dash;

/**
 * 録画の画質を、空きメモリと本体の熱の状態から決める。
 * 余裕がなければ下げ、録画中は上げ直さない。危ないときは録画を止めて、ナビの動作を優先する。
 * アプリからは、ナビ全体のCPU使用率は読めないので使わない。
 */
class QualityPolicy {
    enum Level {
        STOP(0, 0, 0), HD(1280, 720, 6_000_000), FULL_HD(1920, 1080, 12_000_000);

        final int width, height, bitrate;

        Level(int width, int height, int bitrate) {
            this.width = width;
            this.height = height;
            this.bitrate = bitrate;
        }
    }

    /** これだけ空きがあるときだけ、フルHDで始める（MB）。 */
    static final int START_FULL = 1100;
    /** これを下回ったら720pに下げる・録画を止める（MB）。 */
    static final int KEEP_FULL = 800, KEEP_HD = 350;
    /** Android の熱の段階。2=少し熱い、3=熱い、4=とても熱い。 */
    static final int WARM = 2, CRITICAL = 4;
    /** 一時的な変化で切り替えないように、続けて確かめる回数。 */
    static final int CONFIRM = 2;

    private Level level = Level.HD;
    private int bad;

    Level level() { return level; }

    /** 録画を始めるとき。low は、Android がメモリ不足と判断しているか。 */
    Level start(int freeMb, boolean low, int thermal) {
        bad = 0;
        if (low || freeMb < KEEP_HD || thermal >= CRITICAL) level = Level.STOP;
        else if (freeMb >= START_FULL && thermal < WARM) level = Level.FULL_HD;
        else level = Level.HD;
        return level;
    }

    /** 録画中に、ときどき呼ぶ。 */
    Level check(int freeMb, boolean low, int thermal) {
        if (level == Level.STOP) return level;
        if (low || thermal >= CRITICAL) {
            // 急ぎのときは1回で下げる。720pでもだめなら止める。
            level = level == Level.FULL_HD && thermal < CRITICAL ? Level.HD : Level.STOP;
            bad = 0;
            return level;
        }
        boolean tight = level == Level.FULL_HD
                ? freeMb < KEEP_FULL || thermal >= WARM : freeMb < KEEP_HD;
        bad = tight ? bad + 1 : 0;
        if (bad >= CONFIRM) {
            level = level == Level.FULL_HD ? Level.HD : Level.STOP;
            bad = 0;
        }
        return level;
    }
}
