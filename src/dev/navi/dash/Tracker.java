package dev.navi.dash;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 見つけた人や車を追いかける。確かなものはすぐに、ほかは2回続けて見つけてから表示し、少し見逃しても同じロックオンを続ける。
 * 点数の低い結果は、すでにロックオンしたものを追うときだけ使う（ByteTrack の考え方を参考にした）。
 * AIの遅れを小さく見せるため、画面の印は、それまでの動きから今の位置を少し先まで推測して寄せる。
 * 推測は PREDICT_MS までで、直前の確認で見逃したものは推測しない。
 * 見逃している間は最後の場所に残るので、実際の位置とずれることがある。警告には使わない。
 */
class Tracker {
    static final int HITS = 2;
    /** 映像を取った時刻から、動きを推測する時間と距離の上限。 */
    static final long PREDICT_MS = 450;
    static final float PREDICT_MAX = 0.12f;
    /** 続けてこの回数見つからなければ消す。画面の端にいたものは、外へ出たとみて早く消す。
     *  まだ表示していないものも、早く消す。 */
    static final int MAX_MISSES = 4, EDGE_MISSES = 2, NEW_MISSES = 2;
    /** 結果が届かなくても、これより古いものは残さない。左右を交互に調べて、
     *  3回見逃した後の4回目の結果（熱いときは約6秒後）を待てる長さにする。
     *  画面では、最近見つけていないものを先に薄くする。 */
    static final long LOST_MS = 6500;
    /** バイクや自転車から降りたとみなすまでに、続けて「人」と見えた回数。 */
    private static final int BACK_TO_PERSON = 4;
    /** 人とバイクの見え方が変わったときは、しっかり重なるものだけを同じとみなす。 */
    private static final float CHANGE_OVERLAP = 0.35f;
    /** 新しくロックオンを始めるときに必要な点数。 */
    static final float NEW_SCORE = 0.4f;
    /** これ以上なら、1回見つけただけでロックオンする。追い越す車に遅れないため。 */
    static final float SURE_SCORE = 0.6f;
    private static final float MIN_OVERLAP = 0.2f, SMOOTH_MS = 120f, EDGE = 0.02f;
    /** 枠が重ならないときに、同じものとみなす距離（枠の大きさの何倍か）と、大きさの違い。 */
    private static final float NEAR = 1.0f, SAME_SIZE = 0.5f;
    /** 最後に見つけてから動く分、1秒ごとに距離を広げる。離れた別の車に移らないように、上限を決める。 */
    private static final float NEAR_PER_SECOND = 0.8f, NEAR_MAX = 2.7f;

    static class Track {
        final int id;
        int kind;
        /** バイクと分かった後、続けて「人」と見えた回数。 */
        private int asPerson;
        float left, top, right, bottom;
        private Detection goal;
        private int hits = 1;
        /** 見逃した数の2倍。左右の両方で調べる場所では、片側で1だけ増やす。 */
        private int misses;
        private long seen;
        /** 画面に出し始めた時刻。 */
        private long shown = -1;

        /** 画面に出してからの時間。ロックオンの動きに使う。 */
        long age(long now) { return shown < 0 ? 0 : now - shown; }

        /** 1秒に動く量（画面の幅と高さを1とする）。同じものかを決めるときだけ使う。 */
        private float speedX, speedY;

        /** 最後に見つけた映像からの時間。長いほど、実際の位置とずれているおそれがある。 */
        long unseen(long now) { return Math.max(0, now - seen); }

        private boolean confirmed() { return hits >= HITS; }

        private void found(Detection d, long at) {
            float seconds = (at - seen) / 1000f;
            // 見間違いで大きく動いたときに、振り回されないように半分ずつ変える。
            if (seconds > 0.05f) {
                speedX += ((d.left + d.right - goal.left - goal.right) / 2 / seconds - speedX) / 2;
                speedY += ((d.top + d.bottom - goal.top - goal.bottom) / 2 / seconds - speedY) / 2;
            }
            // 乗っている人だけが見えることがあるので、一度バイクと分かったら、すぐには人に戻さない。
            if (d.kind == kind) {
                asPerson = 0;
            } else if (d.kind == Detection.BIKE || ++asPerson >= BACK_TO_PERSON) {
                kind = d.kind;
                asPerson = 0;
            }
            goal = d;
            seen = at;
            hits++;
            misses = 0;
        }

