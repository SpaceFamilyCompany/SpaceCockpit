package dev.navi.dash;

/**
 * 熱の段階を決める。この機種の Android の熱の段階は、110度の強制終了しか設定されておらず、
 * それまで0のまま変わらない。そこで、チップの温度も使い、厳しいほうに合わせる。
 * 本体には85度・105度・120度の設定がある。どれも、その手前で動く。
 */
final class Heat {
    static final int WARM_C = 80, CRITICAL_C = 100;

    private Heat() { }

    /** 温度が分からない（-1）ときは、Android の段階だけで決める。 */
    static int level(int status, int tempC) {
        int own = tempC >= CRITICAL_C ? QualityPolicy.CRITICAL
                : tempC >= WARM_C ? QualityPolicy.WARM : 0;
        return Math.max(status, own);
    }
}
