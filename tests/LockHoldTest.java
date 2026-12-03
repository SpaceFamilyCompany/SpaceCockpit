package dev.navi.dash;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** ナビで測った時間で、AIの結果が届く順番をまねて、ロックオンが続くかを確かめる。 */
public class LockHoldTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }

    /** 60秒間まねる。miss は、AIが見逃す割合。speed は、1秒に横へ動く量（画面の幅を1とする）。 */
    /** 同時に出た印の、いちばん多い数。 */
    static int most;
    /** チップの温度。休む長さが変わる。 */
    static int temp = 60;
    /** 印が2つ以上出ていた時間の合計（ミリ秒）。 */
    static long doubled;

    static int locks(long objectMs, long signalMs, double miss, double speed, long seed) {
        Tracker t = new Tracker();
        AiPace pace = new AiPace();
        pace.temperature(temp);
        Random random = new Random(seed);
        // 新しいロックオンだけを数える。2つ出ている間に、交互に数えない。
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        long capture = -1, result = -1;
        boolean signal = false, left = false;
        Region region = Region.ALL;
        for (long now = 0; now < 60000; now += 10) {
            if (result >= 0 && now >= result) {
                if (signal) {
                    pace.rest(capture, now);
                } else {
                    pace.finished(capture, now);
                    List<Detection> found = new ArrayList<>();
                    Detection c = car(capture, speed);
                    // その範囲に全体が入るときだけ、AIに見える。
                    if (region.covers(c) && random.nextDouble() >= miss) found.add(c);
                    t.update(found, capture, region);
                }
                result = -1;
            }
            if (now % 50 != 0) continue;
            List<Tracker.Track> shown = t.visible(now);
            most = Math.max(most, shown.size());
            if (shown.size() > 1) doubled += 50;
            for (Tracker.Track v : shown) ids.add(v.id);
            if (result < 0 && pace.due(now)) {
                signal = pace.signalTurn();
                if (!signal) {
                    if (!t.again()) left = !left;
                    region = left ? Region.RIGHT : Region.LEFT;
                }
                capture = now;
                result = now + (signal ? signalMs : objectMs);
            }
        }
        return ids.size();
    }

    /** 左右に行ったり来たりする車。 */
    static Detection car(long at, double speed) {
        double p = at / 1000.0 * speed % 1.2;
        float x = (float) (.1 + (p < .6 ? p : 1.2 - p));
        return new Detection(Detection.VEHICLE, .8f, x, .4f, x + .12f, .55f);
    }

    public static void main(String[] a) {
        int still = locks(250, 206, 0, 0, 1), fast = locks(250, 206, 0, .1, 1), misses = 0;
        for (int seed = 0; seed < 20; seed++) misses += locks(250, 206, .2, .05, seed);
        System.out.println("ロックオンした回数（60秒）：止まった車 " + still + " / 動く車 " + fast
                + " / 2割見逃す車（20回の平均） " + misses / 20.0);
        System.out.println("1台の車に、同時に出た印の最大：" + most);
        if (a.length > 0) return;
        check("左右を交互に調べても、1台の車に印は1つだけ", most == 1);
        check("見逃しがなければ、60秒間ずっと同じロックオン", still == 1 && fast == 1);
        check("2割見逃しても、ロックオンし直すのは60秒に平均0.2回まで", misses <= 24);
        for (int c : new int[] {60, 75}) for (double miss : new double[] {0, .1, .2}) for (double speed : new double[] {0, .05, .1}) {
            temp = c;
            int total = 0;
            doubled = 0;
            for (int seed = 0; seed < 200; seed++) total += locks(250, 206, miss, speed, seed);
            System.out.println("  " + c + "度 見逃し " + miss + " 速さ " + speed + " → 平均 " + total / 200.0
                    + " 回 / 印が2つの時間 平均 " + doubled / 200 + " ミリ秒");
            check("見逃し" + miss + "・速さ" + speed + "でも、やり直しは平均0.5回まで", total <= 300);
            check("印が2つ出る時間は、60秒に平均0.6秒まで", doubled <= 200 * 600);
        }
        System.out.println("ここまでで、同時に出た印の最大：" + most);
        System.out.println(n + "項目すべて合格");
    }
}
