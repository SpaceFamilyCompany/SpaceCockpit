package dev.navi.dash;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.FloatBuffer;
import java.nio.file.Files;

public class TomTest {
    static int n;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "NG   ") + name);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    static File make(File dir, String name, long size) throws Exception {
        File f = new File(dir, name);
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { r.setLength(size); }
        return f;
    }

    public static void main(String[] args) throws Exception {
        float[] rows = {0, .9f, 0, 0, 100, 100, 15, .6f, 32, 64, 160, 192, 16, .4f, 0, 0, 50, 50};
        Detection c = Detection.cat(FloatBuffer.wrap(rows));
        check("人は無視して、猫か犬で点数の高いものを選ぶ", c != null && c.score == .6f && c.left == .1f);
        check("低い点数は使わない",
                Detection.cat(FloatBuffer.wrap(new float[] {15, .2f, 0, 0, 99, 99})) == null);

        TomFollow f = new TomFollow();
        Detection cat = new Detection(0, .8f, .6f, .4f, .9f, .7f);
        check("一瞬では残さない", !f.found(cat, 0));
        check("2秒続けば残す", !f.found(cat, 1000) && f.found(cat, 2000));
        check("間が空くと数え直す", !f.found(cat, 6000));
        for (long t = 6000; t <= 8000; t += 33) f.found(cat, t);
        float before = f.shiftX(1000), step = 0;
        for (long t = 6000; t <= 14000; t += 33) {
            f.found(cat, t);
            f.move(t);
            step = Math.max(step, Math.abs(f.shiftX(1000) - before));
            before = f.shiftX(1000);
        }
        check("1コマで大きく飛ばない", step < 60);
        float held = f.shiftX(1000);
        f.found(new Detection(0, .8f, .62f, .41f, .91f, .71f), 14033);
        for (long t = 14033; t <= 14500; t += 33) f.move(t);
        check("枠の細かい揺れは追わない", Math.abs(f.shiftX(1000) - held) < 2);
        check("拡大して追う", f.zoom() > 1.8f && f.shiftX(1000) < -500);
        check("端より外は見せない", TomFollow.shift(1f, 2f, 1000) == -1000
                && TomFollow.shift(0f, 2f, 1000) == 0);
        for (long t = 14600; t <= 24000; t += 100) f.move(t);
        check("見失うと全体に戻る", f.zoom() < 1.01f && f.cat() == null);

        File dir = Files.createTempDirectory("tom").toFile(), keep = new File(dir, "tom");
        File video = make(dir, "drive-20261203-100000-000-in.mp4", 10);
        check("録画を移す", TomShots.keep(video, keep) && !video.exists()
                && new File(keep, video.getName()).exists());
        File other = make(keep, "family.jpg", 100);
        File newer = make(keep, "tom-20261203-110000.jpg", 10);
        TomShots.trim(keep, 15);
        check("古いものから消し、ほかのファイルは残す",
                !new File(keep, video.getName()).exists() && newer.exists() && other.exists());
        for (File x : keep.listFiles()) x.delete();
        keep.delete();
        dir.delete();
        System.out.println(n + "項目すべて合格");
    }
}
