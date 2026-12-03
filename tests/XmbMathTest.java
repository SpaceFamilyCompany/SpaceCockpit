package dev.navi.dash;

public class XmbMathTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    public static void main(String[] a) {
        check("ゆっくり1つ分左へ動かすと、次の種類", XmbMath.steps(2, 8, -76, 0) == 1);
        check("半分より少ないと戻る", XmbMath.steps(2, 8, -30, 0) == 0);
        check("強くはじくと、先まで進む", XmbMath.steps(0, 8, -40, -1.5f) == 3);
        check("1回で進むのは3つまで", XmbMath.steps(0, 8, -900, -5) == 3);
        check("端より先には行かない", XmbMath.steps(7, 8, -300, -2) == 0 && XmbMath.steps(0, 8, 300, 2) == 0);
        check("端では重くなる", XmbMath.rubber(0, 8, 100) == 35 && XmbMath.rubber(3, 8, 100) == 100);
        check("短い左スワイプで次", XmbMath.swipe(-80, 10) == 1);
        check("短い右スワイプで前", XmbMath.swipe(80, -10) == -1);
        check("上へのスワイプで次の項目", XmbMath.swipe(5, -60) == 10);
        check("斜めや短い動きは何もしない", XmbMath.swipe(50, 45) == 0 && XmbMath.swipe(20, 20) == 0);
        System.out.println(n + "項目すべて合格");
    }
}
