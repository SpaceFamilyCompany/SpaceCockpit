package dev.navi.dash;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 長くて入力しにくい秘密の文字を、パソコンから受け取る。渡すためのファイルは、読めなくても必ず消す。 */
final class HandOff {
    private HandOff() { }

    /** 受け取った文字。ファイルがないときと、形が違うときは null。画面のスレッドでは呼ばない。 */
    static String take(Context context, String name, String allowed) {
        File dir = context.getExternalFilesDir("config");
        File file = dir == null ? null : new File(dir, name);
        if (file == null || !file.isFile()) return null;
        String text = "";
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line = in.readLine();
            if (line != null) text = line.trim();
        } catch (IOException e) {
            // 読めなかったときも、下で消す。
        }
        boolean deleted = file.delete();
        boolean ok = text.matches(allowed);
        Health.event("IMPORT " + name + " ok=" + ok + " deleted=" + deleted);
        return ok ? text : null;
    }
}
