package dev.navi.dash;

import java.util.Arrays;
import java.util.Collections;

public class SpeedLimitTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    static SpeedLimit.Way w(String h, String m) { return new SpeedLimit.Way(h, m, null); }

    public static void main(String[] a) {
        check("100 を読む", SpeedLimit.parse("100") == 100);
        check("80 km/h を読む", SpeedLimit.parse("80 km/h") == 80);
        check("100;80 は最初の 100", SpeedLimit.parse("100;80") == 100);
        check("mph は使わない", SpeedLimit.parse("60 mph") == 0);
        check("JP:motorway などの文字は 0", SpeedLimit.parse("JP:motorway") == 0);
        check("null は 0", SpeedLimit.parse(null) == 0);

        check("道がなければ出さない", SpeedLimit.pick(Collections.<SpeedLimit.Way>emptyList()).kmh == 0);
        check("一般道だけなら出さない", SpeedLimit.pick(Arrays.asList(w("trunk", "60"), w("primary", "50"))).kmh == 0);
        SpeedLimit.Result r = SpeedLimit.pick(Arrays.asList(w("motorway", "120")));
        check("本線の 120", r.kmh == 120 && !r.assumed);
        r = SpeedLimit.pick(Arrays.asList(w("motorway", null)));
        check("書いてなければ日本の既定 100（既定と分かる）", r.kmh == 100 && r.assumed);
        r = SpeedLimit.pick(Arrays.asList(w("motorway_link", "40"), w("motorway", "80")));
        check("出入口の 40 より本線の 80", r.kmh == 80);
        check("出入口だけなら出さない", SpeedLimit.pick(Arrays.asList(w("motorway_link", "40"))).kmh == 0);
        r = SpeedLimit.pick(Arrays.asList(w("motorway", "100"), w("motorway", "80"), w("motorway", "100")));
        check("値が違えば多い方（100）", r.kmh == 100);
        r = SpeedLimit.pick(Arrays.asList(w("motorway", "100"), w("motorway", "80")));
        check("同じ数なら小さい方（80）", r.kmh == 80);

        check("遅いときは調べない", !SpeedLimit.due(40, 1000, 200_000, true));
        check("速くて初めてなら調べる", SpeedLimit.due(80, 0, 0, true));
        check("400m 進んだら調べ直す", SpeedLimit.due(80, 450, 10_000, false));
        check("90秒たったら調べ直す", SpeedLimit.due(80, 100, 95_000, false));
        check("近くて新しければ調べない", !SpeedLimit.due(80, 100, 10_000, false));
        double m = SpeedLimit.meters(35.0, 139.0, 35.001, 139.0);
        check("緯度0.001度は約111m（" + Math.round(m) + "）", Math.abs(m - 111.3) < 1);
        check("問い合わせに半径30mと高速道路", SpeedLimit.query(35.1, 139.2).contains("around:30,35.100000,139.200000")
                && SpeedLimit.query(35.1, 139.2).contains("motorway"));
        if (fails > 0) System.exit(1);
        System.out.println("すべて合格");
    }
}
