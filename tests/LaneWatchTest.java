package dev.navi.dash;

public class LaneWatchTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    /** 道路（明るさ90）に、左右の白線（220、幅6）を描いた行。shift だけ線が動く（車が逆へ寄る）。 */
    static int[][] frame(float shift, boolean leftOn) {
        int[][] rows = new int[LaneWatch.ROWS.length][];
        for (int i = 0; i < rows.length; i++) {
            int dy = LaneWatch.ROWS[i] - 204;
            int[] r = new int[LaneWatch.W];
            java.util.Arrays.fill(r, 90);
            float l = LaneWatch.LEFT0 - dy * 2.2f + shift, rr = LaneWatch.RIGHT0 + dy * 2.2f + shift;
            for (int x = 0; x < r.length; x++) {
                if (leftOn && Math.abs(x - l) <= 3) r[x] = 220;
                if (Math.abs(x - rr) <= 3) r[x] = 220;
            }
            rows[i] = r;
        }
        return rows;
    }
    public static void main(String[] a) {
        float[] xs = LaneWatch.lines(frame(0, true)[3]);
        check("1行から、左右の線を2本見つける", xs.length == 2 && Math.abs(xs[0] - 162.4f) < 2 && Math.abs(xs[1] - 299.6f) < 2);
        LaneWatch w = new LaneWatch();
        int worst = 0;
        for (int i = 0; i < 200; i++) worst = Math.max(worst, w.step(frame((float) Math.sin(i / 10.0) * 8, true)));
        check("真ん中で少し揺れるだけなら鳴らさない", worst == 0);
        LaneWatch d = new LaneWatch();
        int first = -1, level = 0;
        for (int i = 0; i < 120; i++) {
            int s = d.step(frame(-i * 1.0f, i % 4 != 0));
            if (s > 0 && first < 0) first = i;
            level = Math.max(level, s);
        }
        check("右の線へゆっくり寄ると、注意が出る", first > 0 && level >= Alarm.NOTICE);
        check("さらに寄ると、警告になる", level == Alarm.WARNING);
        LaneWatch e = new LaneWatch();
        int quiet = 0;
        for (int i = 0; i < 50; i++) quiet = Math.max(quiet, e.step(new int[LaneWatch.ROWS.length][]));
        check("線が見えないときは鳴らさない", quiet == 0);
        LaneWatch p = new LaneWatch();
        int parked = 0;
        for (int i = 0; i < 200; i++) parked = Math.max(parked, p.step(frame(-60, true)));
        check("止まったまま、線が真ん中にあるだけ（駐車場）なら鳴らさない", parked == 0);
        LaneWatch h = new LaneWatch();
        int late = 0;
        for (int i = 0; i < 60; i++) h.step(frame(-i * 1.0f, true));
        for (int i = 0; i < 100; i++) { int v = h.step(frame(-60, true)); if (i >= 50) late = Math.max(late, v); }
        check("寄ったまま止まっても、8秒で鳴りやむ", late == 0);
        System.out.println(n + "項目すべて合格");
    }
}
