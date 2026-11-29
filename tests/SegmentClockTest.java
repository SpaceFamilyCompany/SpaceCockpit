package dev.navi.dash;

import dev.navi.dash.SegmentClock.Action;

public class SegmentClockTest {
    static int n;
    static void check(String name, boolean ok, String detail) {
        if (!ok) throw new AssertionError("NG " + name + " " + detail);
        n++;
        System.out.println("PASS " + name + "  " + detail);
    }

    /** 1秒にfps枚・定期のキーフレームをkeyEveryコマごとに出し、頼まれたら2コマ後に出す。 */
    static void run(String name, int fps, int keyEvery, long offset) {
        SegmentClock c = new SegmentClock();
        int total = fps * 60 * 10, files = 0, written = 0, skipped = 0, askAt = -1;
        long start = 0, longest = 0, shortest = Long.MAX_VALUE, last = -1;
        boolean ordered = true, zero = true;
        for (int i = 0; i < total; i++) {
            long t = offset + i * 1_000_000L / fps;
            boolean key = i % keyEvery == 0 || i == askAt;
            Action a = c.next(t, key);
            if (a == Action.SKIP) { skipped++; continue; }
            if (a == Action.NEW_FILE) {
                if (files > 0) { longest = Math.max(longest, t - start); shortest = Math.min(shortest, t - start); }
                files++;
                start = t;
                zero &= key && c.inFile(t) == 0;
                last = -1;
            }
            if (c.askKey(t)) askAt = i + 2;
            ordered &= c.inFile(t) > last;
            last = c.inFile(t);
            written++;
        }
        check(name + "：10分で10本", files == 10, files + "本");
        check(name + "：1本は60.0〜60.2秒", shortest >= 60_000_000L && longest <= 60_200_000L,
                String.format("%.2f〜%.2f秒", shortest / 1e6, longest / 1e6));
        check(name + "：1コマも落とさず、先頭はキーフレーム", written == total && skipped == 0 && ordered && zero, written + "コマ");
    }

    public static void main(String[] a) {
        run("20コマ/秒", 20, 30, 0);
        run("30コマ/秒・時計が大きい値", 30, 30, 9_000_000_000_000L);
        run("定期のキーフレームが少ない", 20, 1_000_000, 5);
        SegmentClock c = new SegmentClock();
        check("キーフレームが来るまでは保存しない", c.next(0, false) == Action.SKIP && !c.askKey(90_000_000L)
                && c.next(50_000, true) == Action.NEW_FILE, "");
        check("1分たっても、キーフレームでなければ区切らない", c.next(70_000_000L, false) == Action.WRITE
                && c.askKey(70_000_000L) && !c.askKey(70_050_000L) && c.next(70_100_000L, true) == Action.NEW_FILE, "");
        System.out.println(n + "項目すべて合格");
    }
}
