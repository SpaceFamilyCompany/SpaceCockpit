package dev.navi.dash;

public class RadarPlaceTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    public static void main(String[] a) {
        float w = 1156, h = 650, m = 12, d = 1;
        RadarPlace p = new RadarPlace();
        check("最初は左上の今までの場所", p.ox(w, m, d) == 112 && p.oy(h, m, d) == 162);
        check("扇の上を押すと、レーダー", p.hit(112, 100, w, h, m, d));
        check("離れたところは、レーダーではない", !p.hit(600, 400, w, h, m, d));
        p.move(400, 200, w, h, m, d);
        check("指で動かせる", Math.abs(p.ox(w, m, d) - 512) < 1 && Math.abs(p.oy(h, m, d) - 362) < 1);
        p.move(5000, 5000, w, h, m, d);
        check("画面の外へは出ない", p.ox(w, m, d) <= w && p.oy(h, m, d) <= h);
        p.zoom(10);
        check("大きくしすぎない", p.scale == RadarPlace.MAX_SCALE);
        p.zoom(0.01f);
        check("小さくしすぎない", p.scale == RadarPlace.MIN_SCALE);
        p.full = true;
        check("全画面のときは、映像の操作を邪魔しない", !p.hit(p.ox(w, m, d), p.oy(h, m, d) - 10, w, h, m, d));
        System.out.println(n + "項目すべて合格");
    }
}
