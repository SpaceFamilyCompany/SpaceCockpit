package dev.navi.dash;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 運転の録画を Mac mini（解析のサーバー）へ運ぶ係の、決まりの部分（所長の希望、2026-12-04）。
 * - 走っている間は「何かあった場面」（知らせが出たところ）の前後だけを送る。録画全部は送らない（通信量のため）。
 * - トムくんを見つけた写真と動画は、見つけたらすぐ送る（Mac mini の「トムくんスタジオ」で使う）。
 * - 送るものは、出口のフォルダ（outbox）に「仕事」のファイル（*.job）として並べる。送れたら仕事を消す。
 * Android の部品を使わないので、Mac でテストできる。
 */
final class Courier {
    /** 場面の、知らせの前と後ろの秒数。 */
    static final int BEFORE_S = 10, AFTER_S = 10;
    /** 出口にためる上限。超えたら古い場面から捨てる（トムくんは捨てない）。 */
    static final long OUTBOX_MAX = 2L << 30;
    static final String EVENT = "event", TOM = "tom";

    private Courier() { }

    /** 録画の名前（drive-20261204-101852-222.mp4）から、撮り始めの時刻（ミリ秒）。前のカメラだけ。読めなければ -1。 */
    static long startOf(String name) {
        if (!name.matches("drive-\\d{8}-\\d{6}-\\d{3}\\.mp4")) return -1;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US);
            return f.parse(name.substring(6, 25)).getTime();
        } catch (ParseException e) {
            return -1;
        }
    }

    /** その時刻を含む、前のカメラの録画。撮り始めがその時刻以前で、いちばん新しいもの。なければ null。 */
    static File segmentFor(File[] files, long wallMs) {
        File best = null;
        long bestStart = -1;
        if (files == null) return null;
        for (File f : files) {
            long s = startOf(f.getName());
            if (s < 0 || s > wallMs) continue;
            if (s > bestStart) {
                bestStart = s;
                best = f;
            }
        }
        // 1本はおよそ1分。2分より前に始まった録画なら、その時刻は入っていない。
        return best != null && wallMs - bestStart <= 120_000 ? best : null;
    }

    /** 場面を切り出してよいか：後ろの秒数が過ぎて、録画が書き終わっている。 */
    static boolean ready(long eventMs, long nowMs, boolean stillWriting) {
        return nowMs - eventMs >= AFTER_S * 1000L + 5000 && !stillWriting;
    }

    /** 送ってよいか。場面とトムくんは、テザリングでも送る。録画全部（full）は、Wi-Fi で、止まっているときだけ。 */
    static boolean allowed(String kind, boolean wifi, boolean parked) {
        if (EVENT.equals(kind) || TOM.equals(kind)) return true;
        return wifi && parked;
    }

    /** 仕事のファイルの中身：1行目に送るファイル、2行目に種類、3行目に送り先での名前、4行目に送ったら消すか。 */
    static File addJob(File outbox, File payload, String kind, String name, boolean deleteAfter) throws IOException {
        if (!(outbox.isDirectory() || outbox.mkdirs())) throw new IOException("no outbox");
        String text = payload.getAbsolutePath() + "\n" + kind + "\n" + name + "\n" + (deleteAfter ? "delete" : "keep") + "\n";
        File job = new File(outbox, System.currentTimeMillis() + "-" + safe(name) + ".job");
        try (FileOutputStream o = new FileOutputStream(job)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return job;
    }

    static final class Job {
        final File job, payload;
        final String kind, name;
        final boolean deleteAfter;
        Job(File job, File payload, String kind, String name, boolean deleteAfter) {
            this.job = job;
            this.payload = payload;
            this.kind = kind;
            this.name = name;
            this.deleteAfter = deleteAfter;
        }
    }

    /** 出口の仕事を、トムくんを先に、そのあと古い順に。形の違う仕事は消す。 */
    static List<Job> jobs(File outbox) {
        List<Job> list = new ArrayList<>();
        File[] all = outbox.listFiles();
        if (all == null) return list;
        for (File f : all) {
            if (!f.getName().endsWith(".job")) continue;
            try {
                String[] l = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n");
                if (l.length < 4) throw new IOException("short");
                list.add(new Job(f, new File(l[0]), l[1], l[2], "delete".equals(l[3])));
            } catch (IOException e) {
                f.delete();
            }
        }
        list.sort(new Comparator<Job>() {
            @Override public int compare(Job a, Job b) {
                boolean ta = TOM.equals(a.kind), tb = TOM.equals(b.kind);
                if (ta != tb) return ta ? -1 : 1;
                return a.job.getName().compareTo(b.job.getName());
            }
        });
        return list;
    }

    /** 送れたら：仕事を消し、切り出した場面のファイルも消す。トムくんの元のファイルは残す。 */
    static void done(Job j) {
        j.job.delete();
        if (j.deleteAfter) j.payload.delete();
    }

    /** 出口が上限を超えたら、古い場面から捨てる。捨てた数。 */
    static int trim(File outbox, long max) {
        List<Job> list = jobs(outbox);
        long total = 0;
        for (Job j : list) if (j.deleteAfter) total += j.payload.length();
        int dropped = 0;
        List<Job> events = new ArrayList<>();
        for (Job j : list) if (EVENT.equals(j.kind) && j.deleteAfter) events.add(j);
        for (Job j : events) {
            if (total <= max) break;
            total -= j.payload.length();
            done(j);
            dropped++;
        }
        return dropped;
    }

    /** 送り先での名前に使えない文字を、_ に替える。 */
    static String safe(String name) {
        String s = name.replaceAll("[^A-Za-z0-9._-]", "_");
        return s.length() > 100 ? s.substring(0, 100) : s;
    }

    /** 場面の名前：event-20261204-101900-front.mp4 のように、時刻と知らせの種類から。 */
    static String eventName(long wallMs, String key) {
        return "event-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date(wallMs))
                + "-" + safe(key) + ".mp4";
    }

    static List<String> kinds() { return Arrays.asList(EVENT, TOM); }
}
