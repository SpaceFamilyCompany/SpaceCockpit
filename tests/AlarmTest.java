package dev.navi.dash;

public class AlarmTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    public static void main(String[] args) {
        Alarm a = new Alarm();
        check("危険度の回数だけ鳴る", a.ask(Alarm.NOTICE, 0) == 1);
        check("同じ危険度は続けて鳴らない", a.ask(Alarm.NOTICE, 4999) == 0);
        check("より危険なら、すぐ鳴る", a.ask(Alarm.DANGER, 5000 - 1) == 3);
        check("低い危険度は、直後は鳴らない", a.ask(Alarm.WARNING, 6000) == 0);
        check("時間がたてば鳴る", a.ask(Alarm.WARNING, 10000) == 2);
        check("範囲の外は鳴らない", a.ask(0, 30000) == 0 && a.ask(4, 30000) == 0);
        System.out.println(n + "項目すべて合格");
    }
}
