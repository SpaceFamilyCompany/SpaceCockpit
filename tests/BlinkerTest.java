package dev.navi.dash;

import java.util.Random;

public class BlinkerTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    /** seconds 秒ぶんの音を入れて、最後に on だったかと、on だった割合を返す。 */
    static float run(Blinker b, float seconds, float periodS, float noise, boolean tone, long seed) {
        Random r = new Random(seed);
        int total = (int) (seconds * Blinker.RATE), onFrames = 0, frames = 0;
        short[] buf = new short[Blinker.FRAME];
        for (int s = 0; s < total; s += Blinker.FRAME) {
            for (int i = 0; i < Blinker.FRAME; i++) {
                double t = (s + i) / (double) Blinker.RATE, v = r.nextGaussian() * noise;
                if (tone) v += 3000 * Math.sin(2 * Math.PI * 220 * t);
                if (periodS > 0) {
                    double ph = t % periodS;
                    if (ph < 0.008) v += 6000 * Math.sin(2 * Math.PI * 3000 * ph) * (1 - ph / 0.008);   // カチ
                    double ph2 = (t + periodS / 2) % periodS;
                    if (ph2 < 0.006) v += 3000 * Math.sin(2 * Math.PI * 2500 * ph2) * (1 - ph2 / 0.006); // コチ
                }
                buf[i] = (short) Math.max(-32768, Math.min(32767, v));
            }
            frames++;
            if (b.step(buf, Blinker.FRAME)) onFrames++;
        }
        return onFrames / (float) frames;
    }
    public static void main(String[] a) {
        Blinker b = new Blinker();
        run(b, 6, 0.75f, 300, false, 1);

        check("カチコチ（0.75秒ごと）が続くと、ウインカーと分かる", b.on());
        Blinker f = new Blinker();
        run(f, 6, 0.52f, 300, false, 2);
        check("速い点滅（毎分115回）も分かる", f.on());
        Blinker g = new Blinker();
        run(g, 6, 0.75f, 1500, false, 3);
        check("走行音（雑音）の中でも分かる", g.on());
        Blinker q = new Blinker();
        float r1 = run(q, 10, 0, 800, false, 4);
        check("雑音だけなら、ウインカーと思わない", r1 == 0);
        Blinker t = new Blinker();
        float r2 = run(t, 10, 0, 300, true, 5);
        check("ずっと同じ音（エンジン音のような）なら、思わない", r2 == 0);
        Blinker s = new Blinker();
        run(s, 6, 0.75f, 300, false, 6);
        run(s, 6, 0, 300, false, 7);
        check("止まったら、ウインカー中でなくなる", !s.on());
        // 最初の数回で、この車の間隔（0.70秒、毎分約86回）を覚える。
        Blinker l = new Blinker();
        for (int k = 0; k < Blinker.LEARN; k++) {
            run(l, 5, 0.70f, 300, false, 10 + k);
            run(l, 6, 0, 300, false, 20 + k);
        }
        check("最初の数回で、ウインカーの間隔を覚える", Blinker.perMinute(l.learned) >= 83 && Blinker.perMinute(l.learned) <= 89);
        run(l, 6, 0.52f, 300, false, 30);
        check("覚えた後は、違う速さのくり返し（音楽など）では、ウインカーと思わない", !l.on());
        run(l, 6, 0, 300, false, 31);
        run(l, 6, 0.70f, 1500, false, 32);
        check("覚えた間隔なら、うるさい中でも分かる", l.on());
        l.relearn();
        check("覚え直せる", l.learned == 0);
        System.out.println(n + "項目すべて合格");
    }
}
