package dev.navi.dash;

import java.util.Random;

public class StillnessTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    static int[][] frame(Random r, int base, int noise) {
        int[][] rows = new int[4][480];
        for (int[] row : rows) for (int x = 0; x < row.length; x++) row[x] = Math.max(0, Math.min(255, base + (x % 40 < 6 ? 120 : 0) + r.nextInt(noise * 2 + 1) - noise));
        return rows;
    }

    public static void main(String[] a) {
        Random r0 = new Random(2);
        Stillness s0 = new Stillness();
        s0.step(frame(r0, 80, 3), 0);
        int[][] shifted = frame(r0, 80, 3);
        for (int[] row : shifted) for (int x = 0; x < row.length; x++) row[x] = 80 + ((x + 17) % 40 < 6 ? 120 : 0);
        s0.step(shifted, 300);
        check("1秒たたないうちは比べない", s0.still() == false);
        Random r = new Random(1);
        Stillness s = new Stillness();
        boolean early = false;
        for (int t = 0; t <= 2000; t += 1000) early |= s.step(frame(r, 80, 3), t);
        check("止まって2秒では、まだ止まっていない", !early);
        boolean st = false;
        for (int t = 3000; t <= 4000; t += 1000) st = s.step(frame(r, 80, 3), t);
        check("止まって3秒を過ぎたら、止まっている", st);
        // 走ると、道の模様がずれる。
        int[][] moved = frame(r, 80, 3);
        for (int[] row : moved) for (int x = 0; x < row.length; x++) row[x] = 80 + ((x + 17) % 40 < 6 ? 120 : 0);
        check("道の模様が動いたら、すぐ動いている", !s.step(moved, 5000));
        Stillness s2 = new Stillness();
        boolean any = false;
        for (int t = 0; t <= 6000; t += 1000) {
            int[][] f = frame(r, 80, 3);
            for (int[] row : f) for (int x = 0; x < row.length; x++) row[x] = 80 + ((x + t / 10) % 40 < 6 ? 120 : 0);
            any |= s2.step(f, t);
        }
        check("ずっと走っていれば、止まっているとは言わない", !any);
        check("1枚目だけでは決めない", !new Stillness().step(frame(r, 80, 3), 0));
        if (fails > 0) System.exit(1);
    }
}
