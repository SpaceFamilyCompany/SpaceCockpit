package dev.navi.dash;

public class RadarTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    public static void main(String[] a) {
        check("真ん中は真正面", Radar.angle(0.5f) == 0);
        check("左端と右端は扇の両端", Radar.angle(0) == -45 && Radar.angle(1) == 45);
        check("外にはみ出しても扇の中", Radar.angle(-0.3f) == -45 && Radar.angle(1.4f) == 45);
        check("足元が映像の下なら、すぐ前", Radar.range(1) == 0);
        check("足元が地平線近くなら、いちばん遠い", Radar.range(0.45f) == 1 && Radar.range(0.2f) == 1);
        check("下にあるほど近い", Radar.range(0.9f) < Radar.range(0.7f));
        check("LockOnは、回りながら合い、合ったら止まる", LockOn.spin(0) == 45 && LockOn.spin(LockOn.MS) == 0 && LockOn.spin(LockOn.MS * 3) == 0);
        check("真ん前のすぐ近くは赤", Radar.zone(0, 0.1f) == Radar.DANGER);
        check("少し先の正面は黄", Radar.zone(5, 0.4f) == Radar.CAUTION);
        check("近くても横は赤にしない", Radar.zone(20, 0.1f) == Radar.CAUTION && Radar.zone(40, 0.1f) == Radar.CLEAR);
        check("遠くは何もなし", Radar.zone(0, 0.8f) == Radar.CLEAR);
        System.out.println(n + "項目すべて合格");
    }
}
