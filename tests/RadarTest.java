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
        // メートルで出す計算（#7）
        float h = 1.2f, v = 50, hf = 90, hor = 0.45f;
        check("地平線のすぐ下は遠い", Radar.distanceFromFoot(0.46f, h, v, hor) > 50);
        check("地平線より上は、いちばん遠い", Radar.distanceFromFoot(0.3f, h, v, hor) == Radar.FAR_M);
        check("真下に近いほど近い", Radar.distanceFromFoot(0.95f, h, v, hor) < Radar.distanceFromFoot(0.7f, h, v, hor));
        check("距離は高さに比例する", Math.abs(Radar.distanceFromFoot(0.8f, 2.4f, v, hor) / Radar.distanceFromFoot(0.8f, 1.2f, v, hor) - 2) < 1e-4);
        check("画角90度の端は45度", Math.abs(Radar.bearing(1, 90) - 45) < 1e-3 && Math.abs(Radar.bearing(0, 90) + 45) < 1e-3);
        check("真ん中は0度、画角が狭いと端も小さい", Radar.bearing(0.5f, 60) == 0 && Radar.bearing(1, 60) < 45 && Radar.bearing(1, 60) > 0);
        float w = Radar.distanceFromWidth(0.1f, hf, Radar.VEHICLE_WIDTH_M);
        check("幅からの距離：画角90度で幅10%なら8.5m", Math.abs(w - 8.5f) < 1e-3);
        check("幅が広いほど近い", Radar.distanceFromWidth(0.2f, hf, 1.7f) < w);
        check("食い違いが小さければ、足元の値", Radar.vehicleDistance(10, 12) == 10);
        check("食い違いが大きければ、幅の値", Radar.vehicleDistance(30, 10) == 10 && Radar.vehicleDistance(10, 30) == 30);
        System.out.println(n + "項目すべて合格");
    }
}
