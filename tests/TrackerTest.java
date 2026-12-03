package dev.navi.dash;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 見つけたものを追いかける計算のテスト。AIの出力は AiOutputTest で確かめる。 */
public class TrackerTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    static Detection at(int kind, float x) { return new Detection(kind, .55f, x, .3f, x + .2f, .6f); }

    public static void main(String[] a) throws Exception {
        Tracker t = new Tracker();
        t.update(Collections.singletonList(at(0, .1f)), 1000);
        check("1回だけでは出さない", t.visible(1000).isEmpty());
        t.update(Collections.singletonList(at(0, .15f)), 1200);
        List<Tracker.Track> v = t.visible(1200);
        int id = v.get(0).id;
        check("2回続いたら出す", v.size() == 1);
        float before = v.get(0).left;
        float mid = t.visible(1250).get(0).left, late = t.visible(1800).get(0).left;
        check("滑らかに寄り、推測は0.45秒分まで", before < mid && mid < late && late > .15f && late <= .2064f);
        t.update(Collections.singletonList(at(0, .2f)), 1900);
        check("動いても同じ丸が追いかける", t.visible(1900).size() == 1 && t.visible(1900).get(0).id == id);
        check("結果が届かなくても、6.5秒を過ぎたら消す", t.visible(8400).size() == 1 && t.visible(8401).isEmpty());
        t.clear();
        t.update(Collections.singletonList(at(0, .1f)), 0);
        t.update(Collections.singletonList(at(1, .1f)), 200);
        check("人と車を取り違えない", t.visible(200).isEmpty());
        t.clear();
        t.update(Arrays.asList(at(1, .1f), at(1, .6f)), 0);
        t.update(Arrays.asList(at(1, .62f), at(1, .12f)), 200);
        check("2台は別々の丸になる", t.visible(200).size() == 2);

        List<Detection> none = Collections.<Detection>emptyList();
        t.clear();
        t.update(Collections.singletonList(at(1, .4f)), 0);
        t.update(Collections.singletonList(at(1, .4f)), 500);
        id = t.visible(500).get(0).id;
        for (int i = 1; i < Tracker.MAX_MISSES; i++) t.update(none, 500 + i * 100);
        check("3回続けて見逃しても、ロックオンは続く", t.visible(1000).size() == 1);
        t.update(Collections.singletonList(new Detection(1, .3f, .42f, .3f, .62f, .6f)), 1100);
        check("自信のない結果でも、ロックオン済みなら続ける", t.visible(1100).get(0).id == id);
        for (int i = 1; i <= Tracker.MAX_MISSES; i++) t.update(none, 1100 + i * 100);
        check("4回続けて見つからなければ消す", t.visible(1700).isEmpty());
        t.clear();
        for (int i = 0; i < 5; i++) t.update(Collections.singletonList(new Detection(1, .3f, .4f, .3f, .6f, .6f)), i * 100);
        check("自信のない結果だけでは、新しくロックオンしない", t.visible(500).isEmpty());
        t.clear();
        t.update(Collections.singletonList(at(1, .3f)), 0);
        t.update(Collections.singletonList(at(1, .3f)), 100);
        id = t.visible(100).get(0).id;
        t.update(Collections.singletonList(at(1, .49f)), 600);
        check("枠がほとんど重ならなくても、近くて同じ大きさなら同じ車", t.visible(600).size() == 1 && t.visible(600).get(0).id == id);
        t.update(Collections.singletonList(new Detection(1, .9f, .5f, .4f, .56f, .48f)), 700);
        t.update(Collections.singletonList(new Detection(1, .9f, .5f, .4f, .56f, .48f)), 800);
        boolean other = false;
        for (Tracker.Track x : t.visible(800)) other |= x.id != id;
        check("大きさが違うものには、ロックオンを移さない", other);
        t.clear();
        t.update(Collections.singletonList(at(1, .8f)), 0);
        t.update(Collections.singletonList(at(1, .8f)), 100);
        t.update(none, 200);
        boolean stays = t.visible(200).size() == 1;
        t.update(none, 300);
        check("画面の端から出たら、早く消す", stays && t.visible(300).isEmpty());
        t.clear();
        t.update(Collections.singletonList(at(1, .1f)), 0);
        t.update(Collections.singletonList(at(1, .1f)), 100);
        id = t.visible(100).get(0).id;
        for (int i = 2; i < 5; i++) t.update(none, i * 100);
        t.update(Collections.singletonList(at(1, .7f)), 600);
        t.update(Collections.singletonList(at(1, .7f)), 700);
        boolean moved = false;
        for (Tracker.Track x : t.visible(700)) moved |= x.id == id && x.right > .5f;
        check("3回見逃した後でも、遠く離れた別の車には移らない", !moved);
        t.clear();
        for (int i = 0; i < 4; i++) t.update(Arrays.asList(at(1, .4f), new Detection(1, .6f, .41f, .31f, .61f, .61f)), i * 100);
        check("同じ車に、2つの印を付けない", t.visible(300).size() == 1);
        t.clear();
        t.update(Arrays.asList(at(1, .2f), at(1, .6f)), 0);
        t.update(Arrays.asList(at(1, .2f), at(1, .6f)), 100);
        id = t.visible(100).get(0).id;
        for (int i = 1; i <= 4; i++) t.update(Arrays.asList(at(1, .2f + .08f * i), at(1, .6f)), 100 + i * 100);
        check("少し重なっただけの2台は、別々に追う", t.visible(500).size() == 2);
        t.update(Arrays.asList(at(1, .58f), at(1, .6f)), 600);
        check("近づいた2台が重なったら、先の印だけを残す", t.visible(600).size() == 1 && t.visible(600).get(0).id == id);
        t.clear();
        t.update(Collections.singletonList(at(1, .05f)), 0, Region.LEFT);
        t.update(Collections.singletonList(at(1, .05f)), 100, Region.LEFT);
        for (int i = 0; i < 10; i++) t.update(none, 200 + i * 100, Region.RIGHT);
        check("右側だけを調べても、左側の車のロックオンは外れない", t.visible(1300).size() == 1);
        t.clear();
        for (int i = 0; i < 2; i++) t.update(Collections.singletonList(new Detection(1, .9f, .45f, .4f, .55f, .55f)), i * 100);
        for (int i = 0; i < 7; i++) t.update(none, 200 + i * 100, i % 2 == 0 ? Region.LEFT : Region.RIGHT);
        stays = t.visible(800).size() == 1;
        t.update(none, 900, Region.RIGHT);
        check("真ん中の前の車は、左右で1回ずつ見逃して、1回と数える", stays && t.visible(900).isEmpty());
        Detection rider = new Detection(Detection.PERSON, .8f, .4f, .3f, .48f, .6f);
        Detection bike = new Detection(Detection.BIKE, .8f, .39f, .3f, .5f, .64f);
        t.clear();
        t.update(Collections.singletonList(rider), 0);
        t.update(Collections.singletonList(rider), 100);
        id = t.visible(100).get(0).id;
        t.update(Collections.singletonList(bike), 200);
        boolean turned = t.visible(200).size() == 1 && t.visible(200).get(0).id == id
                && t.visible(200).get(0).kind == Detection.BIKE;
        check("人からバイクに変わっても、同じロックオンのまま緑になる", turned);
        for (int i = 0; i < 3; i++) t.update(Collections.singletonList(rider), 300 + i * 100);
        check("乗っている人だけが見えても、すぐには人に戻さない", t.visible(500).size() == 1
                && t.visible(500).get(0).id == id && t.visible(500).get(0).kind == Detection.BIKE);
        t.update(Collections.singletonList(rider), 600);
        check("人に見え続けたら、人に戻す", t.visible(600).size() == 1 && t.visible(600).get(0).kind == Detection.PERSON);
        t.clear();
        for (int i = 0; i < 3; i++) t.update(Arrays.asList(rider, new Detection(Detection.BIKE, .8f, .6f, .4f, .7f, .6f)), i * 100);
        check("離れた人と自転車は、別々に追う", t.visible(200).size() == 2);
        t.clear();
        for (int i = 0; i < 3; i++) t.update(Arrays.asList(rider, new Detection(Detection.VEHICLE, .8f, .39f, .3f, .5f, .62f)), i * 100);
        check("車と重なった人は、消さない", t.visible(200).size() == 2);
        t.clear();
        t.update(Collections.singletonList(new Detection(1, .6f, .3f, .3f, .5f, .6f)), 0);
        check("点数が0.6以上なら、1回でロックオンする", t.visible(0).size() == 1 && !t.again());
        t.clear();
        t.update(Collections.singletonList(at(1, .7f)), 0, Region.RIGHT);
        boolean first = t.again();
        t.update(none, 400, Region.RIGHT);
        check("確かめたいものがあるときだけ、同じ側をもう1回調べる", first && !t.again());
        t.clear();
        int same = 0;
        for (int i = 0; i < 10; i++) {
            t.update(Collections.singletonList(at(1, i % 2 == 0 ? .1f : .75f)), i * 400);
            if (t.again()) same++;
        }
        check("新しいものが続いても、調べ直すのは2回に1回まで", same <= 5);
        t.clear();
        t.update(Collections.singletonList(at(1, .4f)), 0);
        t.update(none, 100);
        t.update(Collections.singletonList(at(1, .4f)), 200);
        boolean kept = t.visible(200).size() == 1;
        t.clear();
        t.update(Collections.singletonList(at(1, .4f)), 0);
        t.update(none, 100);
        t.update(none, 200);
        t.update(Collections.singletonList(at(1, .4f)), 300);
        check("ロックオン前は、1回の見逃しまで待ち、2回続けて見逃したら数え直す", kept && t.visible(300).isEmpty());
        t.clear();
        t.update(Collections.singletonList(at(1, .7f)), 0, Region.RIGHT);
        t.update(Collections.singletonList(at(1, .52f)), 800, Region.RIGHT);
        check("ロックオン前に大きく動いても、同じ車として数える", t.visible(800).size() == 1);
        System.out.println(n + "項目すべて合格");
    }
}
