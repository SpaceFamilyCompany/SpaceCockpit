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
        for (int i = 0; i < 4; i++) ok &= p.finished(0, 601);
        check("4回遅いだけなら続け、5回続いたら止める", ok && !p.finished(0, 601));
        p = new AiPace();
        for (int i = 0; i < 4; i++) p.finished(0, 700);
        check("途中で速くなったら数え直す", p.finished(0, 600) && p.finished(0, 700));
        p = new AiPace();
        ok = true;
        for (int i = 0; i < 4; i++) { ok &= p.finished(0, 700); p.rest(0, 100); }
        check("間に信号を調べても、遅い回数は数え続ける", ok && !p.finished(0, 700));
        p = new AiPace();
        p.rest(1000, 1150);
        check("信号の後も、計算と同じ時間は休む", !p.due(1299) && p.due(1300));
        p = new AiPace();
        p.temperature(69);
        p.finished(0, 300);
        check("70度未満なら、計算の7割だけ休む", !p.due(509) && p.due(510));
        ok = true;
        for (int c : new int[] {70, 90, -1, 0}) {
            p.temperature(c);
            p.finished(0, 300);
            ok &= !p.due(599) && p.due(600);
        }
        check("70度以上と、温度が分からないときは、計算と同じだけ休む", ok);
        p = new AiPace();
        p.temperature(60);
        int signals = 0;
        for (int i = 0; i < 30; i++) if (p.signalTurn()) signals++;
        p.temperature(70);
        for (int i = 0; i < 30; i++) if (p.signalTurn()) signals += 100;
        check("信号は10回に1回だけ調べ、70度以上では調べない", signals == 3);
        System.out.println(n + "項目すべて合格");
    }
}
