package dev.navi.dash;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 引数：Macで動かしたAIの出力を保存したフォルダ（signal*.bin・txt、objects.bin）。 */
public class AiOutputTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    static FloatBuffer read(Path p) throws Exception {
        return ByteBuffer.wrap(Files.readAllBytes(p)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
    }
    /** 320×320で書いた枠（6個ずつの後ろ4つ）を、実際の入力の大きさに直す。 */
    static FloatBuffer px(float[] v) {
        for (int i = 0; i < v.length; i++) if (i % 6 >= 2) v[i] *= Detection.INPUT / 320f;
        return FloatBuffer.wrap(v);
    }
    static boolean near(float a, float b) { return Math.abs(a - b) < 0.02f; }
    static SignalDecoder.Signal s(String name) { return new SignalDecoder.Signal(name, .9f, 0, 0, 9, 9); }

    public static void main(String[] a) throws Exception {
        int files = 0, signals = 0;
        boolean same = true;
        for (int i = 0; Files.exists(Paths.get(a[0], "signal" + i + ".bin")); i++, files++) {
            List<SignalDecoder.Signal> got = SignalDecoder.decode(read(Paths.get(a[0], "signal" + i + ".bin")));
            List<String> want = Files.readAllLines(Paths.get(a[0], "signal" + i + ".txt"));
            same &= got.size() == want.size();
            for (int k = 0; same && k < want.size(); k++, signals++) {
                String[] v = want.get(k).split(" ");
                SignalDecoder.Signal g = got.get(k);
                same = g.name.equals(v[0]) && near(g.score, Float.parseFloat(v[1]))
                        && near(g.left, Float.parseFloat(v[2])) && near(g.top, Float.parseFloat(v[3]))
                        && near(g.right, Float.parseFloat(v[4])) && near(g.bottom, Float.parseFloat(v[5]));
            }
        }
        check("信号：Macと同じ種類・点数・位置（" + files + "枚・" + signals + "個）", same && signals > 0);
        check("猫と犬を、人や車として出さない", Detection.decode(read(Paths.get(a[0], "objects.bin")), Region.ALL).isEmpty());

        float bad = Float.NaN;
        List<Detection> d = Detection.decode(px(new float[] {
            2, .5f, 32, 64, 160, 320,   0, .9f, 0, 0, 64, 160,   0, .24f, 0, 0, 99, 99,
            16, .9f, 0, 0, 99, 99,      7, bad, 0, 0, 99, 99,    5, .9f, bad, 0, 99, 99,
            3, .9f, 50, 50, 50, 90,     -1, -1, -1, -1, -1, -1}), Region.ALL);
        check("人と車だけを点数の順に出し、低い点・ほかの種類・おかしな値は使わない", d.size() == 2
                && d.get(0).kind == Detection.PERSON && d.get(1).kind == Detection.VEHICLE);
        check("位置は割合になる", near(d.get(1).left, .1f) && near(d.get(1).top, .2f)
                && near(d.get(1).right, .5f) && near(d.get(1).bottom, 1f));

        check("1台を「車」と「トラック」で見つけても、1つにする", Detection.decode(px(new float[] {
            2, .8f, 32, 64, 160, 192,   7, .6f, 36, 60, 164, 190,   2, .5f, 40, 90, 150, 185}), Region.ALL).size() == 1);
        check("人と自転車、離れた車、奥の小さい車は、別々に出す", Detection.decode(px(new float[] {
            0, .8f, 10, 10, 40, 90,   1, .7f, 10, 20, 42, 92,
            2, .8f, 100, 100, 200, 200,   2, .7f, 210, 100, 300, 200,   2, .6f, 120, 110, 150, 135}), Region.ALL).size() == 5);

        Detection q = Detection.decode(px(new float[] {0, .9f, 160, 160, 192, 240}), Region.RIGHT).get(0);
        check("右側の結果を、画面全体での位置に直す", near(q.left, .6975f) && near(q.right, .758f)
                && near(q.top, .5065f) && near(q.bottom, .67425f));
        check("境目で切れた小さい枠は捨て、反対側にも入りきらない大きい車と、画面の端のものは残す",
                Detection.decode(px(new float[] {2, .9f, 0, 100, 80, 200}), Region.RIGHT).isEmpty()
                && Detection.decode(px(new float[] {2, .9f, 0, 50, 200, 300}), Region.RIGHT).size() == 1
                && Detection.decode(px(new float[] {2, .9f, 240, 100, 320, 200}), Region.RIGHT).size() == 1);

        List<Detection> ride = Detection.decode(px(new float[] {3, .5f, 100, 150, 160, 230,   0, .8f, 108, 100, 150, 215}), Region.ALL);
        check("バイクと乗っている人を、1つのバイクにまとめる", ride.size() == 1 && ride.get(0).kind == Detection.BIKE
                && near(ride.get(0).top, 100 / 320f) && near(ride.get(0).bottom, 230 / 320f) && near(ride.get(0).score, .8f));
        List<Detection> walk = Detection.decode(px(new float[] {1, .6f, 100, 150, 160, 230,   0, .8f, 145, 100, 185, 235}), Region.ALL);
        List<Detection> stand = Detection.decode(px(new float[] {1, .6f, 100, 150, 160, 230,   0, .8f, 110, 80, 150, 240}), Region.ALL);
        check("横を歩く人と、手前に立つ人は、人のまま残す", walk.size() == 2 && stand.size() == 2);
        check("自転車とバイクは緑の仲間、車・バス・トラックは車の仲間", Detection.decode(px(new float[] {
            1, .9f, 0, 0, 30, 30,   3, .9f, 60, 0, 90, 30}), Region.ALL).get(0).kind == Detection.BIKE
            && Detection.decode(px(new float[] {7, .9f, 0, 0, 30, 30}), Region.ALL).get(0).kind == Detection.VEHICLE);

        SignalLog log = new SignalLog();
        List<SignalDecoder.Signal> none = new ArrayList<>();
        check("最初に何もなければ残さない", log.next(none, 0) == null);
        check("種類と数だけを残す", "red=2 right=1".equals(log.next(Arrays.asList(s("right"), s("red"), s("red")), 100)));
        check("同じなら残さない", log.next(Arrays.asList(s("red"), s("right"), s("red")), 9000) == null);
        check("変わったら残す", "green=1".equals(log.next(Collections.singletonList(s("green")), 9100)));
        check("2秒たつまでは、変わっても残さない", log.next(none, 11099) == null && "none".equals(log.next(none, 11100)));
        System.out.println(n + "項目すべて合格");
    }
}
