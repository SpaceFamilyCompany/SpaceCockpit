package dev.navi.dash;

public class UprightTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    static Upright run(float... m) { Upright u = new Upright(); for (float x : m) u.add(x); return u; }
    public static void main(String[] a) {
        check("逆さがはっきりなら回す", run(-.3f, -.2f, -.4f, -.1f, -.3f, -.05f).shouldFlip());
        check("正しい向きなら回さない", !run(.3f, .2f, .4f, .1f, .3f, .05f).shouldFlip() && run(.3f, .2f, .4f, .1f, .3f, .05f).sure());
        check("1回でも逆なら決めない", !run(-.3f, -.2f, -.4f, -.1f, -.3f, .05f).sure());
        check("割れたら決めない", !run(-.3f, .3f, -.3f, .3f, -.3f, .3f).sure());
        check("差が小さいと決めない（暗いとき）", !run(-.05f, -.05f, -.05f, -.05f, -.05f, -.05f).sure());
        check("コマが足りないうちは決めない", !run(-.5f, -.5f, -.5f).done() && !run(-.5f, -.5f, -.5f).shouldFlip());
        Upright s = run(-.5f, -.5f); s.stop();
        check("手で変えたら、もう回さない", s.done() && !s.shouldFlip());
        check("上位5つだけ、0.2以上を足す", Math.abs(Upright.confidence(new float[] {.9f, .1f, .5f, .3f, .3f, .25f, .2f, .19f}) - 2.25f) < 1e-5);
        check("何もなければ0", Upright.confidence(new float[] {.1f, Float.NaN}) == 0);
        System.out.println(n + "項目すべて合格");
    }
}
