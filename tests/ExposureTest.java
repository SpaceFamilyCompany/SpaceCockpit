package dev.navi.dash;

public class ExposureTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    public static void main(String[] a) {
        check("標準は変えない", Exposure.index(0, -8, 8, 0.25f) == 0);
        check("少し暗く、暗くの順に下がる", Exposure.index(1, -8, 8, 0.25f) == -3
                && Exposure.index(2, -8, 8, 0.25f) == -5);
        check("カメラの範囲を超えない", Exposure.index(2, -2, 2, 0.1f) == -2);
        check("対応していなければ変えない", Exposure.index(2, 0, 0, 0.1f) == 0
                && Exposure.index(2, -3, 3, 0f) == 0);
        check("おかしな設定は、最初の設定にする", Exposure.level(-1) == 1 && Exposure.level(9) == 1);
        System.out.println(n + "項目すべて合格");
    }
}
