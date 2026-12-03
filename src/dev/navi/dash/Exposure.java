package dev.navi.dash;

/** カメラの明るさ（露出の補正）。カメラが対応する範囲に収める。 */
final class Exposure {
    static final String KEY = "camera_exposure";
    static final String[] NAMES = {"標準", "少し暗く", "暗く"};
    /** 所長の希望で、最初から少し暗くする。 */
    static final int DEFAULT = 1;
    private static final float[] EV = {0f, -0.7f, -1.3f};

    private Exposure() { }

    static int level(int saved) { return saved >= 0 && saved < EV.length ? saved : DEFAULT; }

    /** カメラに渡す値。step は1段あたりの明るさ（EV）。対応していなければ 0。 */
    static int index(int saved, int min, int max, float step) {
        if (!(step > 0) || min >= max) return 0;
        return Math.max(min, Math.min(max, Math.round(EV[level(saved)] / step)));
    }
}
