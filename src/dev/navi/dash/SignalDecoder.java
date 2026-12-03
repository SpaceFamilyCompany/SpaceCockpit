package dev.navi.dash;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 日本の信号を見分けるAI（OpenLenda、YOLOX の形）の出力を読む。
 * 見落としや間違いがあるので、確かめるためにログに残すだけにする。画面、警告、発進の合図には使わない。
 */
final class SignalDecoder {
    static final int INPUT = 416, ROWS = 3549, COLUMNS = 13;
    static final String[] NAMES = {"red", "green", "yellow", "empty", "straight", "left", "right", "other"};
    static final float MIN_SCORE = 0.4f, MAX_OVERLAP = 0.45f;

    static class Signal {
        final String name;
        final float score, left, top, right, bottom;

        Signal(String name, float score, float left, float top, float right, float bottom) {
            this.name = name;
            this.score = score;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    private SignalDecoder() { }

    /** 位置は、AIに渡した画像の画素で返す。 */
    static List<Signal> decode(FloatBuffer out) {
        List<Signal> found = new ArrayList<>();
        int row = 0;
        for (int stride = 8; stride <= 32; stride *= 2) {
            int n = INPUT / stride;
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++, row++) {
                int at = row * COLUMNS, best = 0;
                for (int c = 1; c < NAMES.length; c++) {
                    if (out.get(at + 5 + c) > out.get(at + 5 + best)) best = c;
                }
                float score = out.get(at + 4) * out.get(at + 5 + best);
                if (!(score >= MIN_SCORE)) continue;
                float cx = (out.get(at) + x) * stride, cy = (out.get(at + 1) + y) * stride;
                float w = (float) Math.exp(out.get(at + 2)) * stride;
                float h = (float) Math.exp(out.get(at + 3)) * stride;
                found.add(new Signal(NAMES[best], score, cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2));
            }
        }
        if (row != ROWS) throw new IllegalStateException("rows " + row);
        Collections.sort(found, new Comparator<Signal>() {
            @Override public int compare(Signal a, Signal b) { return Float.compare(b.score, a.score); }
        });
        List<Signal> kept = new ArrayList<>();
        for (Signal s : found) {
            boolean same = false;
            for (Signal k : kept) {
                same |= k.name.equals(s.name) && Detection.overlap(k.left, k.top, k.right, k.bottom,
                        s.left, s.top, s.right, s.bottom) >= MAX_OVERLAP;
            }
            if (!same) kept.add(s);
        }
        return kept;
    }
}