        /** 画面の左右か下の端に触れているか。 */
        private boolean atEdge() {
            return goal.left <= EDGE || goal.right >= 1 - EDGE || goal.bottom >= 1 - EDGE;
        }

        Track(int id, Detection d, long now) {
            this.id = id;
            kind = d.kind;
            goal = d;
            seen = now;
            if (d.score >= SURE_SCORE) hits = HITS;
            left = d.left;
            top = d.top;
            right = d.right;
            bottom = d.bottom;
        }
    }

    private final List<Track> tracks = new ArrayList<>();
    private int nextId = 1;
    private long moved = -1;

    void clear() {
        tracks.clear();
        again = false;
        moved = -1;
    }

    /** 画面全体を調べた結果で更新する。 */
    void update(List<Detection> found, long at) { update(found, at, Region.ALL); }

    /** at は、その映像を取った時刻。region は、そのとき調べた範囲。 */
    void update(List<Detection> found, long at, Region region) {
        List<Detection> sure = new ArrayList<>(), weak = new ArrayList<>();
        for (Detection d : found) (d.score >= NEW_SCORE ? sure : weak).add(d);
        List<Track> open = new ArrayList<>(tracks);
        // 確かな結果を先に使い、重なるもの、近いものの順に組み合わせる。
        match(open, sure, at, false, false);
        matchChanged(open, sure, at);
        // まだ表示していない動く車も、毎回新しい車として数え直さない。
        match(open, sure, at, true, false);
        match(open, weak, at, false, true);
        for (Track t : open) {
            // 調べていない場所のものは、見つからなかったことにしない。
            if (!region.covers(t.goal)) continue;
            // 左右が重なる真ん中は、1周で2回調べる。早く外れないように、2回で1回の見逃しと数える。
            boolean twice = region != Region.ALL && Region.LEFT.covers(t.goal)
                    && Region.RIGHT.covers(t.goal);
            t.misses += twice ? 1 : 2;
            // まだ表示していないものも、1回の見逃しでは消さない。追い越す車を最初から数え直さないため。
            int limit = !t.confirmed() ? NEW_MISSES : t.atEdge() ? EDGE_MISSES : MAX_MISSES;
            if (t.misses >= 2 * limit) tracks.remove(t);
        }
        for (Detection d : sure) {
            // すでに追っているものと同じ場所なら、2つ目の印を付けない。
            boolean known = false;
            for (Track t : tracks) known |= t.goal.same(d);
            if (!known) tracks.add(new Track(nextId++, d, at));
        }
        mergeSame();
        // 新しく見つけて、まだ確かめていないものがあれば、次も同じ範囲を調べる。
        // 続けて調べ直すのは1回だけにして、反対側も必ず調べる。
        boolean waiting = false;
        for (Track t : tracks) waiting |= !t.confirmed() && t.seen == at;
        again = waiting && !again;
    }

    private boolean again;

    /** 次も同じ範囲を調べるか。 */
    boolean again() { return again; }

    /** 別々に追っていたものが同じ場所に重なったら、先にロックオンしたほうだけを残す。 */
    private void mergeSame() {
        for (int i = 0; i < tracks.size(); i++) {
            for (int j = tracks.size() - 1; j > i; j--) {
                Track a = tracks.get(i), b = tracks.get(j);
                boolean rider = a.kind != b.kind && Detection.mayBeSame(a.kind, b.kind)
                        && a.goal.overlap(b.goal) > 0.5f;
                if (!a.goal.same(b.goal) && !rider) continue;
                if (rider) a.kind = Detection.BIKE;
                // 残すほうが見失っていたら、今見つけている場所を引き継ぐ。
                if (b.seen > a.seen) {
                    a.goal = b.goal;
                    a.seen = b.seen;
                    a.misses = b.misses;
                }
                tracks.remove(j);
            }
        }
    }

