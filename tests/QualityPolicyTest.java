package dev.navi.dash;

import dev.navi.dash.QualityPolicy.Level;
import java.util.Random;

public class QualityPolicyTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    public static void main(String[] a) {
        QualityPolicy p = new QualityPolicy();
        check("余裕があればフルHD", p.start(1500, false, 0) == Level.FULL_HD);
        check("空きが少なめなら720p", p.start(1000, false, 0) == Level.HD);
        check("少し熱ければ720p", p.start(1500, false, 2) == Level.HD);
        check("危ないときは始めない", p.start(300, false, 0) == Level.STOP
                && p.start(1500, true, 0) == Level.STOP && p.start(1500, false, 4) == Level.STOP);
        p.start(1500, false, 0);
        check("1回だけの低下では変えない", p.check(700, false, 0) == Level.FULL_HD
                && p.check(1200, false, 0) == Level.FULL_HD && p.check(700, false, 0) == Level.FULL_HD);
        check("2回続いたら720p", p.check(700, false, 0) == Level.HD);
        check("録画中は上げ直さない", p.check(3000, false, 0) == Level.HD);
        check("720pは350MB以上なら続ける", p.check(400, false, 3) == Level.HD && p.check(400, false, 3) == Level.HD);
        check("720pでも足りなければ止める", p.check(300, false, 0) == Level.HD && p.check(300, false, 0) == Level.STOP);
        p.start(1500, false, 0);
        check("メモリ不足の知らせですぐ下げ、続けば止める", p.check(1500, true, 0) == Level.HD
                && p.check(1500, true, 0) == Level.STOP);
        p.start(1500, false, 0);
        check("とても熱ければすぐ止める", p.check(1500, false, 4) == Level.STOP);
        check("止まった後、勝手には再開しない", p.check(3000, false, 0) == Level.STOP);
        Random r = new Random(1);
        boolean ok = true;
        for (int i = 0; i < 10000; i++) {
            Level before = p.start(r.nextInt(3000), r.nextInt(20) == 0, r.nextInt(5));
            for (int k = 0; k < 20; k++) {
                Level now = p.check(r.nextInt(3000), r.nextInt(20) == 0, r.nextInt(5));
                if (now.ordinal() > before.ordinal()) ok = false;
                before = now;
            }
        }
        check("20万回試しても、録画中に画質が上がらない", ok);
        System.out.println(n + "項目すべて合格");
    }
}
