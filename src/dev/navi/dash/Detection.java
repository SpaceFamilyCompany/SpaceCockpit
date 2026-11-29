package dev.navi.dash;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** AIが見つけた1つ。位置は、画面に出ている映像の左上を0、右下を1とした割合。 */
class Detection {
    static final int PERSON = 0, VEHICLE = 1;
    static final int INPUT = 320, ANCHORS = 19206, CLASSES = 90;
    static final float MIN_SCORE = 0.45f, MAX_OVERLAP = 0.5f;
    private static final int MAX = 20;
    /** COCOの番号：人、自転車、車、バイク、バス、トラック。 */
    private static final int[] USED = {0, 1, 2, 3, 5, 7};
    private static final float[] ANCHOR = anchors();

    final int kind;
    final float score, left, top, right, bottom;

    Detection(int kind, float score, float left, float top, float right, float bottom) {
        this.kind = kind;
        this.score = score;
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    float overlap(Detection o) {
        return overlap(left, top, right, bottom, o.left, o.top, o.right, o.bottom);
    }

    static float overlap(float l1, float t1, float r1, float b1,
            float l2, float t2, float r2, float b2) {
        float w = Math.min(r1, r2) - Math.max(l1, l2), h = Math.min(b1, b2) - Math.max(t1, t2);
        if (w <= 0 || h <= 0) return 0;
        float both = w * h;
        return both / ((r1 - l1) * (b1 - t1) + (r2 - l2) * (b2 - t2) - both);
    }

    /** モデルの基準の枠（中心y、中心x、高さ、幅）。大きさの3.0は、公開サンプルで確かめた値。 */
    private static float[] anchors() {
        float[] out = new float[ANCHORS * 4];
        double[] ratios = {1, 2, 0.5};
        int k = 0;
        for (int level = 3; level <= 7; level++) {
            int stride = 1 << level, n = (INPUT + stride - 1) / stride;
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
                for (int o = 0; o < 3; o++) for (double r : ratios) {
                    double base = 3.0 * stride * Math.pow(2, o / 3.0);
                    out[k++] = (y + 0.5f) * stride;
                    out[k++] = (x + 0.5f) * stride;
                    out[k++] = (float) (base / Math.sqrt(r));
                    out[k++] = (float) (base * Math.sqrt(r));
                }
            }
        }
        if (k != out.length) throw new IllegalStateException("anchors " + k);
        return out;
    }

    static List<Detection> decode(FloatBuffer boxes, FloatBuffer scores) {
        return decode(boxes, scores, USED);
    }

    static List<Detection> decode(FloatBuffer boxes, FloatBuffer scores, int[] used) {
        List<Detection> found = new ArrayList<>();
        for (int i = 0; i < ANCHORS; i++) {
            float best = MIN_SCORE;
            int cls = -1;
            for (int c : used) {
                float s = scores.get(i * CLASSES + c);
                if (s >= best) { best = s; cls = c; }
            }
            if (cls < 0) continue;
            int a = i * 4;
            float h = ANCHOR[a + 2], w = ANCHOR[a + 3];
            float cy = boxes.get(a) * h + ANCHOR[a], cx = boxes.get(a + 1) * w + ANCHOR[a + 1];
            h *= (float) Math.exp(boxes.get(a + 2));
            w *= (float) Math.exp(boxes.get(a + 3));
            float l = clip((cx - w / 2) / INPUT), t = clip((cy - h / 2) / INPUT);
            float r = clip((cx + w / 2) / INPUT), b = clip((cy + h / 2) / INPUT);
            // 計算できない値や、つぶれた枠は使わない。
            if (!(r - l > 0.01f && b - t > 0.01f)) continue;
            found.add(new Detection(cls == 0 ? PERSON : VEHICLE, best, l, t, r, b));
        }
        Collections.sort(found, new Comparator<Detection>() {
            @Override public int compare(Detection x, Detection y) {
                return Float.compare(y.score, x.score);
            }
        });
        List<Detection> out = new ArrayList<>();
        for (Detection d : found) {
            boolean same = false;
            for (Detection o : out) same |= o.kind == d.kind && o.overlap(d) > MAX_OVERLAP;
            if (!same) out.add(d);
            if (out.size() == MAX) break;
        }
        return out;
    }

    private static float clip(float v) { return Math.max(0, Math.min(1, v)); }
}