    /** 同じ種類で合わなかったものだけ、人とバイクの間で見え方が変わっていないかを調べる。 */
    private static void matchChanged(List<Track> open, List<Detection> rest, long at) {
        while (true) {
            Track bestTrack = null;
            Detection bestFound = null;
            float best = CHANGE_OVERLAP;
            for (Track t : open) for (Detection d : rest) {
                // 表示の種類（kind）ではなく、最後に見えた種類と重なりで比べる。
                if (d.kind == t.kind || !Detection.mayBeSame(t.kind, d.kind)) continue;
                float o = t.goal.overlap(d);
                if (o > best) { best = o; bestTrack = t; bestFound = d; }
            }
            if (bestTrack == null) return;
            bestTrack.found(bestFound, at);
            open.remove(bestTrack);
            rest.remove(bestFound);
        }
    }

    /** いちばん合う組み合わせから決めて、取り違えを減らす。locked は、表示中のものだけを対象にする。 */
    private static void match(List<Track> open, List<Detection> rest, long at,
            boolean near, boolean locked) {
        while (true) {
            Track bestTrack = null;
            Detection bestFound = null;
            float best = 0;
            for (Track t : open) {
                if (locked && !t.confirmed()) continue;
                for (Detection d : rest) {
                    if (t.kind != d.kind && t.goal.kind != d.kind) continue;
                    float o = near ? closest(t, d, Math.max(0, at - t.seen) / 1000f) : t.goal.overlap(d) - MIN_OVERLAP;
                    if (o > best) { best = o; bestTrack = t; bestFound = d; }
                }
            }
            if (bestTrack == null) return;
            bestTrack.found(bestFound, at);
            open.remove(bestTrack);
            rest.remove(bestFound);
        }
    }

    /** 最後に見つけた場所と、それまでの動きから考えた場所の、近いほうで比べる。 */
    private static float closest(Track t, Detection d, float seconds) {
        float reach = Math.min(NEAR_MAX, NEAR + NEAR_PER_SECOND * seconds);
        return Math.max(closeness(t.goal, d, 0, 0, reach),
                closeness(t.goal, d, t.speedX * seconds, t.speedY * seconds, reach));
    }

    /** 近くて大きさも似ているほど、1に近い。別のものとみなすときは0以下。 */
    private static float closeness(Detection a, Detection b, float moveX, float moveY,
            float reach) {
        float aw = a.right - a.left, ah = a.bottom - a.top;
        float bw = b.right - b.left, bh = b.bottom - b.top;
        if (Math.min(aw, bw) < SAME_SIZE * Math.max(aw, bw)
                || Math.min(ah, bh) < SAME_SIZE * Math.max(ah, bh)) return 0;
        float dx = (a.left + a.right + 2 * moveX - b.left - b.right) / (aw + bw);
        float dy = (a.top + a.bottom + 2 * moveY - b.top - b.bottom) / (ah + bh);
        return 1 - (float) Math.hypot(dx, dy) / reach;
    }

    private static float limit(float v) { return Math.max(-PREDICT_MAX, Math.min(PREDICT_MAX, v)); }

    /** 確かめ終えたもの（画面に出しているもの）。位置は動かさない（記録に使う）。 */
    List<Track> confirmedNow() {
        List<Track> out = new ArrayList<>();
        for (Track t : tracks) if (t.confirmed()) out.add(t);
        return out;
    }

    /** 表示するもの。呼ぶたびに、今の時刻まで丸を寄せる。 */
    List<Track> visible(long now) {
        float k = moved < 0 ? 1 : 1 - (float) Math.exp(-Math.max(0, now - moved) / SMOOTH_MS);
        moved = now;
        List<Track> out = new ArrayList<>();
        for (Iterator<Track> it = tracks.iterator(); it.hasNext(); ) {
            Track t = it.next();
            if (now - t.seen > LOST_MS) { it.remove(); continue; }
            float ahead = t.misses > 0 ? 0 : Math.min(PREDICT_MS, Math.max(0, now - t.seen)) / 1000f;
            // 見逃した後は、推測をやめて最後に見つけた場所へ戻す。
            float dx = limit(t.speedX * ahead), dy = limit(t.speedY * ahead);
            t.left += (t.goal.left + dx - t.left) * k;
            t.top += (t.goal.top + dy - t.top) * k;
            t.right += (t.goal.right + dx - t.right) * k;
            t.bottom += (t.goal.bottom + dy - t.bottom) * k;
            if (!t.confirmed()) continue;
            if (t.shown < 0) t.shown = now;
            out.add(t);
        }
        return out;
    }
}
