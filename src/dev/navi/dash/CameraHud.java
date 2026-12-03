package dev.navi.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.List;
import java.util.Locale;

/**
 * カメラの映像に重ねる表示。画面だけに出し、録画には入れない。
 * 人（ピンク）、バイクと自転車（緑）、車など（水色）を、AIが見つけたときだけ、ロックオンのような印で追いかける。
 * 見逃しや間違いがある。印がなくても、安全という意味ではない。警告には使わない。
 */
class CameraHud extends View {
    static final int FULL = 0, SIMPLE = 1, OFF = 2;
    static final String[] NAMES = {"フル（AIあり）", "シンプル", "オフ"};
    /** タップで変えていた前の版の設定は使わず、最初はフルにする。 */
    static final String KEY = "camera_hud_choice";

    static int mode(android.content.SharedPreferences prefs) {
        int saved = prefs.getInt(KEY, FULL);
        return saved >= FULL && saved <= OFF ? saved : FULL;
    }

    private static final int CYAN = 0xFF4DF3FF;
    /** バイクと自転車の色。信号の色や、進んでよいという意味ではない。 */
    private static final int GREEN = 0xFF5CFF8A;
    /** レーダーの注意（黄）と危険（赤）。距離は目安なので、見た目の補助にとどめる。 */
    private static final int YELLOW = 0xFFFFD60A, RED = 0xFFFF3B30;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 人の上の印。影を付けると黒くにじむので、影なしで描く。 */
    private final Paint cell = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    /** 四隅の枠の線（8本 × 始点と終点）。 */
    private final float[] lines = new float[32];
    private final float d;

    int mode = FULL;
    boolean recording;
    float kmh = Float.NaN;
    /** AIが動いていて、新しい結果があるときだけ true。 */
    boolean aiOn;
    final Tracker tracker = new Tracker();
    /** レーダーの場所と大きさ。全画面のときは、映像全体に半透明で重ねる。 */
    final RadarPlace radarPlace = new RadarPlace();

    float margin() { return 12 * d; }
    float density() { return d; }
    /** 分からない値は -1。0 ではなく「--」と出す。 */
    int fps = -1, freeMb = -1;
    Health.Vitals vitals = Health.Vitals.NONE;

