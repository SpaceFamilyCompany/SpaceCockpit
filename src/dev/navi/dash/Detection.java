package dev.navi.dash;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** AIが見つけた1つ。位置は、画面に出ている映像の左上を0、右下を1とした割合。 */
class Detection {
    /** BIKE は、バイクと自転車。乗っている人も含める。 */
    static final int PERSON = 0, VEHICLE = 1, BIKE = 2;
    static final int INPUT = 320;
    /** これより低いものは使わない。新しくロックオンするには、Tracker.NEW_SCORE が必要。 */
    static final float MIN_SCORE = 0.25f;
    static final float CAT_SCORE = 0.35f;
    private static final float MAX_OVERLAP = 0.5f, INSIDE = 0.8f, SIMILAR = 0.35f;
    private static final float MIN_SIZE = 0.005f;
    private static final int MAX = 20, COLUMNS = 6;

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

    /** COCOの番号：人、自転車、車、バイク、バス、トラック。使わないものは -1。 */
    private static int kind(int coco) {
        switch (coco) {
            case 0: return PERSON;
            case 1: case 3: return BIKE;
            case 2: case 5: case 7: return VEHICLE;
            default: return -1;
        }
    }

    /**
     * PicoDet の出力（番号、点数、左、上、右、下）を読む。モデルの中では、同じ種類の重なりだけが
     * 整理される。1台を「車」と「トラック」の両方で見つけることがあるので、ここでもまとめる。
     * 位置は320×320の画素なので、調べた範囲をもとに、画面全体での割合に直す。
     */
    static List<Detection> decode(FloatBuffer rows, Region region) {
        List<Detection> out = new ArrayList<>();
        for (int at = rows.position(); at + COLUMNS <= rows.limit(); at += COLUMNS) {
            int kind = kind(Math.round(rows.get(at)));
            float score = rows.get(at + 1);
            if (kind < 0 || !(score >= MIN_SCORE)) continue;
            float l = region.left + clip(rows.get(at + 2) / INPUT) * region.width();
            float t = region.top + clip(rows.get(at + 3) / INPUT) * region.height();
            float r = region.left + clip(rows.get(at + 4) / INPUT) * region.width();
            float b = region.top + clip(rows.get(at + 5) / INPUT) * region.height();
            // 計算できない値や、つぶれた枠は使わない。遠くの人は細いので、小さめまで使う。
            if (!(r - l > MIN_SIZE && b - t > MIN_SIZE) || region.cut(l, r)) continue;
            out.add(new Detection(kind, score, l, t, r, b));
        }
        Collections.sort(out, new Comparator<Detection>() {
            @Override public int compare(Detection x, Detection y) {
                return Float.compare(y.score, x.score);
            }
        });
        List<Detection> kept = new ArrayList<>();
        for (Detection d : out) {
            boolean same = false;
            for (Detection k : kept) same |= k.same(d);
            if (!same) kept.add(d);
            if (kept.size() == MAX) break;
        }
        return withRiders(kept);
    }

    /** 車内の猫。猫は犬と取り違えられることがあるので、両方を猫とみなして一番点数の高いものを返す。 */
    /** 見つけた物すべての自信（車内の向きを決めるため）。 */
    static float[] scores(FloatBuffer rows) {
        float[] out = new float[Math.max(0, (rows.limit() - rows.position()) / COLUMNS)];
        for (int i = 0, at = rows.position(); i < out.length; i++, at += COLUMNS) out[i] = rows.get(at + 1);
        return out;
    }

    static Detection cat(FloatBuffer rows) {
        Detection best = null;
        for (int at = rows.position(); at + COLUMNS <= rows.limit(); at += COLUMNS) {
            int coco = Math.round(rows.get(at));
            float score = rows.get(at + 1);
            if ((coco != 15 && coco != 16) || !(score >= CAT_SCORE)) continue;
            if (best != null && score <= best.score) continue;
            float l = clip(rows.get(at + 2) / INPUT), t = clip(rows.get(at + 3) / INPUT);
            float r = clip(rows.get(at + 4) / INPUT), b = clip(rows.get(at + 5) / INPUT);
            if (r - l > MIN_SIZE && b - t > MIN_SIZE) best = new Detection(PERSON, score, l, t, r, b);
        }
        return best;
    }

    /** バイクや自転車と、乗っている人を、1つの枠にまとめる。 */
    private static List<Detection> withRiders(List<Detection> all) {
        List<Detection> out = new ArrayList<>(all);
        for (Detection bike : all) {
            if (bike.kind != BIKE) continue;
            Detection rider = null;
            for (Detection p : out) {
                if (p.kind == PERSON && bike.riddenBy(p)
                        && (rider == null || p.score > rider.score)) rider = p;
            }
            if (rider == null) continue;
            out.remove(rider);
            out.set(out.indexOf(bike), new Detection(BIKE, Math.max(bike.score, rider.score),
                    Math.min(bike.left, rider.left), Math.min(bike.top, rider.top),
                    Math.max(bike.right, rider.right), Math.max(bike.bottom, rider.bottom)));
        }
        return out;
    }

    /**
     * その人が乗っているとみなすか。横に並んで歩く人を、バイクにまとめて隠さないように、
     * 体の大部分がバイクの幅に入り、頭がバイクより上、足がバイクの下端より上にあるときだけにする。
     */
    private boolean riddenBy(Detection p) {
        float shared = Math.min(right, p.right) - Math.max(left, p.left);
        float height = bottom - top, tall = p.bottom - p.top, middle = (p.left + p.right) / 2;
        return shared >= 0.6f * (p.right - p.left) && middle > left && middle < right
                && p.top < top && p.bottom > top + 0.15f * height && p.bottom < bottom - 0.04f * height
                && tall > 0.5f * height && tall < 2.5f * height;
    }

    /** 乗り物に乗った人は、人とバイクのどちらにも見えることがある。車とは取り違えない。 */
    static boolean mayBeSame(int a, int b) { return a == b || (a != VEHICLE && b != VEHICLE); }

    /** 同じものを2回見つけたとみなすか。大きく重なるか、一方がほとんど中に入り、大きさも近いとき。 */
    boolean same(Detection o) {
        if (kind != o.kind) return false;
        if (overlap(o) > MAX_OVERLAP) return true;
        float w = Math.min(right, o.right) - Math.max(left, o.left);
        float h = Math.min(bottom, o.bottom) - Math.max(top, o.top);
        if (w <= 0 || h <= 0) return false;
        float a = (right - left) * (bottom - top), b = (o.right - o.left) * (o.bottom - o.top);
        // 手前の車の中に、奥の小さい車が重なって見えることがあるので、小さすぎるものはまとめない。
        return w * h > INSIDE * Math.min(a, b) && Math.min(a, b) > SIMILAR * Math.max(a, b);
    }

    private static float clip(float v) { return Math.max(0, Math.min(1, v)); }
}
