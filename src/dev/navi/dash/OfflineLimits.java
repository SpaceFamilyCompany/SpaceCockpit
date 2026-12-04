package dev.navi.dash;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 高速道路の最高速度を、ネットなしで引く（3.0）。Overpass は混んで答えないことがあるので、
 * 日本の高速道路の本線（motorway）を、先にMacで1つのファイルにしてSDカードに置いておく。
 * 作り方は tools/motorway.py。ファイルの形（すべてビッグエンディアン）：
 *   "SCML" 1、本数 n（int）、そのあと1本ずつ：緯度1・経度1・緯度2・経度2（int、100万分の1度）、最高速度（short、0は書いてない）
 * 読み込んだら、約1kmの升目に分けて、近くの線だけを調べる。
 */
final class OfflineLimits {
    static final int MAGIC = 0x53434D4C, VERSION = 1;
    /** この距離（m）より近い線を、今走っている道とみなす。Overpass と同じ。 */
    static final double NEAR_M = 30;
    private static final double CELL = 0.01;

    private final int[] lat1, lon1, lat2, lon2;
    private final short[] speed;
    private final Map<Long, int[]> cells = new HashMap<>();

    private OfflineLimits(int n) {
        lat1 = new int[n];
        lon1 = new int[n];
        lat2 = new int[n];
        lon2 = new int[n];
        speed = new short[n];
    }

    int size() { return speed.length; }

    static OfflineLimits read(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw));
        if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IOException("not a motorway file");
        int n = in.readInt();
        if (n < 0 || n > 5_000_000) throw new IOException("bad count " + n);
        OfflineLimits o = new OfflineLimits(n);
        for (int i = 0; i < n; i++) {
            o.lat1[i] = in.readInt();
            o.lon1[i] = in.readInt();
            o.lat2[i] = in.readInt();
            o.lon2[i] = in.readInt();
            o.speed[i] = in.readShort();
        }
        o.index();
        return o;
    }

    private static long key(int cy, int cx) { return ((long) cy << 32) ^ (cx & 0xFFFFFFFFL); }

    private static int cell(int micro) { return (int) Math.floor(micro / 1e6 / CELL); }

    /** 線が通る升目すべてに、その線の番号を入れる（線は短いので、両端の升目の四角で足りる）。 */
    private void index() {
        Map<Long, List<Integer>> tmp = new HashMap<>();
        for (int i = 0; i < speed.length; i++) {
            int y0 = Math.min(cell(lat1[i]), cell(lat2[i])), y1 = Math.max(cell(lat1[i]), cell(lat2[i]));
            int x0 = Math.min(cell(lon1[i]), cell(lon2[i])), x1 = Math.max(cell(lon1[i]), cell(lon2[i]));
            if ((y1 - y0 + 1) * (x1 - x0 + 1) > 64) continue;   // 長すぎる線（データの誤り）は使わない
            for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
                Long k = key(y, x);
                List<Integer> l = tmp.get(k);
                if (l == null) tmp.put(k, l = new ArrayList<>());
                l.add(i);
            }
        }
        for (Map.Entry<Long, List<Integer>> e : tmp.entrySet()) {
            int[] a = new int[e.getValue().size()];
            for (int i = 0; i < a.length; i++) a[i] = e.getValue().get(i);
            cells.put(e.getKey(), a);
        }
    }

    /** 点から線分までの距離（m）。近い所だけなので、平面で近似する。 */
    static double distance(double lat, double lon, double aLat, double aLon, double bLat, double bLon) {
        double k = 111_320.0, c = Math.cos(Math.toRadians(lat));
        double ax = (aLon - lon) * k * c, ay = (aLat - lat) * k, bx = (bLon - lon) * k * c, by = (bLat - lat) * k;
        double dx = bx - ax, dy = by - ay, len = dx * dx + dy * dy;
        double t = len == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len));
        return Math.hypot(ax + t * dx, ay + t * dy);
    }

    /** 近く（30m）の高速道路から、最高速度を決める。なければ NONE。 */
    SpeedLimit.Result lookup(double lat, double lon) {
        int cy = (int) Math.floor(lat / CELL), cx = (int) Math.floor(lon / CELL);
        List<SpeedLimit.Way> near = new ArrayList<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int y = cy - 1; y <= cy + 1; y++) for (int x = cx - 1; x <= cx + 1; x++) {
            int[] ids = cells.get(key(y, x));
            if (ids == null) continue;
            for (int i : ids) {
                if (!seen.add(i)) continue;
                double m = distance(lat, lon, lat1[i] / 1e6, lon1[i] / 1e6, lat2[i] / 1e6, lon2[i] / 1e6);
                if (m <= NEAR_M) near.add(new SpeedLimit.Way("motorway", speed[i] > 0 ? String.valueOf(speed[i]) : null, null));
            }
        }
        return SpeedLimit.pick(near);
    }
}
