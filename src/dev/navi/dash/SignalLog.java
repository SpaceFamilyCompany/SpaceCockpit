package dev.navi.dash;

import java.util.List;

/** 見つけた信号の種類と数だけを、変わったときに残す。位置・場所・映像は残さない。 */
class SignalLog {
    static final long MIN_MS = 2000;
    private String last = "none";
    private long at;
    private boolean wrote;

    /** 残す文。残さなくてよければ null。 */
    String next(List<SignalDecoder.Signal> signals, long now) {
        StringBuilder text = new StringBuilder();
        for (String name : SignalDecoder.NAMES) {
            int n = 0;
            for (SignalDecoder.Signal s : signals) if (s.name.equals(name)) n++;
            if (n > 0) text.append(text.length() == 0 ? "" : " ").append(name).append('=').append(n);
        }
        String line = text.length() == 0 ? "none" : text.toString();
        // ちらつきでログが増えすぎないように、間をあける。
        if (line.equals(last) || (wrote && now - at < MIN_MS)) return null;
        last = line;
        at = now;
        wrote = true;
        return line;
    }
}
