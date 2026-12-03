package dev.navi.dash;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 端末の中だけに残すログ。2つのファイルを交互に使い、決めた大きさより増やさない。 */
class FlightLog {
    private final File now, old;
    private final long max;

    FlightLog(File dir, long max) {
        now = new File(dir, "log.txt");
        old = new File(dir, "log-old.txt");
        this.max = max;
    }

    /** 急に電源が切れても残るように、1回ごとに保存を終える。書けなくてもアプリは止めない。 */
    synchronized boolean write(String text) {
        byte[] data = (text + "\n").getBytes(StandardCharsets.UTF_8);
        if (now.length() > 0 && now.length() + data.length > max) {
            old.delete();
            // 名前を変えられないときも、増え続けないように消す。
            if (!now.renameTo(old) && !now.delete()) return false;
        }
        try (FileOutputStream out = new FileOutputStream(now, true)) {
            out.write(data);
            out.getFD().sync();
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
