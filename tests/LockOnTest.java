package dev.navi.dash;

import java.util.Collections;

public class LockOnTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    static Detection at(float x) { return new Detection(Detection.PERSON, .55f, x, .3f, x + .2f, .6f); }
    public static void main(String[] a) {
        check("大きい枠から始まる", LockOn.scale(0) > 2 && !LockOn.locked(0));
        boolean down = true;
        for (long t = 1; t <= LockOn.MS; t++) {
            down &= LockOn.scale(t) <= LockOn.scale(t - 1);
        }
        check("縮むだけで、行ったり来たりしない", down);
        check("合った後は動かない", LockOn.locked(LockOn.MS) && LockOn.scale(LockOn.MS) == 1
                && LockOn.scale(99999) == 1);

        Tracker t = new Tracker();
        t.update(Collections.singletonList(at(.1f)), 1000);
        check("1回だけではロックオンしない", t.visible(1000).isEmpty());
        t.update(Collections.singletonList(at(.11f)), 1200);
        check("出した時から数える", t.visible(1300).get(0).age(1300) == 0);
        t.update(Collections.singletonList(at(.12f)), 1500);
        check("最後に見つけてからの時間が分かる", t.visible(1800).get(0).unseen(1800) == 300);
        check("追いかけている間は、やり直さない", t.visible(1800).get(0).age(1800) == 500);
        check("見失ったら消す", t.visible(8001).isEmpty());
        t.update(Collections.singletonList(at(.12f)), 8300);
        t.update(Collections.singletonList(at(.12f)), 8500);
        check("見つけ直したら、最初からロックオンする", t.visible(8550).get(0).age(8550) == 0);
        System.out.println(n + "項目すべて合格");
    }
}
