package dev.navi.dash;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * ZLink がほかのアプリにも出している放送に、どんな項目があるかを調べる。
 * 記録するのは項目の名前・種類・回数と、英大文字の状態名だけ。
 * 行き先や道路名などの中身は、読み出しても保存・表示・送信しない。道案内にも使わない。
 * 放送は誰でも送れるので、数と長さを制限し、信用する処理には使わない。
 */
class ZlinkProbe extends BroadcastReceiver {
    static final String ACTION = "com.zjinnova.zlink";
    private static final int MAX = 60;

    private final SharedPreferences prefs;
    interface StatusListener { void onStatus(String status); }

    private final StatusListener listener;
    private final Runnable changed;
    private final Set<String> seen;
    private int count;

    ZlinkProbe(SharedPreferences prefs, StatusListener listener, Runnable changed) {
        this.listener = listener;
        this.prefs = prefs;
        this.changed = changed;
        seen = new TreeSet<>(prefs.getStringSet("probe", new HashSet<String>()));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION.equals(intent.getAction())) return;
        count++;
        boolean added = false;
        try {
            Bundle extras = intent.getExtras();
            if (extras != null) {
                // 偽の放送が来ても、画面を隠すか戻すかだけにしか使わない。
                String status = extras.getString("status");
                if (listener != null && status != null && status.matches("[A-Z][A-Z_]{2,39}")) {
                    listener.onStatus(status);
                }
                for (String key : extras.keySet()) {
                    if (key == null || !key.matches("[A-Za-z0-9_.]{1,40}")) continue;
                    Object value = extras.get(key);
                    String item = key + ":" + (value == null ? "null"
                            : value.getClass().getSimpleName());
                    // 「状態」を表す項目だけは、決まった形の名前を残す。
                    if (key.matches("(?i)status|command|cmd") && value instanceof String
                            && ((String) value).matches("[A-Z][A-Z_]{2,39}")) {
                        item += "=" + value;
                    }
                    if (seen.size() < MAX && seen.add(item)) {
                        added = true;
                        Log.i("dashprobe", "new " + item);
                    }
                }
            }
        } catch (RuntimeException e) {
            // 読めない形式の放送は無視する。
        }
        if (added) prefs.edit().putStringSet("probe", new HashSet<>(seen)).apply();
        if (changed != null) changed.run();
    }

    String summary() {
        StringBuilder s = new StringBuilder("ZLink 受信テスト: 今回 " + count + " 回");
        for (String item : seen) s.append("\n").append(item);
        return s.toString();
    }
}
