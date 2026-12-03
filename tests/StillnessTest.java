package dev.navi.dash;

import java.util.Random;

public class StillnessTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    static final Random R = new Random(1);
    /** 止まっている絵（少しノイズ）。 */
    static int[][] still() {
        int[][] rows = new int[4][480];
        for (int[] row : rows) for (int x = 0; x < row.length; x++) row[x] = 80 + (x % 40 < 6 ? 120 : 0) + R.nextInt(7) - 3;
        return rows;
    }
    /** 走っている絵（模様が t でずれる）。 */
    static int[][] moving(int t) {
        int[][] rows = new int[4][480];
        for (int[] row : rows) for (int x = 0; x < row.length; x++) row[x] = 80 + ((x + t * 7) % 40 < 6 ? 120 : 0);
        return rows;
    }

    public static void main(String[] a) {
        Stillness s0 = new Stillness();
        s0.step(still(), 0);
        s0.step(moving(1), 300);
        check("1秒たたないうちは比べない", !s0.still());

        Stillness s = new Stillness();
        boolean st = false;
        for (int t = 0; t <= 2; t++) st |= s.step(still(), t * 1000);
        check("止まって2秒では、まだ止まっていない", !st);
        for (int t = 3; t <= 5; t++) st = s.step(still(), t * 1000);
        check("止まって3秒を過ぎたら、止まっている", st);
        // 雨粒や明かりで、一瞬だけ変わって元に戻る（差が2回続けて出る）。
        s.step(moving(1), 6000);
        check("1回だけ変わっても、止まったまま", s.still());
        s.step(still(), 7000);
        check("変わって戻った（2回続けて差が出た）だけなら、止まったまま", s.still());
        s.step(still(), 8000);
        s.step(moving(2), 8500 + 500);
        s.step(moving(3), 9500 + 500);
        check("2回続けて変わっても、止まったまま", s.still());
        s.step(moving(4), 11000);
        check("3回続けて変われば、動いている", !s.still());
        check("動き出してすぐは、車線の知らせを出さない", !s.settled(11000));
        for (int t = 12; t <= 21; t++) s.step(moving(t), t * 1000);
        check("動き出して10秒たてば、出してよい", s.settled(21000));

        Stillness s2 = new Stillness();
        boolean any = false;
        for (int t = 0; t <= 60; t++) any |= s2.step(moving(t), t * 1000);
        check("ずっと走っていれば、止まっているとは言わない", !any && s2.settled(60000));
        check("1枚目だけでは、出してよいとは言わない", !new Stillness().settled(0));
        if (fails > 0) System.exit(1);
    }
}
