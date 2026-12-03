package dev.navi.dash;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 録画の容量を管理する。このアプリが作った drive-*.mp4 以外は、絶対に消さない。 */
class RecordingStore {
    static final long MAX_BYTES = 4L << 30;       // 録画は合計4GBまで
    static final long MIN_FREE = 3L << 30;        // 本体の空きを3GB残す
    private static final String NAME = "drive-\\d{8}-\\d{6}-\\d{3}(-in)?\\.mp4";

    /** 今、どれかのカメラが書いているファイル。 */
    static final Set<File> WRITING = Collections.synchronizedSet(new HashSet<File>());

    private final File dir;

    RecordingStore(File dir) { this.dir = dir; }

    boolean ready() { return dir.isDirectory() || dir.mkdirs(); }

    File file(String stamp) { return new File(dir, "drive-" + stamp + ".mp4"); }

    private List<File> files() {
        List<File> list = new ArrayList<>();
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) if (f.isFile() && f.getName().matches(NAME)) list.add(f);
        // 名前に日時が入っているので、名前の順が古い順になる。
        Collections.sort(list, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        return list;
    }

    /** これから need バイト書けるように、古い録画から消す。空けられなければ false。 */
    boolean makeRoom(long need, long free, File... keep) {
        synchronized (RecordingStore.class) { return clear(need, free, keep); }
    }

    private boolean clear(long need, long free, File[] keep) {
        List<File> list = files();
        long total = 0;
        for (File f : list) total += f.length();
        for (File f : list) {
            if (total + need <= MAX_BYTES && free - need >= MIN_FREE) return true;
            if (Arrays.asList(keep).contains(f) || WRITING.contains(f)) continue;
            long size = f.length();
            if (f.delete()) {
                total -= size;
                free += size;
            }
        }
        return total + need <= MAX_BYTES && free - need >= MIN_FREE;
    }
}
