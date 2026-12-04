package dev.navi.dash;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;

public class OfflineLimitsTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    static byte[] file(int[][] segs) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream o = new DataOutputStream(b);
        o.writeInt(OfflineLimits.MAGIC);
        o.writeInt(OfflineLimits.VERSION);
        o.writeInt(segs.length);
        for (int[] s : segs) {
            for (int i = 0; i < 4; i++) o.writeInt(s[i]);
            o.writeShort(s[4]);
        }
        return b.toByteArray();
    }

    public static void main(String[] a) throws Exception {
        // 東西にのびる高速道路（北緯35.5、東経139.50〜139.52、100km/h）と、その少し北の別の高速（80、書いてないもの）。
        int[][] segs = {
            {35_500_000, 139_500_000, 35_500_000, 139_510_000, 100},
            {35_500_000, 139_510_000, 35_500_000, 139_520_000, 100},
            {35_510_000, 139_500_000, 35_510_000, 139_520_000, 0},
        };
        OfflineLimits o = OfflineLimits.read(new ByteArrayInputStream(file(segs)));
        check("3本読める", o.size() == 3);
        SpeedLimit.Result r = o.lookup(35.50010, 139.505);   // 約11m北
        check("11m の所は 100（" + r.kmh + "）", r.kmh == 100 && !r.assumed);
        r = o.lookup(35.50010, 139.5100);   // 升目の境い目でも
        check("線のつなぎ目でも 100", r.kmh == 100);
        r = o.lookup(35.5005, 139.505);   // 約56m北
        check("56m 離れたら出さない", r.kmh == 0);
        r = o.lookup(35.51001, 139.51);
        check("書いてない高速は 既定100", r.kmh == 100 && r.assumed);
        r = o.lookup(34.0, 135.0);
        check("遠くでは出さない", r.kmh == 0);
        double m = OfflineLimits.distance(35.5001, 139.505, 35.5, 139.50, 35.5, 139.51);
        check("点と線の距離 約11m（" + Math.round(m) + "）", Math.abs(m - 11.1) < 0.5);
        boolean bad = false;
        try { OfflineLimits.read(new ByteArrayInputStream(new byte[] {1, 2, 3, 4, 0, 0, 0, 1})); } catch (java.io.IOException e) { bad = true; }
        check("違うファイルは読まない", bad);
        if (fails > 0) System.exit(1);
        System.out.println("すべて合格");
    }
}
