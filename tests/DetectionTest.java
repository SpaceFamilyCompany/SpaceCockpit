package dev.navi.dash;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 引数：モデルの出力を保存したフォルダ（公開サンプルの猫と犬の画像）。 */
public class DetectionTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    static FloatBuffer read(String p) throws Exception {
        return ByteBuffer.wrap(Files.readAllBytes(Paths.get(p))).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
    }
    static Detection at(int kind, float x) { return new Detection(kind, .9f, x, .3f, x + .2f, .6f); }
    static boolean near(float a, float b) { return Math.abs(a - b) < 0.004f; }

    public static void main(String[] a) throws Exception {
        FloatBuffer boxes = read(a[0] + "/boxes.bin"), scores = read(a[0] + "/scores.bin");
        check("出力の大きさが合う", boxes.remaining() == Detection.ANCHORS * 4
                && scores.remaining() == Detection.ANCHORS * Detection.CLASSES);
        List<Detection> all = Detection.decode(boxes, scores, new int[] {16, 17});
        for (Detection d : all) System.out.printf("  %.2f x %.0f y %.0f w %.0f h %.0f%n", d.score,
                d.left * 640, d.top * 416, (d.right - d.left) * 640, (d.bottom - d.top) * 416);
        String[] want = new String(Files.readAllBytes(Paths.get(a[0] + "/want.txt"))).trim().split("\n");
        boolean same = want.length == all.size() && want.length > 0;
        for (int i = 0; same && i < want.length; i++) {
            String[] v = want[i].split(" ");
            Detection d = all.get(i);
            same = near(d.score, Float.parseFloat(v[0])) && near(d.left, Float.parseFloat(v[1]))
                    && near(d.top, Float.parseFloat(v[2])) && near(d.right, Float.parseFloat(v[3]))
                    && near(d.bottom, Float.parseFloat(v[4]));
        }
        check("Pythonの計算と同じ位置・点数（" + want.length + "個）", same);
        check("猫と犬を、人や車として出さない", Detection.decode(boxes, scores).isEmpty());

        Tracker t = new Tracker();
        t.update(Collections.singletonList(at(0, .1f)), 1000);
        check("1回だけでは出さない", t.visible(1000).isEmpty());
        t.update(Collections.singletonList(at(0, .15f)), 1200);
        List<Tracker.Track> v = t.visible(1200);
        int id = v.get(0).id;
        check("2回続いたら出す", v.size() == 1);
        float before = v.get(0).left;
        float mid = t.visible(1250).get(0).left, late = t.visible(1800).get(0).left;
        check("滑らかに寄り、行き過ぎない", before < mid && mid < late && late <= .1501f);
        t.update(Collections.singletonList(at(0, .2f)), 1900);
        check("動いても同じ丸が追いかける", t.visible(1900).size() == 1 && t.visible(1900).get(0).id == id);
        check("見失って0.9秒を過ぎたら消す", t.visible(2800).size() == 1 && t.visible(2801).isEmpty());
        t.clear();
        t.update(Collections.singletonList(at(0, .1f)), 0);
        t.update(Collections.singletonList(at(1, .1f)), 200);
        check("人と車を取り違えない", t.visible(200).isEmpty());
        t.clear();
        t.update(Arrays.asList(at(1, .1f), at(1, .6f)), 0);
        t.update(Arrays.asList(at(1, .62f), at(1, .12f)), 200);
        check("2台は別々の丸になる", t.visible(200).size() == 2);
        System.out.println(n + "項目すべて合格");
    }
}
