package dev.navi.dash;

import java.util.Random;

public class PanelStateTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    public static void main(String[] a) {
        PanelState p = new PanelState();
        p.start();
        check("開いた直後は小さい", p.mode() == PanelState.Mode.SMALL);
        p.open();
        check("ボタンを押すと全部出る", p.mode() == PanelState.Mode.FULL);
        p.outside();
        check("CarPlayに触れたら小さくなる", p.mode() == PanelState.Mode.SMALL);
        p.open(); p.status("PHONE_CALL_ON");
        check("通話中は隠れる", p.mode() == PanelState.Mode.HIDDEN);
        p.open();
        check("隠れている間は開けない", p.mode() == PanelState.Mode.HIDDEN);
        p.status("PHONE_CALL_OFF");
        check("通話の後は小さく戻る", p.mode() == PanelState.Mode.SMALL);
        p.open(); p.status("MAIN_PAGE_HIDDEN"); p.status("MAIN_PAGE_SHOW");
        check("ZLinkに戻ったときも小さい", p.mode() == PanelState.Mode.SMALL);
        p.open(); p.status("DISCONNECT"); p.status("CONNECTED");
        check("つなぎ直した後も小さい", p.mode() == PanelState.Mode.SMALL);
        p.open();
        check("関係のない知らせでは変わらない", !p.status("OTHER") && p.mode() == PanelState.Mode.FULL);

        p.startOpen();
        check("アイコンを押すと左も開く", p.mode() == PanelState.Mode.FULL && !p.camera());
        p.status("MAIN_PAGE_HIDDEN");
        boolean gone = p.mode() == PanelState.Mode.HIDDEN;
        p.status("MAIN_PAGE_SHOW"); p.status("CONNECTED");
        check("CarPlayが開く間の知らせでは閉じない", gone && p.mode() == PanelState.Mode.FULL);
        p.outside(); p.status("MAIN_PAGE_SHOW");
        check("CarPlayに触れたら縮み、知らせでは開かない", p.mode() == PanelState.Mode.SMALL);
        p.startOpen(); p.status("PHONE_CALL_ON"); p.status("PHONE_CALL_OFF"); p.status("MAIN_PAGE_SHOW");
        check("通話の知らせの後は、自動で開かない", p.mode() == PanelState.Mode.SMALL);
        p.startOpen(); p.endOpening(); p.status("MAIN_PAGE_SHOW");
        check("時間が過ぎたら、知らせで縮む", p.mode() == PanelState.Mode.SMALL);

        p.start(); p.toggleCamera();
        check("左が小さいままカメラを出せる", p.camera() && p.mode() == PanelState.Mode.SMALL);
        p.open(); p.shrink();
        check("左をしまってもカメラは残る", p.camera() && p.mode() == PanelState.Mode.SMALL);
        p.outside();
        check("CarPlayに触れてもカメラは映ったまま", p.camera() && p.mode() == PanelState.Mode.SMALL);
        p.status("PHONE_CALL_ON");
        boolean hidden = !p.camera();
        p.toggleCamera(); p.status("PHONE_CALL_OFF");
        check("通話中は隠れ、終わるとカメラが戻る", hidden && p.camera());
        p.toggleCamera();
        check("「地図へ」を押すと消える", !p.camera());
        p.status("PHONE_CALL_ON"); p.status("PHONE_CALL_OFF");
        check("消した後は、通話が終わっても出ない", !p.camera());
        p.toggleCamera(); p.status("MAIN_PAGE_HIDDEN"); p.status("MAIN_PAGE_SHOW");
        boolean left = !p.camera();
        p.toggleCamera(); p.status("DISCONNECT"); p.status("CONNECTED");
        check("ZLinkを離れた後・切断した後は、自動で出ない", left && !p.camera());
        check("丸ボタンが、アイコン・ホームボタン・案内などに重ならない", ButtonSpot.clear(ButtonSpot.BALL));
        check("メニューが、案内・自車のあたり・到着時刻などに重ならない", ButtonSpot.clear(ButtonSpot.MENU));
        check("丸ボタンとメニューが重ならない", ButtonSpot.MENU[2] <= ButtonSpot.BALL[0]);
        check("重なる場所は見つけられる", !ButtonSpot.clear(new int[] {1801, 432, 1879, 510})
                && !ButtonSpot.clear(new int[] {1800, 600, 1900, 730}));

        p.startSolo(true);
        check("単体版は、左とカメラが最初から出る", p.mode() == PanelState.Mode.FULL && p.camera());
        boolean keep = !p.status("DISCONNECT") && !p.status("MAIN_PAGE_HIDDEN") && !p.status("PHONE_CALL_ON");
        p.outside(); p.shrink();
        check("単体版は、CarPlayの知らせや外のタッチで変わらない", keep && p.mode() == PanelState.Mode.FULL && p.camera());
        p.soloVisible(false);
        check("単体版の画面を離れたら、全部隠れる", p.mode() == PanelState.Mode.HIDDEN && !p.camera());
        p.soloVisible(true);
        check("単体版に戻ると、カメラも戻る", p.mode() == PanelState.Mode.FULL && p.camera());
        p.startSolo(false);
        check("開く途中で離れたら、ほかの画面の上に出さない", p.mode() == PanelState.Mode.HIDDEN);
        p.startOpen(); p.soloVisible(true);
        check("CarPlay版に切り替えると、カメラは消えて左だけ出る", !p.solo() && !p.camera()
                && p.mode() == PanelState.Mode.FULL);
        p.soloVisible(false); p.outside();
        check("CarPlay版では、今までどおり縮む", p.mode() == PanelState.Mode.SMALL);
        p.start();

        String[] all = {"PHONE_CALL_ON", "PHONE_CALL_OFF", "MAIN_PAGE_HIDDEN", "MAIN_PAGE_SHOW",
                "DISCONNECT", "CONNECTED", "OTHER"};
        Random r = new Random(1);
        boolean ok = true;
        for (int i = 0; i < 100000; i++) {
            PanelState.Mode before = p.mode();
            boolean cameraBefore = p.camera();
            int k = r.nextInt(all.length + 4);
            boolean opened = k == all.length;
            if (opened) p.open();
            else if (k == all.length + 1) p.outside();
            else if (k == all.length + 2) p.start();
            else if (k == all.length + 3) p.toggleCamera();
            else p.status(all[k]);
            if (p.mode() == PanelState.Mode.FULL && before != PanelState.Mode.FULL && !opened) ok = false;
            if (p.camera() && !cameraBefore && k != all.length + 3
                    && !(k < all.length && all[k].equals("PHONE_CALL_OFF"))) ok = false;
        }
        check("10万回の順不同でも、押さずに広がらず、カメラは押したときか通話の後だけ出る", ok);
        System.out.println(n + "項目すべて合格");
    }
}
