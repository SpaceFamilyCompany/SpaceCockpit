package dev.navi.dash;

import java.util.ArrayList;
import java.util.List;

public class NotifierTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    static class Fake implements Notifier.Out {
        final List<String> log = new ArrayList<>();
        boolean speaking, call;
        public void beep(int c) { log.add("beep" + c); }
        public void say(String t) { log.add("say:" + t); speaking = true; }
        public void hush() { log.add("hush"); speaking = false; }
        public boolean speaking() { return speaking; }
        public boolean inCall() { return call; }
        public void show(String t, int k) { log.add("show:" + t); }
    }
    public static void main(String[] a) {
        Fake f = new Fake();
        Notifier nt = new Notifier(f);
        check("危険はピピピ", nt.post(Notifier.DANGER, "front", "前に注意", 0) && f.log.contains("beep3"));
        check("同じ危険は5秒の間くり返さない", !nt.post(Notifier.DANGER, "front", "前に注意", 2000));
        check("5秒たてば、また出す", nt.post(Notifier.DANGER, "front", "前に注意", 6000));
        f.log.clear();
        check("近くの場所は、声だけ", nt.post(Notifier.PLACE, "p1", "まもなく、右に駐車場", 20000)
                && f.log.contains("say:まもなく、右に駐車場") && !f.log.contains("beep1"));
        check("同じ場所は10分くり返さない", !nt.post(Notifier.PLACE, "p1", "まもなく、右に駐車場", 20000 + 5 * 60000));
        f.log.clear();
        check("声の途中の危険は、声を止めて音を先に", nt.post(Notifier.DANGER, "front2", "前に注意", 30000)
                && f.log.indexOf("hush") >= 0 && f.log.indexOf("hush") < f.log.indexOf("beep3"));
        f.speaking = true;
        check("声の途中に、別の声は重ねない", !nt.post(Notifier.PLACE, "p2", "近くに温泉", 40000));
        f.speaking = false;
        f.log.clear();
        check("標識は、ピのあとに声", nt.post(Notifier.SIGN, "s1", "この先、踏切", 50000)
                && f.log.indexOf("beep1") < f.log.indexOf("say:この先、踏切"));
        f.call = true;
        f.log.clear();
        check("通話中は、声を出さない", !nt.post(Notifier.PLACE, "p3", "近くに温泉", 60000) && f.log.isEmpty());
        check("通話中は、注意も鳴らさない", !nt.post(Notifier.CAUTION, "lane", "車線", 61000));
        check("通話中でも、危険は鳴らす", nt.post(Notifier.DANGER, "front3", "前に注意", 70000) && f.log.contains("beep3"));
        f.call = false;
        Notifier quiet = new Notifier(new Fake());
        quiet.voiceOn = false;
        Fake g = new Fake();
        Notifier q2 = new Notifier(g);
        q2.voiceOn = false;
        check("声を切っても、画面の文字は出る", q2.post(Notifier.PLACE, "p4", "近くに温泉", 0) && g.log.contains("show:近くに温泉") && !g.log.contains("say:近くに温泉"));
        System.out.println(n + "項目すべて合格");
    }
}
