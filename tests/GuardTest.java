package dev.navi.dash;

public class GuardTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    public static void main(String[] a) {
        int P = Detection.PERSON, V = Detection.VEHICLE;
        Guard g = new Guard();
        check("走っているときは出さない", !g.step(false, new int[] {P}, new float[] {3}, new float[] {0}, 1, 0));
        check("止まっていて、近くに人がいれば出す", g.step(true, new int[] {P}, new float[] {3}, new float[] {0}, 1, 1000) && g.lastMeters == 3);
        check("すぐあとは、同じ人で出さない", !g.step(true, new int[] {P}, new float[] {2}, new float[] {0}, 1, 30000));
        check("1分たてば、また出す", g.step(true, new int[] {P}, new float[] {2}, new float[] {0}, 1, 61000));
        Guard g2 = new Guard();
        check("遠くの人では出さない", !g2.step(true, new int[] {P}, new float[] {9}, new float[] {0}, 1, 0));
        check("横に離れた人では出さない", !g2.step(true, new int[] {P}, new float[] {4}, new float[] {2.2f}, 1, 0));
        check("車では出さない", !g2.step(true, new int[] {V}, new float[] {3}, new float[] {0}, 1, 0));
        check("いちばん近い人の距離を覚える", g2.step(true, new int[] {P, P}, new float[] {5, 2.5f}, new float[] {0, 1}, 2, 0) && g2.lastMeters == 2.5f);
        if (fails > 0) System.exit(1);
    }
}
