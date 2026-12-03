package dev.navi.dash;

import java.io.File;
import java.util.Arrays;

/** トムくんが映った動画と写真を、自動で消える録画とは別の場所に残す。このフォルダは合計1GBまで。 */
class TomShots {
    static final long MAX_BYTES = 1L << 30;
    private static final String NAME = "(drive-\\d{8}-\\d{6}-\\d{3}(-in)?\\.mp4|(tom|guard)-\\d{8}-\\d{6}\\.jpg)";

    /** 書き途中の車内の録画を移す。同じ保存先の中なので、書き込みはそのまま続く。 */
    static boolean keep(File video, File dir) {
        if (video == null || !video.isFile() || !(dir.isDirectory() || dir.mkdirs())) return false;
        boolean moved = video.renameTo(new File(dir, video.getName()));
        if (moved) trim(dir, MAX_BYTES);
        return moved;
    }

    /** 古いものから消す。このアプリが作った名前のファイル以外は消さない。 */
    static void trim(File dir, long max) {
        File[] all = dir.listFiles();
        if (all == null) return;
        Arrays.sort(all, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return stamp(a).compareTo(stamp(b)); }
        });
        long total = 0;
        for (File f : all) if (f.getName().matches(NAME)) total += f.length();
        for (File f : all) {
            if (total <= max) return;
            if (!f.getName().matches(NAME)) continue;
            long size = f.length();
            if (f.delete()) total -= size;
        }
    }

    private static String stamp(File f) {
        return f.getName().replaceFirst("^(drive|tom|guard)-", "");
    }
}
