package dev.navi.dash;

public class HeatTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    public static void main(String[] a) {
        check("79度までは普通", Heat.level(0, 79) == 0);
        check("80度で少し熱い、100度でとても熱い", Heat.level(0, 80) == QualityPolicy.WARM
                && Heat.level(0, 99) == QualityPolicy.WARM && Heat.level(0, 100) == QualityPolicy.CRITICAL);
        check("温度が分からなければ、Androidの段階を使う", Heat.level(0, -1) == 0 && Heat.level(3, -1) == 3);
        check("厳しいほうに合わせる", Heat.level(4, 50) == 4);
        QualityPolicy p = new QualityPolicy();
        p.start(2000, false, Heat.level(0, 55));
        p.check(2000, false, Heat.level(0, 82));
        check("Androidの段階が0でも、熱ければ720pに下げる",
                p.check(2000, false, Heat.level(0, 82)) == QualityPolicy.Level.HD);
        check("100度なら録画を止める", p.check(2000, false, Heat.level(0, 100)) == QualityPolicy.Level.STOP);
        check("熱ければAIを始めない", !new AiGate().check(0, 2000, false, Heat.level(0, 80)));

        CpuLoad c = new CpuLoad();
        check("最初の1回は分からない", c.next("cpu  100 0 100 700 100 0 0 0 0 0") == -1);
        check("前回との差で計算する", c.next("cpu  125 0 125 820 130 0 0 0 0 0") == 25);
        check("guestを二重に数えない", c.next("cpu  175 0 125 870 130 0 0 0 50 0") == 50);
        check("読めないときは-1で、次も最初からやり直す", c.next("-") == -1 && c.next(null) == -1
                && c.next("cpu  1 x 1 1") == -1 && c.next("cpu  1 0 1 8 0 0 0 0") == -1);
        System.out.println(n + "項目すべて合格");
    }
}
