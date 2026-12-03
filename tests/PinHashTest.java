package dev.navi.dash;

public class PinHashTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    public static void main(String[] a) {
        check("数字4〜8桁だけ使える", PinHash.isValid("1234") && PinHash.isValid("12345678")
                && !PinHash.isValid("123") && !PinHash.isValid("123456789") && !PinHash.isValid("12a4") && !PinHash.isValid(null));
        String h = PinHash.create("2468");
        check("PINそのものは保存しない", !h.contains("2468") && h.contains(":"));
        check("同じPINなら合う", PinHash.matches("2468", h));
        check("違うPINなら合わない", !PinHash.matches("2469", h));
        check("同じPINでも、毎回ちがう値になる", !h.equals(PinHash.create("2468")));
        check("壊れた保存値では合わない", !PinHash.matches("2468", "zz") && !PinHash.matches("2468", "abc:def") && !PinHash.matches("2468", null));
        check("4回までは待たない", PinHash.waitAfter(4) == 0);
        check("5回で30秒、6回で60秒", PinHash.waitAfter(5) == 30_000 && PinHash.waitAfter(6) == 60_000);
        check("最長は15分", PinHash.waitAfter(40) == PinHash.MAX_WAIT_MS);
        if (fails > 0) System.exit(1);
    }
}
