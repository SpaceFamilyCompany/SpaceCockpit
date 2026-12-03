package dev.navi.dash;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 高速道路の最高速度（3.0、所長の希望 2026-12-03）。
 * GPSの位置の近くの道を OpenStreetMap（Overpass）で調べ、高速道路（motorway）なら、その最高速度を出す。
 * OSM に maxspeed が書いていない高速道路は、日本の既定の 100 km/h とする（「既定」と分かるようにする）。
 * 表示だけで、警告や音には使わない。
 */
final class SpeedLimit {
    /** 道1本分。highway は OSM の種類、maxspeed は書いてある値（なければ null）。 */
    static final class Way {
        final String highway, maxspeed, name;
        Way(String highway, String maxspeed, String name) {
            this.highway = highway;
            this.maxspeed = maxspeed;
            this.name = name;
        }
    }

    /** 結果。kmh が 0 なら、高速道路ではない（出さない）。 */
    static final class Result {
        final int kmh;
        /** OSM に書いてなく、日本の既定（100）を使った。 */
        final boolean assumed;
        final String name;
        Result(int kmh, boolean assumed, String name) {
            this.kmh = kmh;
            this.assumed = assumed;
            this.name = name;
        }
    }

    static final Result NONE = new Result(0, false, null);
    static final int JAPAN_MOTORWAY_DEFAULT = 100;

    private SpeedLimit() { }

    /** "100"、"80 km/h"、"100;80" などから、最初の数を読む。読めなければ 0。mph は使わない。 */
    static int parse(String maxspeed) {
        if (maxspeed == null) return 0;
        String s = maxspeed.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.contains("mph")) return 0;
        int v = 0, i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) {
            v = v * 10 + (s.charAt(i) - '0');
            i++;
        }
        return v >= 5 && v <= 160 ? v : 0;
    }

    /**
     * 近くの道から決める。本線（motorway）を、出入口（motorway_link）より優先する。
     * 本線が複数あって値が違うときは、いちばん多い値（同じ数なら小さい方）。高速道路がなければ NONE。
     */
    static Result pick(List<Way> ways) {
        Map<Integer, Integer> votes = new HashMap<>();
        String name = null;
        boolean motorway = false;
        for (Way w : ways) {
            if (!"motorway".equals(w.highway)) continue;
            motorway = true;
            if (name == null && w.name != null) name = w.name;
            int v = parse(w.maxspeed);
            if (v > 0) votes.put(v, votes.containsKey(v) ? votes.get(v) + 1 : 1);
        }
        if (!motorway) return NONE;
        if (votes.isEmpty()) return new Result(JAPAN_MOTORWAY_DEFAULT, true, name);
        int best = 0, count = 0;
        for (Map.Entry<Integer, Integer> e : votes.entrySet()) {
            int v = e.getKey(), n = e.getValue();
            if (n > count || (n == count && v < best)) {
                best = v;
                count = n;
            }
        }
        return new Result(best, false, name);
    }

    /** 前に調べた所から、もう一度調べるか。速いとき（時速60km以上）だけ、400m進むか90秒たったら。 */
    static boolean due(double kmh, double metersSinceLast, long msSinceLast, boolean never) {
        if (kmh < 60) return false;
        return never || metersSinceLast >= 400 || msSinceLast >= 90_000;
    }

    /** 2点の距離（m）。近い所だけなので、平面で近似する。 */
    static double meters(double lat1, double lon1, double lat2, double lon2) {
        double k = 111_320.0;
        double dx = (lon2 - lon1) * k * Math.cos(Math.toRadians((lat1 + lat2) / 2));
        double dy = (lat2 - lat1) * k;
        return Math.hypot(dx, dy);
    }

    /** Overpass に渡す問い合わせ。半径30m以内の高速道路（本線と出入口）。 */
    static String query(double lat, double lon) {
        return String.format(java.util.Locale.US,
                "[out:json][timeout:8];way(around:30,%.6f,%.6f)[highway~\"^motorway(_link)?$\"];out tags;", lat, lon);
    }
}
