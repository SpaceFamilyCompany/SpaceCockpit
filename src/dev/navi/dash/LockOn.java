package dev.navi.dash;

/** 見つけたものに、枠が縮んで合う動き。一度合ったら、点滅も回転もしない。 */
final class LockOn {
    static final long MS = 450;
    private static final float START = 2.2f;

    private LockOn() { }

    /** 1 から 0 へ、最後はゆっくり近づく。 */
    private static float rest(long age) {
        float p = 1 - Math.max(0, Math.min(age, MS)) / (float) MS;
        return p * p;
    }

    /** 枠の大きさ。最後は、ちょうど1倍になる。 */
    static float scale(long age) { return 1 + (START - 1) * rest(age); }

    static boolean locked(long age) { return age >= MS; }

    /** 合う前は、ひし形（45度）から回って四角に戻る。戦闘機の照準のように見せる。 */
    static float spin(long age) { return 45 * rest(age); }
}
