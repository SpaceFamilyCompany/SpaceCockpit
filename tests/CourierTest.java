package dev.navi.dash;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.List;

/** 運ぶ係の決まり。HUB_TEST_URL と HUB_TEST_TOKEN があれば、受け取り口（cockpit-hub）へ本当に送って確かめる。 */
public class CourierTest {
    static int fails;
    static void check(String name, boolean ok) { System.out.println((ok ? "OK " : "NG ") + name); if (!ok) fails++; }

    static File make(File dir, String name, int size) throws Exception {
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) {
            byte[] b = new byte[size];
            for (int i = 0; i < size; i++) b[i] = (byte) (i * 31);
            o.write(b);
        }
        return f;
    }

    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("courier").toFile();
        File drive = new File(dir, "drive"), box = new File(dir, "outbox"), tom = new File(dir, "tom");
        drive.mkdirs();
        tom.mkdirs();
        File s1 = make(drive, "drive-20261204-101800-000.mp4", 10);
        File s2 = make(drive, "drive-20261204-101900-000.mp4", 10);
        make(drive, "drive-20261204-101900-100-in.mp4", 10);
        long t1 = Courier.startOf(s1.getName()), t2 = Courier.startOf(s2.getName());
        check("名前から時刻", t2 - t1 == 60_000);
        check("車内の録画は場面に使わない", Courier.startOf("drive-20261204-101900-100-in.mp4") < 0);
        check("10:18:30 の場面は1本目", Courier.segmentFor(drive.listFiles(), t1 + 30_000).equals(s1));
        check("10:19:05 の場面は2本目", Courier.segmentFor(drive.listFiles(), t2 + 5_000).equals(s2));
        check("録画より前の場面はない", Courier.segmentFor(drive.listFiles(), t1 - 1) == null);
        check("2分以上あとの場面はない（録画が消えた）", Courier.segmentFor(drive.listFiles(), t2 + 200_000) == null);
        check("後ろ10秒＋5秒たつまで切らない", !Courier.ready(1000, 1000 + 14_000, false) && Courier.ready(1000, 1000 + 15_000, false));
        check("書いている途中は切らない", !Courier.ready(0, 100_000, true));
        check("場面とトムくんはテザリングでも送る", Courier.allowed(Courier.EVENT, false, false) && Courier.allowed(Courier.TOM, false, false));
        check("録画全部は Wi-Fi で止まっているときだけ", !Courier.allowed("full", false, true) && !Courier.allowed("full", true, false) && Courier.allowed("full", true, true));
        check("名前の変な文字は _", Courier.safe("a/b c.mp4").equals("a_b_c.mp4"));

        File ev = make(box.getParentFile(), "clip.mp4", 3000);
        box.mkdirs();
        File e1 = new File(box, "event-1.mp4");
        ev.renameTo(e1);
        Courier.addJob(box, e1, Courier.EVENT, "event-20261204-101830-caution.mp4", true);
        Thread.sleep(5);
        File photo = make(tom, "tom-20261204-102000.jpg", 500);
        Courier.addJob(box, photo, Courier.TOM, photo.getName(), false);
        List<Courier.Job> jobs = Courier.jobs(box);
        check("仕事は2つ、トムくんが先", jobs.size() == 2 && jobs.get(0).kind.equals(Courier.TOM));

        String url = System.getenv("HUB_TEST_URL"), token = System.getenv("HUB_TEST_TOKEN");
        if (url != null && token != null) {
            for (Courier.Job j : jobs) {
                boolean ok = Uploader.send(url, token, j.payload, j.kind, j.name);
                check("送れた: " + j.name, ok);
                if (ok) Courier.done(j);
            }
            check("送ったら仕事は消える", Courier.jobs(box).isEmpty());
            check("場面の切り抜きは消える、トムくんの元は残る", !e1.exists() && photo.exists());
            check("同じものを送り直しても大丈夫", Uploader.send(url, token, photo, Courier.TOM, photo.getName()));
            check("合言葉が違うと断られる", !Uploader.send(url, token + "x", photo, Courier.TOM, "tom-x.jpg"));
        } else {
            System.out.println("（受け取り口のテストは、HUB_TEST_URL がないので飛ばした）");
        }

        // 上限を超えたら古い場面から捨てる（トムくんは捨てない）。上の仕事は片付けてから。
        for (Courier.Job j : Courier.jobs(box)) Courier.done(j);
        for (int i = 0; i < 3; i++) {
            File c = make(box, "c" + i + ".mp4", 1000);
            Courier.addJob(box, c, Courier.EVENT, "event-" + i + ".mp4", true);
            Thread.sleep(5);
        }
        Courier.addJob(box, photo, Courier.TOM, photo.getName(), false);
        int dropped = Courier.trim(box, 1500);
        check("上限1500バイトなら古い場面を2つ捨てる（" + dropped + "）", dropped == 2);
        check("トムくんは残る", Courier.jobs(box).get(0).kind.equals(Courier.TOM));

        for (File f : box.listFiles()) f.delete();
        if (fails > 0) System.exit(1);
        System.out.println("すべて合格");
    }
}
