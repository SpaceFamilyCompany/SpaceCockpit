package dev.navi.dash;

/**
 * HUD に出す走行データ。ナビの GPS でも、iPhone から届いた値でも使えるように、
 * 受け取り方とは分けてある。値がない、古い、おかしいときは NaN にする（画面では「--」）。
 * 時刻は、戻らない時計のミリ秒。
 */
class DriveData {
    static final long GPS_STALE_MS = 5000, G_STALE_MS = 1000;
    /** これより間が空いた区間は、走った距離に入れない（トンネルなどで推測しない）。 */
    static final long MAX_GAP_MS = 3000;
    private static final float MAX_SPEED = 90f;       // m/s
    private static final float MAX_ACCURACY = 50f;    // m
    private static final float MIN_MOVING = 1.4f;     // m/s（約5km/h）

    private float speed = Float.NaN, bearing = Float.NaN, altitude = Float.NaN;
    private long gpsAt = -1;
    private float forward = Float.NaN, side = Float.NaN;
    private long gAt = -1;
    private double meters;

    /** 使えない値は NaN で渡す。受け取れたときだけ true を返す。 */
    boolean gps(float newSpeed, float newBearing, float newAltitude, float accuracy, long at) {
        if (!(newSpeed >= 0 && newSpeed <= MAX_SPEED)) return false;
        if (!(accuracy >= 0 && accuracy <= MAX_ACCURACY)) return false;
        if (gpsAt >= 0 && at <= gpsAt) return false;
        long gap = at - gpsAt;
        if (gpsAt >= 0 && gap <= MAX_GAP_MS && newSpeed >= MIN_MOVING && speed >= MIN_MOVING) {
            meters += (speed + newSpeed) / 2.0 * gap / 1000.0;
        }
        speed = newSpeed;
        // 止まっているときの方角は、あてにならない。
        bearing = newSpeed >= MIN_MOVING && newBearing >= 0 && newBearing <= 360
                ? newBearing % 360 : Float.NaN;
        altitude = newAltitude >= -500 && newAltitude <= 9000 ? newAltitude : Float.NaN;
        gpsAt = at;
        return true;
    }

    /** 車の向きに合わせ、重力を除いた加速度（G）。前と右がプラス。 */
    boolean acceleration(float newForward, float newSide, long at) {
        if (!(Math.abs(newForward) <= 3) || !(Math.abs(newSide) <= 3)) return false;
        if (gAt >= 0 && at <= gAt) return false;
        forward = newForward;
        side = newSide;
        gAt = at;
        return true;
    }

    private static boolean fresh(long at, long now, long limit) {
        return at >= 0 && now >= at && now - at <= limit;
    }

    boolean hasGps(long now) { return fresh(gpsAt, now, GPS_STALE_MS); }
    boolean hasG(long now) { return fresh(gAt, now, G_STALE_MS); }
    float kmh(long now) { return hasGps(now) ? speed * 3.6f : Float.NaN; }
    float bearing(long now) { return hasGps(now) ? bearing : Float.NaN; }
    float altitude(long now) { return hasGps(now) ? altitude : Float.NaN; }
    float forward(long now) { return hasG(now) ? forward : Float.NaN; }
    float side(long now) { return hasG(now) ? side : Float.NaN; }
    double km() { return meters / 1000; }

    static String direction(float degrees) {
        if (!(degrees >= 0 && degrees <= 360)) return "--";
        String[] names = {"北", "北東", "東", "南東", "南", "南西", "西", "北西"};
        return names[Math.round(degrees / 45f) % 8];
    }
}