    CameraHud(Context context) {
        super(context);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.SQUARE);
        fill.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        // 映像が明るくても見えるように、影を付ける。
        fill.setShadowLayer(3 * d, 0, 0, 0xFF000000);
        // 線には影を付けない。大きさが変わる線に影を付けると、そのたびに影の画像が作られてたまり、
        // メモリが数百MB増えてAIが止まった（v0.37、v0.38）。代わりに、黒い線を下に重ねる。
    }

    /** 左右を交互に調べるので、1周（熱いときは約1.4秒）と、信号と計算の時間を過ぎても見つからなければ、薄くする。 */
    private static final long FRESH_MS = 2300, FADE_MS = 1200;
    private static final float FAINT = 0.3f;

    @Override
    protected void onDraw(Canvas c) {
        if (mode == OFF) return;
        float w = getWidth(), h = getHeight(), m = 12 * d;
        line.setAlpha(255);

        fill.setColor(CYAN);
        if (!Float.isNaN(kmh)) {
            fill.setTextSize(30 * d);
            fill.setTextAlign(Paint.Align.LEFT);
            c.drawText(String.format(Locale.US, "%.0f km/h", kmh), m + 48 * d, m + 36 * d, fill);
        }
        if (recording) {
            fill.setColor(0xFFFF3B30);
            c.drawCircle(m + 24 * d, m + 26 * d, 8 * d, fill);
        }
        if (mode != FULL) return;

        int people = 0, bikes = 0, vehicles = 0;
        if (aiOn) {
            long now = SystemClock.elapsedRealtime();
                        List<Tracker.Track> tracks = tracker.visible(now);
            // 人とバイクを見落としにくいように、車、バイク、人の順に描いて上に重ねる。
            int[] order = {Detection.VEHICLE, Detection.BIKE, Detection.PERSON};
            for (int kind : order) for (Tracker.Track t : tracks) {
                if (t.kind != kind) continue;
                if (kind == Detection.PERSON) people++;
                else if (kind == Detection.BIKE) bikes++;
                else vehicles++;
                long age = t.age(now);
                target(c, t, age, t.unseen(now), w, h);
            }
            if (radarPlace.full) {
                // 全画面：映像の下の真ん中を自分の車にして、映像全体に薄く重ねる。
                int save = c.saveLayerAlpha(0, 0, w, h, 120);
                radar(c, tracks, w / 2, h - 6 * d, Math.min(h - 12 * d, w * 0.55f));
                c.restoreToCount(save);
            } else {
                radar(c, tracks, radarPlace.ox(w, m, d), radarPlace.oy(h, m, d), 90 * d * radarPlace.scale);
            }
            // 印があるときだけ動かす。枠が縮む短い間だけ、細かく描き直す。
            if (!tracks.isEmpty()) postInvalidateDelayed(50);
        }
        // 下のほうはハンドルで隠れるので、数字は上に置く。
        counter(c, w / 2 - 80 * d, m + 22 * d, aiOn ? people : -1, Detection.PERSON);
        counter(c, w / 2, m + 22 * d, aiOn ? bikes : -1, Detection.BIKE);
        counter(c, w / 2 + 80 * d, m + 22 * d, aiOn ? vehicles : -1, Detection.VEHICLE);
        stats(c, w - m - 16 * d, m + 26 * d);
    }

    /** 本体全体の様子。 */
    private void stats(Canvas c, float x, float y) {
        String[] rows = {
            "FPS " + value(fps, "") + "   CPU " + value(vitals.cpu, "%"),
            "TEMP " + value(vitals.temp, "°C"),
            "RAM FREE " + (freeMb < 0 ? "--" : String.format(Locale.US, "%.1f GB", freeMb / 1024f)),
        };
        fill.setColor(CYAN);
        fill.setTextSize(13 * d);
        fill.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i < rows.length; i++) c.drawText(rows[i], x, y + i * 17 * d, fill);
    }

    private static String value(int v, String unit) { return v < 0 ? "--" : v + unit; }

    private int segment(int k, float x1, float y1, float x2, float y2) {
        lines[k] = x1;
        lines[k + 1] = y1;
        lines[k + 2] = x2;
        lines[k + 3] = y2;
        return k + 4;
    }

    private static int color(int kind) {
        // 人は、いちばん大事な種類として赤で出す（標識も、読めるようになったら同じ赤にする）。
        return kind == Detection.PERSON ? RED : kind == Detection.BIKE ? GREEN : CYAN;
    }

    /** 見つけた形に合わせた枠。大きい枠が縮んで合い、そのあとは点滅も回転もしない。文字は出さない。 */
    private void target(Canvas c, Tracker.Track t, long age, long unseen, float w, float h) {
        float l = t.left * w, r = t.right * w, top = t.top * h, b = t.bottom * h;
        float cx = (l + r) / 2, cy = (top + b) / 2;
        boolean person = t.kind == Detection.PERSON;
        // 車より小さくて気づきにくいので、人とバイクは目立たせる。
        boolean marked = t.kind != Detection.VEHICLE;
        // 少し外側に描いて、人や車そのものを隠さない。小さすぎると見えないので、下限を決める。
        float min = (marked ? 11 : 9) * d;
        float hw = Math.max(min * (person ? 0.7f : 1), (r - l) / 2 + 3 * d);
        float hh = Math.max(min, (b - top) / 2 + 3 * d);
        float scale = LockOn.scale(age);
        hw *= scale;
        hh *= scale;

        float fade = Math.max(0, Math.min(1, (unseen - FRESH_MS) / (float) FADE_MS));
        int alpha = Math.round(255 * (1 - fade * (1 - FAINT)));
        line.setColor(color(t.kind));
        line.setAlpha(alpha);
        boolean small = Math.max(hw, hh) < 22 * d;
        line.setStrokeWidth((marked ? 3f : small ? 1.5f : 2.2f) * d);

        // 四隅だけの枠。遠くの小さいものは、短い線だけにする。
        float corner = Math.max(4 * d, Math.min(Math.min(hw, hh) * 0.55f, 20 * d));
        int k = 0;
        for (int i = 0; i < 4; i++) {
            float sx = i % 2 == 0 ? -1 : 1, sy = i < 2 ? -1 : 1;
            float px = cx + sx * hw, py = cy + sy * hh;
            k = segment(k, px - sx * corner, py, px, py);
            k = segment(k, px, py, px, py - sy * corner);
        }
        int color = line.getColor();
        float thick = line.getStrokeWidth();
        // ロックオンするまでは、ひし形が回りながら縮んで、四角に合う。
        float spin = LockOn.spin(age);
        c.save();
        if (spin > 0.5f) c.rotate(spin, cx, cy);
        line.setColor(0xFF000000);
        line.setAlpha(Math.round(alpha * 0.6f));
        line.setStrokeWidth(thick + 2 * d);
        c.drawLines(lines, 0, k, line);
        line.setColor(color);
        line.setStrokeWidth(thick);
        c.drawLines(lines, 0, k, line);
        c.restore();
        // 人とバイクは、小さくても気づけるように、上に逆三角形を付ける。
        if (marked && LockOn.locked(age)) {
            float y = cy - hh - 4 * d;
            path.reset();
            path.moveTo(cx, y);
            path.lineTo(cx - 5 * d, y - 8 * d);
            path.lineTo(cx + 5 * d, y - 8 * d);
            path.close();
            cell.setColor(color(t.kind));
            cell.setAlpha(alpha);
            c.drawPath(path, cell);
        }
        line.setAlpha(255);
    }

    /** 見つけた数。AIが止まっているときは 0 ではなく「--」にする。数えられなかったものもある。 */
    private void counter(Canvas c, float x, float y, int count, int kind) {
        fill.setColor(color(kind));
        float ix = x - 16 * d;
        if (kind == Detection.BIKE) {
            line.setColor(GREEN);
            line.setStrokeWidth(2 * d);
            c.drawCircle(ix - 7 * d, y + 3 * d, 5 * d, line);
            c.drawCircle(ix + 7 * d, y + 3 * d, 5 * d, line);
            c.drawLine(ix - 7 * d, y + 3 * d, ix, y - 6 * d, line);
            c.drawLine(ix, y - 6 * d, ix + 7 * d, y + 3 * d, line);
            c.drawLine(ix, y - 6 * d, ix + 5 * d, y - 9 * d, line);
        } else if (kind == Detection.PERSON) {
            c.drawCircle(ix, y - 8 * d, 4 * d, fill);
            oval.set(ix - 6 * d, y - 3 * d, ix + 6 * d, y + 15 * d);
            c.drawArc(oval, 180, 180, true, fill);
        } else {
            c.drawRect(ix - 10 * d, y - 3 * d, ix + 10 * d, y + 4 * d, fill);
            c.drawRect(ix - 6 * d, y - 9 * d, ix + 6 * d, y - 3 * d, fill);
            c.drawCircle(ix - 6 * d, y + 5 * d, 3 * d, fill);
            c.drawCircle(ix + 6 * d, y + 5 * d, 3 * d, fill);
        }
        fill.setTextSize(24 * d);
        fill.setTextAlign(Paint.Align.LEFT);
        c.drawText(count < 0 ? "--" : String.valueOf(count), x + 2 * d, y + 8 * d, fill);
    }

    /**
     * 左上の小さなレーダー。要（ox, oy）が自分の車で、上が前。見つけたものを、向きとおおよその遠さで点にする。
     * 信号や標識が映る真ん中の上を隠さないように、左上に置く。
     */
    private void radar(Canvas c, List<Tracker.Track> tracks, float ox, float oy, float r) {
        float half = Radar.HALF_DEG;
        // 明るい空の上でも見えるように、扇の下を暗くし、線を濃くする。
        oval.set(ox - r, oy - r, ox + r, oy + r);
        cell.setColor(0xFF000000);
        cell.setAlpha(110);
        c.drawArc(oval, -90 - half, 2 * half, true, cell);
        // 危険の範囲：黄（注意）と赤（危険）の扇を、要から重ねる。
        zoneArc(c, ox, oy, r * (0.12f + 0.88f * Radar.CAUTION_RANGE), Radar.CAUTION_DEG, YELLOW, 70);
        zoneArc(c, ox, oy, r * (0.12f + 0.88f * Radar.DANGER_RANGE), Radar.DANGER_DEG, RED, 110);
        line.setStrokeWidth(1.8f * d);
        line.setColor(CYAN);
        line.setAlpha(200);
        for (float k : new float[] {0.5f, 1f}) {
            oval.set(ox - r * k, oy - r * k, ox + r * k, oy + r * k);
            c.drawArc(oval, -90 - half, 2 * half, false, line);
        }
        double a = Math.toRadians(half);
        float dx = (float) Math.sin(a) * r, dy = (float) Math.cos(a) * r;
        c.drawLine(ox, oy, ox - dx, oy - dy, line);
        c.drawLine(ox, oy, ox + dx, oy - dy, line);
        line.setAlpha(255);
        // 自分の車。
        path.reset();
        path.moveTo(ox, oy - 7 * d);
        path.lineTo(ox - 5 * d, oy + 3 * d);
        path.lineTo(ox + 5 * d, oy + 3 * d);
        path.close();
        cell.setColor(CYAN);
        cell.setAlpha(200);
        c.drawPath(path, cell);
        for (Tracker.Track t : tracks) {
            float deg = Radar.angle((t.left + t.right) / 2), rng = Radar.range(t.bottom);
            int zone = Radar.zone(deg, rng);
            double ang = Math.toRadians(deg);
            float dist = (0.12f + 0.88f * rng) * r;
            float x = ox + (float) Math.sin(ang) * dist, y = oy - (float) Math.cos(ang) * dist;
            // 範囲に入ったものは、点も黄か赤にして、少し大きくする。
            cell.setColor(zone == Radar.DANGER ? RED : zone == Radar.CAUTION ? YELLOW : color(t.kind));
            cell.setAlpha(240);
            float s = (t.kind == Detection.VEHICLE ? 3.5f : 4.5f) * d * (zone == Radar.CLEAR ? 1 : 1.4f);
            if (t.kind == Detection.VEHICLE) c.drawRect(x - s, y - s, x + s, y + s, cell);
            else c.drawCircle(x, y, s, cell);
        }
    }


    /** 要から、左右 deg 度・半径 radius の扇を、薄く塗って縁を描く。 */
    private void zoneArc(Canvas c, float ox, float oy, float radius, float deg, int color, int alpha) {
        oval.set(ox - radius, oy - radius, ox + radius, oy + radius);
        cell.setColor(color);
        cell.setAlpha(alpha);
        c.drawArc(oval, -90 - deg, 2 * deg, true, cell);
        line.setStrokeWidth(1.5f * d);
        line.setColor(color);
        line.setAlpha(220);
        c.drawArc(oval, -90 - deg, 2 * deg, false, line);
    }
}
