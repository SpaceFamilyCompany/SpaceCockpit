package dev.navi.dash;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 前の車や人に、急に近づいているかを見る（補助。見逃しと間違いがある）。
 * 距離そのものではなく、近づく速さから「ぶつかるまでの時間」を出す。止まった車の後ろで止まっているときは鳴らない。
 * 距離は Radar の目安なので、時間も目安にすぎない。
 */
final class Approach {
    /** 自分の車線の、この距離（m）までだけを見る。 */
    static final float MAX_M = 25;
    /** 近づく速さが、これ（m/秒）より遅いときは見ない（距離の揺れで鳴らないように）。 */
    static final float MIN_CLOSING = 2.5f;
    /**
     * 2.15 の直し（東京の渋滞の録画から、2026-12-04）：
     * ・ノロノロ（近づく速さが毎秒3.5m＝時速12.6km 未満）では知らせない。渋滞で前の車に寄るたびに鳴っていた。
     * ・自分の車線の真ん中寄り（0.4車線以内）だけを見る。となりの車線の大きいトラックで鳴っていた。
     */
    static final float JAM_CLOSING = 3.5f, AHEAD_HALF = 0.4f;
    /** 続けて何回、近づいていると見えたら知らせるか（1回だけの距離のぶれで鳴らさない）。 */
    static final int HOLD = 2;
    private final float minClosing, aheadHalf;
    private final int hold;

    Approach() { this(JAM_CLOSING, AHEAD_HALF, HOLD); }

    /** 比べるため（録画で前の決まりと今の決まりを比べる）。 */
    Approach(float minClosing, float aheadHalf, int hold) {
        this.minClosing = minClosing;
        this.aheadHalf = aheadHalf;
        this.hold = hold;
    }
    /** ぶつかるまでの時間（秒）。これより短ければ危険（ピピピ）、注意（ピピ）。 */
    static final float DANGER_S = 1.6f, CAUTION_S = 2.8f;
    /** 近づく速さは、この時間（ミリ秒）より前の距離と比べて出す。 */
    static final long SPAN_MS = 1000;
    private static final long FORGET_MS = 1500;

    private static final class Memo {
        float meters = Float.NaN, lane;
        int hits;
        final float[] histM = new float[16];
        final long[] histT = new long[16];
        int n;
        long seen;
    }
    private final Map<Integer, Memo> memos = new HashMap<>();
    /** 最後に知らせたものの、ぶつかるまでの時間（秒）。 */
    float lastTtc = Float.NaN;

    /**
     * 1回分の結果を入れる。id は追いかけている番号、bottom と centerX は映像の割合。
     * 返すのは Alarm の段階（0=なし、2=注意、3=危険）。
     */
    int step(int[] ids, float[] centerX, float[] bottom, int n, long now) {
        int level = 0;
        lastTtc = Float.NaN;
        for (int i = 0; i < n; i++) {
            Memo m = memos.get(ids[i]);
            if (m == null) { m = new Memo(); memos.put(ids[i], m); }
            float meters = Radar.meters(bottom[i]), lane = Radar.lane(centerX[i], bottom[i]);
            // 揺れを減らす。
            m.meters = Float.isNaN(m.meters) ? meters : m.meters + (meters - m.meters) * 0.5f;
            m.lane = m.n == 0 ? lane : m.lane + (lane - m.lane) * 0.5f;
            m.seen = now;
            int k = m.n % m.histM.length;
            m.histM[k] = m.meters;
            m.histT[k] = now;
            m.n++;
            if (Math.abs(m.lane) >= aheadHalf || m.meters > MAX_M) continue;
            // SPAN_MS より前の、いちばん新しい記録と比べる。
            float before = Float.NaN;
            long at = 0;
            for (int j = 1; j < Math.min(m.n, m.histM.length); j++) {
                int q = Math.floorMod(m.n - 1 - j, m.histM.length);
                if (now - m.histT[q] >= SPAN_MS) { before = m.histM[q]; at = m.histT[q]; break; }
            }
            if (Float.isNaN(before) || now - at > SPAN_MS * 2) continue;
            float closing = (before - m.meters) / ((now - at) / 1000f);
            float ttc = closing < minClosing ? Float.POSITIVE_INFINITY : m.meters / closing;
            int l = ttc < DANGER_S ? Alarm.DANGER : ttc < CAUTION_S ? Alarm.WARNING : 0;
            m.hits = l > 0 ? m.hits + 1 : 0;
            if (m.hits < hold) continue;
            if (l > level) { level = l; lastTtc = ttc; }
        }
        for (Iterator<Memo> it = memos.values().iterator(); it.hasNext(); ) {
            if (now - it.next().seen > FORGET_MS) it.remove();
        }
        return level;
    }
}
