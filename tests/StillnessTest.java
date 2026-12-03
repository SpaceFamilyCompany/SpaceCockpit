package dev.navi.dash;

import java.util.Random;

public class StillnessTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    static final Random R = new Random(1);
    /** 景色（でこぼこの模様）を、外へ shift だけ流した帯。noise は雨粒などの変化。 */
    static int[][] band(int shift, int noise) {
        int[][] rows = new int[Stillness.ROWS][LaneWatch.W];
        for (int i = 0; i < rows.length; i++) for (int x = 0; x < LaneWatch.W; x++) {
            int sx = x < 240 ? x + shift : x - shift;
            int v = 80 + (int) (60 * Math.sin(sx * 0.37 + i * 0.5)) + ((sx / 7) % 3) * 20;
            rows[i][x] = Math.max(0, Math.min(255, v + (noise > 0 ? R.nextInt(noise * 2 + 1) - noise : 0)));
        }
        return rows;
    }

    public static void main(String[] a) {
        Stillness s0 = new Stillness();
        s0.step(band(0, 0), 0);
        s0.step(band(5, 0), 300);
        check("1秒たたないうちは比べない", !s0.still());

        Stillness s = new Stillness();
        boolean st = false;
        for (int t = 0; t <= 3; t++) st |= s.step(band(0, 25), t * 1000);
        check("雨粒のような変化があっても、止まって3秒では、まだ止まっていない", !st);
        st = s.step(band(0, 25), 4000);
        check("景色が流れないまま3秒を過ぎたら、止まっている", st);
        s.step(band(6, 25), 5000);
        check("1回だけ流れても、止まったまま", s.still());
        s.step(band(12, 25), 6000);
        s.step(band(18, 25), 7000);
        check("3回続けて流れれば、動いている", !s.still());
        check("動き出してすぐは、車線の知らせを出さない", !s.settled(7000));
        for (int t = 8; t <= 17; t++) s.step(band(t * 6, 25), t * 1000);
        check("動き出して10秒たてば、出してよい", s.settled(17000));

        Stillness s2 = new Stillness();
        boolean any = false;
        for (int t = 0; t <= 60; t++) any |= s2.step(band(t * 5, 10), t * 1000);
        check("ずっと走っていれば、止まっているとは言わない", !any && s2.settled(60000));
        check("1枚目だけでは、出してよいとは言わない", !new Stillness().settled(0));
        check("同じ絵なら、比は1", Stillness.ratio(band(0, 0), band(0, 0), 30, 190) == 1);
        check("流れた絵なら、比は1より大きい", Stillness.ratio(band(6, 0), band(0, 0), 30, 190) > 1.2f);
        // 曲がる：左右の帯が同じ向きに流れる。
        Stillness s3 = new Stillness();
        int[][] base = band(0, 0);
        s3.step(base, 0);
        int[][] panned = new int[base.length][LaneWatch.W];
        for (int i = 0; i < base.length; i++) for (int x = 0; x < LaneWatch.W; x++) panned[i][x] = base[i][Math.min(LaneWatch.W - 1, x + 15)];
        s3.step(panned, 1000);
        check("左右が同じ向きに大きく流れたら、曲がっている", s3.turning(1000) && s3.turning(3500) && !s3.turning(5000));
        Stillness s4 = new Stillness();
        s4.step(band(0, 0), 0);
        s4.step(band(15, 0), 1000);
        check("左右へ広がるだけ（まっすぐ）なら、曲がっていない", !s4.turning(1000));
        if (fails > 0) System.exit(1);
    }
}
