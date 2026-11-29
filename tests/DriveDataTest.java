package dev.navi.dash;

public class DriveDataTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    static final float NONE = Float.NaN;

    public static void main(String[] a) {
        DriveData d = new DriveData();
        check("最初はすべて値なし", Float.isNaN(d.kmh(0)) && Float.isNaN(d.forward(0)) && d.km() == 0);
        for (int s = 0; s <= 60; s++) d.gps(10, 90, 12, 5, 1000 + s * 1000L);
        check("36km/hで60秒走ると0.6km", Math.abs(d.km() - 0.6) < 0.001
                && Math.abs(d.kmh(61000) - 36) < 0.01);
        check("東・標高", DriveData.direction(d.bearing(61000)).equals("東") && d.altitude(61000) == 12);
        check("5秒を過ぎたら速度を消す", !Float.isNaN(d.kmh(66000)) && Float.isNaN(d.kmh(66001))
                && Float.isNaN(d.bearing(66001)));
        double km = d.km();
        d.gps(10, 90, 12, 5, 121000);
        check("途切れた区間は距離に入れない", d.km() == km);
        check("古い時刻・同じ時刻は使わない", !d.gps(50, 0, 0, 5, 121000) && !d.gps(50, 0, 0, 5, 100000));
        check("おかしな速度は使わない", !d.gps(-1, 0, 0, 5, 122000) && !d.gps(200, 0, 0, 5, 122000)
                && !d.gps(NONE, 0, 0, 5, 122000));
        check("誤差が大きい・不明なら使わない", !d.gps(10, 0, 0, 80, 122000) && !d.gps(10, 0, 0, NONE, 122000));
        d.gps(0.3f, 45, NONE, 5, 122000);
        check("停車中は方角なし・標高なし", Float.isNaN(d.bearing(122000)) && Float.isNaN(d.altitude(122000)));
        km = d.km();
        for (int s = 1; s <= 600; s++) d.gps(0.4f, 45, 0, 8, 122000 + s * 1000L);
        check("停車中10分のふらつきで距離が増えない", d.km() == km);
        check("加速度", d.acceleration(0.2f, -0.1f, 5000) && d.forward(6000) == 0.2f
                && Float.isNaN(d.forward(6001)));
        check("おかしな加速度は使わない", !d.acceleration(9, 0, 7000) && !d.acceleration(NONE, 0, 7000)
                && !d.acceleration(0, 0, 4000));
        String[] want = {"北", "北東", "東", "南東", "南", "南西", "西", "北西"};
        boolean ok = true;
        for (int i = 0; i < 8; i++) ok &= DriveData.direction(i * 45).equals(want[i]);
        check("8方位と境目", ok && DriveData.direction(359).equals("北")
                && DriveData.direction(360).equals("北") && DriveData.direction(NONE).equals("--"));
        System.out.println(n + "項目すべて合格");
    }
}
