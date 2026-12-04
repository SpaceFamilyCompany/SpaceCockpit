package dev.navi.dash;

public class ApproachTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    /** 自分の車線の、距離 m の足元の高さ。 */
    static float bottomAt(float m) { return Radar.rowAt(m); }
    static int run(Approach a, float startM, float speed, float seconds) {
        int worst = 0;
        for (int i = 0; i <= seconds * 5; i++) {
            float m = startM - speed * i / 5f;
            if (m < 3) break;
            worst = Math.max(worst, a.step(new int[] {1}, new float[] {Radar.CENTER_X}, new float[] {bottomAt(m)}, 1, i * 200L));
        }
        return worst;
    }
    public static void main(String[] a) {
        check("止まった車の後ろで止まっているだけなら鳴らない", run(new Approach(), 8, 0, 20) == 0);
        check("同じ速さで走っている前の車には鳴らない", run(new Approach(), 15, 0.5f, 20) == 0);
        check("前の車に急に近づくと、危険", run(new Approach(), 22, 10, 3) == Alarm.DANGER);
        Approach slow = new Approach();
        int first = 0;
        for (int i = 0; i <= 40 && first == 0; i++) {
            float m = 15 - 4.5f * i / 5f;   // 時速16kmで近づく（2.15 からは、ノロノロの3.5m/s未満は鳴らさない）
            first = slow.step(new int[] {1}, new float[] {Radar.CENTER_X}, new float[] {bottomAt(m)}, 1, i * 200L);
        }
        check("近づいていくと、危険の前に注意が出る", first == Alarm.WARNING);
        Approach side = new Approach();
        int s = 0;
        for (int i = 0; i < 15; i++) {
            float m = 22 - 10 * i / 5f;
            s = Math.max(s, side.step(new int[] {2}, new float[] {Radar.xAt(1, m)}, new float[] {bottomAt(m)}, 1, i * 200L));
        }
        check("となりの車線の車には鳴らない", s == 0);
        check("渋滞のノロノロ（毎秒2.5m）で前に寄っても鳴らない", run(new Approach(), 10, 2.5f, 3) == 0);
        Approach jump = new Approach();
        int j = 0;
        for (int i = 0; i < 15; i++) {
            float m = i == 7 ? 6 : 14;   // 1回だけ距離が近く見えた（片目の距離のぶれ）
            j = Math.max(j, jump.step(new int[] {3}, new float[] {Radar.CENTER_X}, new float[] {bottomAt(m)}, 1, i * 200L));
        }
        check("1回だけ近く見えても鳴らない", j == 0);
        System.out.println(n + "項目すべて合格");
    }
}
