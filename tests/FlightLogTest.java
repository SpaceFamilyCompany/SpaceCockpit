package dev.navi.dash;

import java.io.File;
import java.nio.file.Files;

public class FlightLogTest {
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("flightlog").toFile();
        File now = new File(dir, "log.txt"), old = new File(dir, "log-old.txt");
        try {
            FlightLog log = new FlightLog(dir, 1000);
            check("書ける", log.write("最初") && new String(Files.readAllBytes(now.toPath()), "UTF-8").equals("最初\n"));
            boolean small = true;
            for (int i = 0; i < 500; i++) {
                log.write("line " + i);
                small &= now.length() <= 1000 && old.length() <= 1000;
            }
            check("どちらのファイルも上限を超えない", small && old.exists());
            check("最後の行が残る", new String(Files.readAllBytes(now.toPath()), "UTF-8").endsWith("line 499\n"));
            check("ファイルは2つだけ", dir.list().length == 2);
            check("書けなくても例外を出さない", !new FlightLog(new File(dir, "none"), 1000).write("x"));
        } finally {
            now.delete();
            old.delete();
            dir.delete();
        }
        System.out.println(n + "項目すべて合格");
    }
}
