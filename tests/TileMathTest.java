package dev.navi.dash;

public class TileMathTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    public static void main(String[] a) {
        // 東京駅（北緯35.681、東経139.767）の z16 のタイルは 58211, 25806（(139.767+180)/360×65536 ≒ 58211.8）。
        int z = 16;
        int tx = (int) Math.floor(TileMath.px(139.767, z) / 256), ty = (int) Math.floor(TileMath.py(35.681, z) / 256);
        check("東京駅のタイル番号 " + tx + "," + ty, tx == 58211 && ty == 25806);
        check("経度0・緯度0は世界の真ん中", Math.abs(TileMath.px(0, 0) - 128) < 1e-9 && Math.abs(TileMath.py(0, 0) - 128) < 1e-9);
        double m = TileMath.metersPerPx(35.681, z);
        check("z16 の東京で1画素は約1.94m（" + m + "）", Math.abs(m - 1.94) < 0.02);
        int[] r = TileMath.range(35.681, 139.767, z, 190);
        int n = (r[2] - r[0] + 1) * (r[3] - r[1] + 1);
        check("半径190mなら、取るタイルは1〜4枚（" + n + "）", n >= 1 && n <= 4);
        int[] e = TileMath.range(85, 179.999, 2, 1e7);
        check("世界の端でも、番号は範囲の中", e[0] >= 0 && e[1] >= 0 && e[2] <= 3 && e[3] <= 3);
        if (fails > 0) System.exit(1);
    }
}
