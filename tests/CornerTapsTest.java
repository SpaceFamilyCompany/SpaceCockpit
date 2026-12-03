package dev.navi.dash;

public class CornerTapsTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    static int taps(CornerTaps c, int n, long gap, float x) {
        int hits = 0;
        for (int i = 0; i < n; i++) if (c.down(x, 30, 1000 + i * gap)) hits++;
        return hits;
    }

    public static void main(String[] a) {
        check("左上を7回で開く", taps(new CornerTaps(), 7, 300, 40) == 1);
        check("6回では開かない", taps(new CornerTaps(), 6, 300, 40) == 0);
        check("3秒をこえたら数え直す", taps(new CornerTaps(), 7, 600, 40) == 0);
        check("角の外では開かない", taps(new CornerTaps(), 7, 300, 500) == 0);
        CornerTaps c = new CornerTaps();
        for (int i = 0; i < 5; i++) c.down(40, 30, 1000 + i * 100);
        c.down(800, 400, 1600);
        boolean opened = false;
        for (int i = 0; i < 2; i++) opened |= c.down(40, 30, 1700 + i * 100);
        check("途中でほかの場所を押したら数え直す", !opened);
        CornerTaps d = new CornerTaps();
        check("開いたあとは、また7回から", taps(d, 7, 100, 40) == 1 && taps(d, 6, 100, 40) == 0);
        if (fails > 0) System.exit(1);
    }
}
