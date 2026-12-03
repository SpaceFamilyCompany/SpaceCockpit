package dev.navi.dash;

public class AiGateTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    public static void main(String[] a) {
        AiGate g = new AiGate();
        check("空きが1200MB未満なら始めない", !g.check(0, 1199, false, 0));
        check("1200MBあれば始める", g.check(500, 1200, false, 0));
        check("始めた後は1000MBまで続ける", g.check(1000, 1000, false, 0));
        check("1000MB未満になっても、一瞬なら続ける", g.check(1500, 999, false, 0) && g.check(2000, 1300, false, 0));
        g.check(3000, 999, false, 0);
        check("1000MB未満が5秒続いたら止める", g.check(7500, 999, false, 0) && !g.check(8000, 999, false, 0));
        check("空きが戻っても60秒は休む", !g.check(67999, 2000, false, 0));
        check("60秒たったら始める", g.check(68000, 2000, false, 0));
        g.check(69000, 2000, false, QualityPolicy.WARM);
        check("熱いのが5秒続いたら止める", !g.check(74000, 2000, false, QualityPolicy.WARM));
        AiGate h = new AiGate();
        h.check(0, 2000, false, 0);
        check("本体がメモリ不足と言えば、すぐ止める", !h.check(500, 2000, true, 0));
        check("メモリ不足なら始めない", !g.check(200000, 2000, true, 0));
        // AIを始めると空きが減り、止めると戻る。前は0.5秒ごとに切り替わった。
        g = new AiGate();
        boolean on = false;
        int starts = 0;
        for (long t = 0; t < 600000; t += 500) {
            boolean next = g.check(t, on ? 990 : 1210, false, 0);
            if (next && !on) starts++;
            on = next;
        }
        check("境目でも、10分で始めるのは10回まで（" + starts + "回）", starts <= 10);
        System.out.println(n + "項目すべて合格");
    }
}
