package dev.navi.dash;

public class WidgetPlaceTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    public static void main(String[] a) {
        float w = 1156, h = 650, m = 12, d = 1;
        WidgetPlace p = new WidgetPlace("radar", 110, 165, WidgetPlace.LEFT, 0, 40);
        check("最初は左上", p.ox(w, m, d) == 12 && p.oy(h, m, d) == 52);
        WidgetPlace s = new WidgetPlace("stats", 190, 60, WidgetPlace.RIGHT, 0, 12);
        check("右に寄せたものは、右の余白の内側", s.ox(w, m, d) == w - 12 - 190);
        WidgetPlace c = new WidgetPlace("counts", 240, 34, WidgetPlace.CENTER, 0, 0);
        check("真ん中に寄せたものは、真ん中", c.ox(w, m, d) == w / 2 - 120);
        check("部品の上を押すと、その部品", p.hit(60, 120, w, h, m, d));
        check("離れたところは、部品ではない", !p.hit(600, 400, w, h, m, d));
        p.move(400, 200, w, h, m, d);
        check("指で動かせる", Math.abs(p.ox(w, m, d) - 412) < 1 && Math.abs(p.oy(h, m, d) - 252) < 1);
        p.move(5000, 5000, w, h, m, d);
        check("画面の外へは出ない", p.ox(w, m, d) + 110 <= w + 0.5f && p.oy(h, m, d) + 165 <= h + 0.5f);
        p.zoom(10);
        check("大きくしすぎない", p.scale == WidgetPlace.MAX_SCALE);
        p.zoom(0.01f);
        check("小さくしすぎない", p.scale == WidgetPlace.MIN_SCALE);
        p.reset();
        check("長押しで、最初の場所に戻る", p.ox(w, m, d) == 12 && p.scale == 1);
        System.out.println(n + "項目すべて合格");
    }
}
