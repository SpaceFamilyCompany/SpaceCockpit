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
    /** カメラの上に浮かぶ部品。指で動かし、2本指で大きさを変えられる。 */
    final WidgetPlace rec = new WidgetPlace("rec", 28, 28, WidgetPlace.LEFT, 4, 6),
            speed = new WidgetPlace("speed", 150, 40, WidgetPlace.LEFT, 36, 4),
            counts = new WidgetPlace("counts", 240, 36, WidgetPlace.CENTER, 0, 0),
            stats = new WidgetPlace("stats", 190, 56, WidgetPlace.RIGHT, 0, 0),
            radarPlace = new WidgetPlace("radar", 110, 165, WidgetPlace.LEFT, 0, 40);
    /** 押したときに先に調べる順（小さいものを先に）。 */
    final WidgetPlace[] widgets = {rec, speed, counts, stats, radarPlace};
    /** レーダーを長押しすると、道の上にも範囲を重ねる。 */
    boolean radarFull;
    /** 録画の印を出すか。CarPlay版では、CarPlayの「DASH」のボタンが赤くなるので出さない。 */
    boolean showRec = true;
    /** 本体の様子（FPS・CPU・温度・空きメモリ）。ふだんは出さない（設定で出せる）。 */
    boolean showStats;
    /** 道に重ねる表示（全画面）の濃さ（0〜255）。所長「もっと薄く」（2026-12-03）。 */
    int layerAlpha = 110;

    /** 部品の中に描くため、左上へ動かして大きさを合わせる。戻すときは restoreToCount。 */
    private int enter(Canvas c, WidgetPlace p, float w, float h, float m) {
        int save = c.save();
        c.translate(p.ox(w, m, d), p.oy(h, m, d));
        c.scale(p.scale, p.scale);
        return save;
    }
    /**
     * 車線の記憶（表示の割合）。基準の行 laneRefY での、覚えた線（mem）と今見えた線（see、見えなければ NaN）。
     * laneSlope は、1行下がるごとに線が外へずれる量（幅の割合 ÷ 高さの割合）。
     */
    float laneRefY = Float.NaN, laneSlope, memLeft = Float.NaN, memRight = Float.NaN,
            seeLeft = Float.NaN, seeRight = Float.NaN, laneOffset = Float.NaN;
    int laneLevel;
    long laneAt = -1;
    /** 知らせの係が出した、短い文字。 */
    String notice;
    int noticeKind;
    long noticeUntil;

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
            int save = enter(c, speed, w, h, m);
            fill.setTextSize(30 * d);
            fill.setTextAlign(Paint.Align.LEFT);
            c.drawText(String.format(Locale.US, "%.0f km/h", kmh), 12 * d, 32 * d, fill);
            c.restoreToCount(save);
        }
        if (recording && showRec) {
            int save = enter(c, rec, w, h, m);
            fill.setColor(0xFFFF3B30);
            c.drawCircle(14 * d, 14 * d, 8 * d, fill);
            c.restoreToCount(save);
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
            // 全画面のときは、道の上に範囲を重ねる。小さいレーダーは、どちらでも出す。
            if (radarFull) {
                int layer = c.saveLayerAlpha(0, 0, w, h, layerAlpha);
                laneMemory(c, w, h);
                roadLayer(c, tracks, w, h);
                c.restoreToCount(layer);
            }
            int save = enter(c, radarPlace, w, h, m);
            radar(c, tracks, 0, 0, 1);
            c.restoreToCount(save);
            // 印があるときだけ動かす。枠が縮む短い間だけ、細かく描き直す。
            if (!tracks.isEmpty()) postInvalidateDelayed(50);
        }
        // 下のほうはハンドルで隠れるので、数字は上に置く。
        // 見つけた数は、1つ以上あるものだけ出す（すっきりさせるため）。
        int save = enter(c, counts, w, h, m);
        if (aiOn && people > 0) counter(c, 40 * d, 22 * d, people, Detection.PERSON);
        if (aiOn && bikes > 0) counter(c, 120 * d, 22 * d, bikes, Detection.BIKE);
        if (aiOn && vehicles > 0) counter(c, 200 * d, 22 * d, vehicles, Detection.VEHICLE);
        c.restoreToCount(save);
        if (showStats) {
            save = enter(c, stats, w, h, m);
            stats(c, (stats.baseW - 4) * d, 14 * d);
            c.restoreToCount(save);
        }
        noticeBanner(c, w, h);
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
    /**
     * 車線レーダー：上から見た3車線。下が自分の車、縦は距離（0〜50m、近いほど広く）。
     * 危険（赤）と注意（黄）の範囲は、ふだんは縁だけ。何かが入ったら塗る。
     */
    private void radar(Canvas c, List<Tracker.Track> tracks, float x0, float y0, float k) {
        float pw = radarPlace.baseW * d * k, ph = radarPlace.baseH * d * k;
        oval.set(x0, y0, x0 + pw, y0 + ph);
        cell.setColor(0xFF000000);
        cell.setAlpha(100);
        c.drawRoundRect(oval, 10 * d, 10 * d, cell);
        float laneW = pw / 3.4f, cx = x0 + pw / 2, base = y0 + ph - 14 * d * k, top = y0 + 8 * d * k;
        boolean caution = false, danger = false;
        for (Tracker.Track t : tracks) {
            int z = Radar.zone(t);
            caution |= z == Radar.CAUTION;
            danger |= z == Radar.DANGER;
        }
        // 範囲：自分の車線の25m（黄）、すぐ横の7m（黄）、自分の車線の12m（赤）。
        zoneRect(c, cx - Radar.OWN_HALF * laneW, ly(Radar.CAUTION_M, base, top), cx + Radar.OWN_HALF * laneW, base, YELLOW, caution);
        zoneRect(c, cx - Radar.SIDE_HALF * laneW, ly(Radar.SIDE_M, base, top), cx + Radar.SIDE_HALF * laneW, base, YELLOW, caution);
        zoneRect(c, cx - Radar.OWN_HALF * laneW, ly(Radar.DANGER_M, base, top), cx + Radar.OWN_HALF * laneW, base, RED, danger);
        // 車線の線（破線）と、距離の目盛り。
        line.setColor(0xFFFFFFFF);
        line.setAlpha(90);
        line.setStrokeWidth(1.5f * d);
        for (float lane : new float[] {-1.5f, -0.5f, 0.5f, 1.5f}) {
            float x = cx + lane * laneW;
            for (float m = 0; m < Radar.MAX_M; m += 2.5f) c.drawLine(x, ly(m, base, top), x, ly(m + 1.3f, base, top), line);
        }
        line.setColor(CYAN);
        line.setAlpha(80);
        line.setStrokeWidth(1 * d);
        fill.setTextSize(9 * d * k);
        fill.setTextAlign(Paint.Align.LEFT);
        fill.setColor(CYAN);
        for (int m : new int[] {10, 25, 50}) {
            float y = ly(m, base, top);
            c.drawLine(x0 + 4 * d, y, x0 + pw - 4 * d, y, line);
            c.drawText(m + "m", x0 + 3 * d, y - 2 * d, fill);
        }
        line.setAlpha(255);
        // 自分の車。道に重ねているときは、覚えた車線の中のずれも見せる（軌道）。
        float carX = cx;
        if (radarFull && !Float.isNaN(laneOffset)) carX = cx + Math.max(-1.2f, Math.min(1.2f, laneOffset)) * laneW;
        path.reset();
        path.moveTo(carX, base - 8 * d * k);
        path.lineTo(carX - 6 * d * k, base + 5 * d * k);
        path.lineTo(carX + 6 * d * k, base + 5 * d * k);
        path.close();
        cell.setColor(CYAN);
        cell.setAlpha(230);
        c.drawPath(path, cell);
        for (Tracker.Track t : tracks) {
            float m = Radar.meters(t.bottom), lane = Radar.lane((t.left + t.right) / 2, t.bottom);
            if (m > Radar.MAX_M || Math.abs(lane) > 1.7f) continue;
            int zone = Radar.zone(lane, m);
            float x = cx + lane * laneW, y = ly(m, base, top), s = 6 * d * k;
            cell.setColor(zone == Radar.DANGER ? RED : zone == Radar.CAUTION ? YELLOW : color(t.kind));
            cell.setAlpha(255);
            if (t.kind == Detection.VEHICLE) {
                oval.set(x - s, y - s * 1.6f, x + s, y + s * 1.6f);
                c.drawRoundRect(oval, 3 * d, 3 * d, cell);
            } else {
                c.drawCircle(x, y, s, cell);
            }
            if (zone == Radar.DANGER) {
                line.setColor(RED);
                line.setStrokeWidth(2 * d);
                c.drawCircle(x, y, s * 2.2f, line);
            }
        }
    }

    /**
     * 道に重ねる：覚えた車線（水色の点線）と、今見えている線（白）。はみ出しそうな側を、黄か赤で太く描き、
     * 下に「車線」の知らせを出す。
     */
    private void laneMemory(Canvas c, float w, float h) {
        if (Float.isNaN(laneRefY) || Float.isNaN(memLeft)) return;
        boolean alert = laneLevel > 0;
        int alertColor = laneLevel >= Alarm.WARNING ? RED : YELLOW;
        boolean toRight = !Float.isNaN(laneOffset) && laneOffset > 0;
        // ふだんは、覚えた車線を薄い点線で出すだけ。寄ったときだけ、その側の線を黄か赤で太く出す。
        laneLine(c, w, h, memLeft, -1, CYAN, 90, true, 2);
        laneLine(c, w, h, memRight, 1, CYAN, 90, true, 2);
        if (!alert) return;
        if (!toRight && !Float.isNaN(seeLeft)) laneLine(c, w, h, seeLeft, -1, alertColor, 255, false, 6);
        if (toRight && !Float.isNaN(seeRight)) laneLine(c, w, h, seeRight, 1, alertColor, 255, false, 6);
    }

    /** 知らせの短い文字（危険は赤、注意は黄、ほかは水色）。 */
    private void noticeBanner(Canvas c, float w, float h) {
        long now = SystemClock.elapsedRealtime();
        if (notice == null || now > noticeUntil) return;
        int color = noticeKind >= Notifier.DANGER ? RED : noticeKind == Notifier.CAUTION ? YELLOW : CYAN;
        fill.setTextSize(20 * d);
        fill.setTextAlign(Paint.Align.LEFT);
        float tw = fill.measureText(notice), y = h * 0.62f;
        oval.set(w / 2 - tw / 2 - 14 * d, y - 26 * d, w / 2 + tw / 2 + 14 * d, y + 10 * d);
        cell.setColor(color);
        cell.setAlpha(210);
        c.drawRoundRect(oval, 12 * d, 12 * d, cell);
        fill.setColor(0xFF000000);
        c.drawText(notice, w / 2 - tw / 2, y, fill);
        postInvalidateDelayed(noticeUntil - now + 20);
    }

    /** 基準の行の位置 x から、行0.66〜0.86の線を描く。side は左が-1、右が1（下ほど外へ）。 */
    private void laneLine(Canvas c, float w, float h, float x, int side, int color, int alpha, boolean dashed, float width) {
        line.setColor(color);
        line.setAlpha(alpha);
        line.setStrokeWidth(width * d);
        float y0 = 0.66f, y1 = 0.86f, step = dashed ? 0.025f : 0.2f;
        for (float y = y0; y < y1 - 0.001f; y += step) {
            float ya = y, yb = Math.min(y1, y + (dashed ? step * 0.55f : step));
            float xa = x + side * laneSlope * (ya - laneRefY), xb = x + side * laneSlope * (yb - laneRefY);
            c.drawLine(xa * w, ya * h, xb * w, yb * h, line);
        }
        line.setAlpha(255);
    }

    /** 距離 m を、レーダーの縦の位置に。近いところを広く見せるため、平方根で縮める。 */
    private static float ly(float m, float base, float top) {
        return base - (base - top) * (float) Math.sqrt(Math.min(m, Radar.MAX_M) / Radar.MAX_M);
    }

    private void zoneRect(Canvas c, float l, float t, float r, float b, int color, boolean hit) {
        if (hit) {
            cell.setColor(color);
            cell.setAlpha(color == RED ? 110 : 70);
            c.drawRect(l, t, r, b, cell);
        }
        line.setColor(color);
        line.setAlpha(hit ? 240 : 170);
        line.setStrokeWidth((hit ? 2.5f : 1.5f) * d);
        c.drawRect(l, t, r, b, line);
    }

    /**
     * 道に重ねる：自分の車線の上に、注意（黄）と危険（赤）の範囲を、遠近をつけて描く。
     * ふだんは縁だけ。何かが入ったら塗る。
     */
    private void roadLayer(Canvas c, List<Tracker.Track> tracks, float w, float h) {
        boolean caution = false, danger = false;
        for (Tracker.Track t : tracks) {
            int z = Radar.zone(t);
            caution |= z == Radar.CAUTION;
            danger |= z == Radar.DANGER;
        }
        carpet(c, w, h, Radar.SIDE_HALF, Radar.SIDE_M, YELLOW, caution);
        carpet(c, w, h, Radar.OWN_HALF, Radar.CAUTION_M, YELLOW, caution);
        carpet(c, w, h, Radar.OWN_HALF, Radar.DANGER_M, RED, danger);
    }

    private void carpet(Canvas c, float w, float h, float half, float far, int color, boolean hit) {
        float near = 6.5f;
        path.reset();
        path.moveTo(Radar.xAt(-half, near) * w, Radar.rowAt(near) * h);
        path.lineTo(Radar.xAt(-half, far) * w, Radar.rowAt(far) * h);
        path.lineTo(Radar.xAt(half, far) * w, Radar.rowAt(far) * h);
        path.lineTo(Radar.xAt(half, near) * w, Radar.rowAt(near) * h);
        path.close();
        // 何も入っていないときは描かない（すっきりさせるため）。
        if (!hit) return;
        cell.setColor(color);
        cell.setAlpha(70);
        c.drawPath(path, cell);
        line.setColor(color);
        line.setAlpha(230);
        line.setStrokeWidth(3 * d);
        c.drawPath(path, line);
    }
}
