package dev.navi.dash;

import java.io.File;
import java.nio.file.Files;

/** 更新の知らせの読み方。HUB_TEST_URL・HUB_TEST_TOKEN・HUB_TEST_APK があれば、受け取り口から本当に落として確かめる。 */
public class UpdateInfoTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    public static void main(String[] a) throws Exception {
        String sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        UpdateInfo u = UpdateInfo.parse("versionCode=116\nversionName=2.13.0\nsha256=" + sha + "\nsize=1000\nnotes=地図を直した\n");
        check("読める", u != null && u.versionCode == 116 && u.versionName.equals("2.13.0") && u.notes.equals("地図を直した"));
        check("115 より新しい", u.newerThan(115) && !u.newerThan(116));
        check("sha256 がおかしければ読まない", UpdateInfo.parse("versionCode=1\nversionName=1\nsha256=xyz\nsize=1\n") == null);
        check("大きすぎれば読まない", UpdateInfo.parse("versionCode=1\nversionName=1\nsha256=" + sha + "\nsize=999999999999\n") == null);
        check("版の名前に変な文字があれば読まない", UpdateInfo.parse("versionCode=1\nversionName=a b;rm\nsha256=" + sha + "\nsize=1\n") == null);
        check("番号が数でなければ読まない", UpdateInfo.parse("versionCode=x\nversionName=1\nsha256=" + sha + "\nsize=1\n") == null);

        String url = System.getenv("HUB_TEST_URL"), token = System.getenv("HUB_TEST_TOKEN"), apk = System.getenv("HUB_TEST_APK");
        if (url != null && token != null && apk != null) {
            UpdateInfo got = UpdateInfo.fetch(url, token);
            check("受け取り口の更新を読める", got != null && got.size == new File(apk).length());
            File out = Files.createTempFile("app", ".apk").toFile();
            check("落として SHA-256 が合う", got.download(url, token, out) && out.length() == got.size);
            out.delete();
            boolean refused;
            try { refused = UpdateInfo.fetch(url, token + "x") == null; } catch (java.io.IOException e) { refused = true; }
            check("合言葉が違うと読めない", refused);
        } else {
            System.out.println("（受け取り口のテストは飛ばした）");
        }
        if (fails > 0) System.exit(1);
        System.out.println("すべて合格");
    }
}
