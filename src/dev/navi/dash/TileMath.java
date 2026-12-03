package dev.navi.dash;

/** 地図のタイル（Webメルカトル、256画素）の計算。Android を使わないので、Mac で確かめられる。 */
final class TileMath {
    static final int SIZE = 256;
    static final double EARTH = 6378137.0;

    private TileMath() { }

    /** 世界全体を 256×2^z 画素としたときの x（左端0）。 */
    static double px(double lon, int z) {
        return (lon + 180.0) / 360.0 * SIZE * (1 << z);
    }

    /** 同じく y（上端0）。 */
    static double py(double lat, int z) {
        double s = Math.sin(Math.toRadians(Math.max(-85.0511, Math.min(85.0511, lat))));
        return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * SIZE * (1 << z);
    }

    /** その緯度で、1画素が何メートルか。 */
    static double metersPerPx(double lat, int z) {
        return 2 * Math.PI * EARTH * Math.cos(Math.toRadians(lat)) / (SIZE * (double) (1 << z));
    }

    /** 中心から radiusM メートルの範囲にかかるタイルの番号 {x0, y0, x1, y1}（両端を含む）。 */
    static int[] range(double lat, double lon, int z, double radiusM) {
        double r = radiusM / metersPerPx(lat, z);
        double cx = px(lon, z), cy = py(lat, z);
        int max = (1 << z) - 1;
        return new int[] {
            clamp((int) Math.floor((cx - r) / SIZE), max), clamp((int) Math.floor((cy - r) / SIZE), max),
            clamp((int) Math.floor((cx + r) / SIZE), max), clamp((int) Math.floor((cy + r) / SIZE), max)};
    }

    private static int clamp(int v, int max) { return Math.max(0, Math.min(max, v)); }
}
