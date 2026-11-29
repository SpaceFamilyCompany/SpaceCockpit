package dev.navi.dash;

public class AiPaceTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    public static void main(String[] a) {
        AiPace p = new AiPace();
        check("最初はすぐ動く", p.due(0));
        check("速くても0.2秒に1回まで", p.finished(1000, 1030) && !p.due(1199) && p.due(1200));
        check("計算と同じ時間は休む", p.finished(2000, 2250) && !p.due(2499) && p.due(2500));
        boolean ok = true;
        for (long ms = 1; ms <= 2000; ms++) {
            AiPace q = new AiPace();
            q.finished(0, ms);
            if (q.due(ms * 2 - 1)) ok = false;
        }
        check("どの速さでも、動くのは半分の時間まで", ok);
        p = new AiPace();
        for (int i = 0; i < 4; i++) ok &= p.finished(0, 301);
        check("4回遅いだけなら続け、5回続いたら止める", ok && !p.finished(0, 301));
        p = new AiPace();
        for (int i = 0; i < 4; i++) p.finished(0, 500);
        check("途中で速くなったら数え直す", p.finished(0, 300) && p.finished(0, 500));
        System.out.println(n + "項目すべて合格");
    }
}
