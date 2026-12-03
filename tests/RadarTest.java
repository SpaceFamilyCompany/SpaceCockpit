package dev.navi.dash;

public class RadarTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    static boolean near(float a, float b, float tol) { return Math.abs(a - b) < tol; }
    public static void main(String[] a) {
        // 録画の破線：手前の端（高さ398/540）が8m、奥の端（358/540）が16m。
        check("破線の手前の端は約8m", near(Radar.meters(398 / 540f), 8, 0.3f));
        check("破線の奥の端は約16m", near(Radar.meters(358 / 540f), 16, 0.6f));
        check("下にあるほど近い", Radar.meters(0.9f) < Radar.meters(0.7f));
        check("地平線より上は、とても遠い", Radar.meters(0.5f) > Radar.MAX_M);
        check("自分の車線の真ん中は0", near(Radar.lane(Radar.CENTER_X, 0.7f), 0, 0.001f));
        // 録画：8mの所で、左の線は 350/960、右の線は 555/960。
        check("左の線は、半車線だけ左", near(Radar.lane(350 / 960f, 398 / 540f), -0.5f, 0.08f));
        check("右の線は、半車線だけ右", near(Radar.lane(555 / 960f, 398 / 540f), 0.5f, 0.08f));
        check("戻すと同じ場所", near(Radar.xAt(0.5f, 10), 0.47f + 0.5f * (1.185f / 10) / 0.69f, 0.001f)
                && near(Radar.meters(Radar.rowAt(10)), 10, 0.01f));
        check("自分の車線の10mは赤", Radar.zone(0, 10) == Radar.DANGER);
        check("自分の車線の20mは黄", Radar.zone(0.2f, 20) == Radar.CAUTION);
        check("となりの車線のすぐ横は黄", Radar.zone(1, 5) == Radar.CAUTION);
        check("となりの車線の15m先は何もなし（追い越されるたびに鳴らない）", Radar.zone(1, 15) == Radar.CLEAR);
        check("遠くは何もなし", Radar.zone(0, 40) == Radar.CLEAR);
        check("LockOnは、回りながら合い、合ったら止まる", LockOn.spin(0) == 45 && LockOn.spin(LockOn.MS) == 0 && LockOn.spin(LockOn.MS * 3) == 0);
        // 画面は、映像の下8%と横を切って出している（1156×696 の画面に、16:9 の映像を高さ 696/0.92 で）。
        float vw = 1156, vh = 696, fh = vh / 0.92f, fw = fh * 16 / 9;
        Radar.view(vw, vh, fw, fh);
        float frameBottom30 = Radar.HORIZON + Radar.SCALE_M / 30;
        float viewBottom30 = frameBottom30 * fh / vh;
        check("画面の割合で渡しても、録画で30mのものは30m", Math.abs(Radar.meters(viewBottom30) - 30) < 0.1f);
        check("道に重ねる高さは、画面の割合で返す", Math.abs(Radar.rowAt(30) - viewBottom30) < 1e-4);
        float viewCenter = (Radar.CENTER_X * fw - (fw - vw) / 2) / vw;
        check("画面の真ん中寄りの自分の車線は、車線0", Math.abs(Radar.lane(viewCenter, viewBottom30)) < 1e-3);
        check("道に重ねる横の位置も、画面の割合", Math.abs(Radar.xAt(0, 30) - viewCenter) < 1e-4);
        // 全画面：映像の上 top 画素が隠れて、下がそろう。
        float tw = 1920, th = 720, tfw = 1920, tfh = 1080, top = tfh * 0.92f - th;
        Radar.view(tw, th, tfw, tfh, top);
        float vb = (frameBottom30 * tfh - top) / th;
        check("上が隠れていても、録画で30mのものは30m", Math.abs(Radar.meters(vb) - 30) < 0.1f);
        check("上が隠れていても、道に重ねる高さが合う", Math.abs(Radar.rowAt(30) - vb) < 1e-4);
        check("画面の下の端は、録画の下の文字の上の線", Math.abs(Radar.frameY(1) - 0.92f) < 1e-4);
        Radar.resetView();
        System.out.println(n + "項目すべて合格");
    }
}
