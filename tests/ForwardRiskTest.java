package dev.navi.dash;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Random;

public class ForwardRiskTest {
    static int n;
    static void check(String name, boolean ok, Object detail) {
        System.out.println((ok ? "PASS " : "NG   ") + name + "  " + detail);
        if (!ok) throw new AssertionError(name);
        n++;
    }
    interface Gap { double at(double t); }

    /** 高さ1.5mの車を見たときの大きさで、1秒に10回判定する。{注意, 危険} が出た時刻を返す。 */
    static double[] run(Gap gap, double seconds, double noise, double miss, long seed) {
        ForwardRisk r = new ForwardRisk();
        Random rnd = new Random(seed);
        double caution = -1, danger = -1;
        for (int i = 0; i <= seconds * 10; i++) {
            double t = i / 10.0, m = gap.at(t);
            if (m <= 2) break;
            float h = (float) Math.min(1, 1.5 / m * 1.2 * (1 + rnd.nextGaussian() * noise));
            ForwardRisk.Level l = r.push(rnd.nextDouble() < miss ? 0 : h, 0.9f, i * 100L);
            if (l == ForwardRisk.Level.CAUTION && caution < 0) caution = t;
            if (l == ForwardRisk.Level.DANGER && danger < 0) danger = t;
        }
        return new double[] {caution, danger};
    }
    static int falseAlarms(Gap gap, double seconds, double noise) {
        int count = 0;
        for (int s = 0; s < 200; s++) if (run(gap, seconds, noise, 0.05, s)[1] >= 0) count++;
        return count;
    }

    public static void main(String[] a) throws Exception {
        double[] r = run(t -> 30 - 8 * t, 4, 0, 0, 1);
        double left = (30 - 8 * r[1]) / 8;
        check("30mから秒速8mで接近: 注意→危険の順", r[0] >= 0 && r[1] > r[0] && left > 1, "危険は衝突の" + String.format("%.1f", left) + "秒前");
        r = run(t -> 20, 60, 0, 0, 1);
        check("同じ車間: 出ない", r[0] < 0 && r[1] < 0, "");
        r = run(t -> 10 + 3 * t, 8, 0, 0, 1);
        check("離れていく車: 出ない", r[0] < 0 && r[1] < 0, "");
        r = run(t -> 20 - 1 * t, 12, 0, 0, 1);
        check("ゆっくり近づく: 危険は出ない", r[1] < 0, "");
        r = run(t -> t < 2 ? 25 : 12, 10, 0, 0, 1);
        check("急な割り込みで大きさが飛ぶ: 危険は出ない", r[1] < 0, "※割り込み自体は見つけられない");
        int f = falseAlarms(t -> 20, 60, 0.02);
        check("同じ車間・大きさのぶれ2%・60秒×200回", f <= 2, "危険の誤報 " + f + "回");
        int f5 = falseAlarms(t -> 20, 60, 0.05);
        System.out.println("INFO ぶれ5%では、危険の誤報 " + f5 + "/200回（60秒ずつ）");
        int late = 0, missed = 0;
        for (int s = 0; s < 200; s++) {
            double d = run(t -> 30 - 8 * t, 4, 0.02, 0.05, s)[1];
            if (d < 0) missed++; else if ((30 - 8 * d) / 8 < 1) late++;
        }
        check("接近・ぶれ2%・見失い5%を200回", missed + late <= 10, "見逃し " + missed + " / 1秒未満 " + late);

        ForwardRisk x = new ForwardRisk();
        boolean none = true;
        for (int i = 0; i < 30; i++) none &= x.push(0.1f + i * 0.02f, 0.3f, i * 100L) == ForwardRisk.Level.NONE;
        check("自信の低い検出は使わない", none, "");
        x.reset(); none = true;
        for (int i = 0; i < 10; i++) none &= x.push(0.2f + i * 0.04f, 0.9f, i * 500L) == ForwardRisk.Level.NONE;
        check("判定が遅すぎるときは判断しない", none, "");
        none = x.push(Float.NaN, 0.9f, 9000) == ForwardRisk.Level.NONE && x.push(2f, 0.9f, 9100) == ForwardRisk.Level.NONE
                && x.push(0.2f, Float.NaN, 9200) == ForwardRisk.Level.NONE;
        check("おかしな値は使わない", none, "");

        // 録画の容量管理（中身のない、見かけの大きさだけのファイルで確かめる）
        File dir = Files.createTempDirectory("rec").toFile();
        RecordingStore store = new RecordingStore(dir);
        long g = 1L << 30;
        String[] names = {"20260101-000000-000", "20260101-000100-000", "20260101-000200-000", "20260101-000300-000"};
        for (String s : names) try (RandomAccessFile o = new RandomAccessFile(store.file(s), "rw")) { o.setLength(g); }
        File other = new File(dir, "family.mp4"), odd = new File(dir, "drive-memo.mp4");
        other.createNewFile(); odd.createNewFile();
        check("上限を超える分だけ、古い順に消す", store.makeRoom(g / 2, 20 * g) && !store.file(names[0]).exists() && store.file(names[1]).exists(), "");
        check("録画中のファイルは消さない", store.makeRoom(2 * g, 20 * g, store.file(names[1])) && store.file(names[1]).exists() && !store.file(names[2]).exists(), "");
        check("空きを作れないときは録画しない", !store.makeRoom(g, g, store.file(names[1])) && store.file(names[1]).exists(), "");
        check("ほかのファイルは消さない", other.exists() && odd.exists(), "");
        // SDカードのように上限を大きくすると、上の4本（4GB）が収まるので消さない。
        for (String s : names) try (RandomAccessFile o = new RandomAccessFile(store.file(s), "rw")) { o.setLength(g); }
        RecordingStore big = new RecordingStore(dir, RecordingStore.SD_MAX_BYTES);
        check("上限が40GBなら、4GBの録画は消さない", big.makeRoom(g, 70 * g) && store.file(names[0]).exists(), "");
        for (File file : dir.listFiles()) file.delete();
        dir.delete();
        System.out.println(n + "項目すべて合格");
    }
}
