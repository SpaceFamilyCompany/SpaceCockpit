package dev.navi.dash;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 見つけた人や車を追いかける。2回続けて見つけてから表示し、見失ったらすぐ消す。
 * 見つけた場所へ滑らかに寄せるだけで、その先の動きは推測しない。警告には使わない。
 */
class Tracker {
    static final int HITS = 2;
    static final long LOST_MS = 900;
    private static final float MIN_OVERLAP = 0.2f, SMOOTH_MS = 120f;

    static class Track {
        final int id, kind;
        float left, top, right, bottom;
        private Detection goal;
        private int hits = 1;
        private long seen;

        Track(int id, Detection d, long now) {
            this.id = id;
            kind = d.kind;
            goal = d;
            seen = now;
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
        moved = -1;
    }

    /** at は、その映像を取った時刻。 */
    void update(List<Detection> found, long at) {
        List<Detection> rest = new ArrayList<>(found);
        List<Track> open = new ArrayList<>(tracks);
        // いちばん重なる組み合わせから決めて、取り違えを減らす。
        while (true) {
            Track bestTrack = null;
            Detection bestFound = null;
            float best = MIN_OVERLAP;
            for (Track t : open) for (Detection d : rest) {
                float o = t.kind == d.kind ? t.goal.overlap(d) : 0;
                if (o > best) { best = o; bestTrack = t; bestFound = d; }
            }
            if (bestTrack == null) break;
            bestTrack.goal = bestFound;
            bestTrack.seen = at;
            bestTrack.hits++;
            open.remove(bestTrack);
            rest.remove(bestFound);
        }
        // まだ表示していないものは、1回でも見失ったら消す。
        for (Track t : open) if (t.hits < HITS) tracks.remove(t);
        for (Detection d : rest) tracks.add(new Track(nextId++, d, at));
    }

    /** 表示するもの。呼ぶたびに、今の時刻まで丸を寄せる。 */
    List<Track> visible(long now) {
        float k = moved < 0 ? 1 : 1 - (float) Math.exp(-Math.max(0, now - moved) / SMOOTH_MS);
        moved = now;
        List<Track> out = new ArrayList<>();
        for (Iterator<Track> it = tracks.iterator(); it.hasNext(); ) {
            Track t = it.next();
            if (now - t.seen > LOST_MS) { it.remove(); continue; }
            t.left += (t.goal.left - t.left) * k;
            t.top += (t.goal.top - t.top) * k;
            t.right += (t.goal.right - t.right) * k;
            t.bottom += (t.goal.bottom - t.bottom) * k;
            if (t.hits >= HITS) out.add(t);
        }
        return out;
    }
}
