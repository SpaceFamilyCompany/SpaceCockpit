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

    /** 色はデザイン案（2026-12-03）に合わせる。水色は自分の車と「見守り中」の印だけに使う。 */
    private static final int CYAN = 0xFF5AD2FF;
    /** ふだんの文字と枠（白）、補足の文字（灰）、札の下地（暗いガラス、62%）。 */
    private static final int INK = 0xFFEAF2F8, SUB = 0xFFA9B8C6, GLASS = 0x9E0A1018, DARK = 0xFF0B0F14;
    /** レーダーの注意（黄）と危険（赤）。距離は目安なので、見た目の補助にとどめる。 */
    private static final int YELLOW = 0xFFFFB020, RED = 0xFFFF4D4F;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 人の上の印。影を付けると黒くにじむので、影なしで描く。 */
    private final Paint cell = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 札の文字。札の上なので影は付けない。 */
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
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
    final WidgetPlace speed = new WidgetPlace("speed", 150, 40, WidgetPlace.LEFT, 36, 4),
            counts = new WidgetPlace("counts", 260, 44, WidgetPlace.CENTER, 0, 6),
            stats = new WidgetPlace("stats", 190, 56, WidgetPlace.RIGHT, 0, 0),
            radarPlace = new WidgetPlace("radar", 118, 170, WidgetPlace.LEFT, 0, 48),
            roundPlace = new WidgetPlace("radarRound", 150, 150, WidgetPlace.RIGHT, 0, 10),
            limitPlace = new WidgetPlace("limit", 64, 64, WidgetPlace.LEFT, 190, 0);
    /** 高速道路の最高速度（km/h）。0 なら出さない。assumed は、OSMに書いてなく日本の既定を使ったとき。 */
    int limitKmh;
    boolean limitAssumed;
    /** 押したときに先に調べる順（小さいものを先に）。 */
    final WidgetPlace[] widgets = {limitPlace, speed, counts, stats, radarPlace, roundPlace};
    /** 見た目（スキン）。0：標準（四角いレーダー）、1：ゲーム風（丸いレーダー）。所長の希望（2026-12-03）。 */
    static final int SKIN_STANDARD = 0, SKIN_GAME = 1, SKIN_SPACE = 2, SKINS = 3;
    int skin = SKIN_STANDARD;

    /** ゲーム風のミニマップの地図。GPSの位置があるときだけ敷く。 */
    MapTiles tiles;
    double lat = Double.NaN, lon = Double.NaN;
    /** 進む向き（北から時計回りの度）。止まっている間は、最後の向きのまま。 */
    float bearing;
    /** 地図を敷いたときの、扇の先までの距離（m）。地図とそろえるため、距離はまっすぐ（平方根にしない）。 */
    static final float MAP_REACH_M = 120;

    boolean mapReady() { return skin != SKIN_STANDARD && tiles != null && !Double.isNaN(lat); }

    /** 今の見た目で使うレーダーの場所。 */
    WidgetPlace radarNow() { return skin == SKIN_STANDARD ? radarPlace : roundPlace; }
    /** レーダーを長押しすると、道の上にも範囲を重ねる。 */
    boolean radarFull;
    /** 本体の様子（FPS・CPU・温度・空きメモリ）。ふだんは出さない（設定で出せる）。 */
    boolean showStats;
    /** 道に重ねる表示（全画面）の濃さ（0〜255）。所長「もっと薄く」（2026-12-03）。 */
    int layerAlpha = 110;

    /** 部品の中に描くため、左上へ動かして大きさを合わせる。戻すときは restoreToCount。 */
    /** 自分の窓に出した部品（画面のどこへでも動かせる）。無ければ、カメラの上に描く。 */
    final java.util.Map<WidgetPlace, WidgetFloat> floats = new java.util.HashMap<>();
    private int shownPeople, shownBikes, shownVehicles;

    /** 部品が自分の窓にあれば、出すか隠すかを決めて true。なければ false（ここで描く）。 */
    private boolean out(WidgetPlace p, boolean visible) {
        WidgetFloat f = floats.get(p);
        if (f == null) return false;
        f.show(visible);
        return true;
    }

    private void drawRadar(Canvas c, List<Tracker.Track> tracks) {
        if (skin == SKIN_SPACE) spaceRadar(c, tracks);
        else if (skin == SKIN_GAME) roundRadar(c, tracks);
        else radar(c, tracks, 0, 0, 1);
    }

    /** 部品の窓に描く。原点は部品の左上、大きさ1。 */
    void paintWidget(Canvas c, WidgetPlace p) {
        if (p == speed) {
            if (Float.isNaN(kmh)) return;
            fill.setColor(CYAN);
            fill.setTextSize(30 * d);
            fill.setTextAlign(Paint.Align.LEFT);
            c.drawText(String.format(Locale.US, "%.0f km/h", kmh), 12 * d, 32 * d, fill);
        } else if (p == radarPlace || p == roundPlace) {
            if (aiOn) drawRadar(c, tracker.visible(SystemClock.elapsedRealtime()));
        } else if (p == counts) {
            watchChip(c, shownPeople, shownBikes, shownVehicles);
        } else if (p == stats) {
            stats(c, (stats.baseW - 4) * d, 14 * d);
        } else if (p == limitPlace) {
            if (limitKmh > 0) limitSign(c);
        }
    }

    /**
     * 最高速度の標識（日本の形：白い丸、赤い輪、青い数字）。OSMに書いてなく既定の100を使ったときは、
     * 輪を点線にして、数字を薄くする（確かな値ではないと分かるように）。
     */
    private void limitSign(Canvas c) {
        float s = limitPlace.baseW * d, r = s / 2, cx = r, cy = r;
        cell.setColor(0xFFFFFFFF);
        cell.setAlpha(235);
        c.drawCircle(cx, cy, r - 1 * d, cell);
        line.setColor(0xFFE0262B);
        line.setAlpha(255);
        line.setStrokeWidth(6 * d);
        if (limitAssumed) line.setPathEffect(new android.graphics.DashPathEffect(new float[] {5 * d, 4 * d}, 0));
        c.drawCircle(cx, cy, r - 4 * d, line);
        line.setPathEffect(null);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextSize((limitKmh >= 100 ? 22 : 26) * d);
        label.setColor(limitAssumed ? 0xFF6F86B8 : 0xFF1446A0);
        c.drawText(String.valueOf(limitKmh), cx, cy + 8.5f * d, label);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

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
    /** 車が止まっているか（映像の変わり方か、GPSの速さで見る）。止まっている間は、札に「停車中」と添える。 */
    boolean stopped;
    /** AIを止めている理由（熱など）。空なら、立ち上がるのを待っている。 */
    String aiReason = "";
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
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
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
        if (!out(speed, !Float.isNaN(kmh)) && !Float.isNaN(kmh)) {
            int save = enter(c, speed, w, h, m);
            fill.setTextSize(30 * d);
            fill.setTextAlign(Paint.Align.LEFT);
            c.drawText(String.format(Locale.US, "%.0f km/h", kmh), 12 * d, 32 * d, fill);
            c.restoreToCount(save);
        }
        if (!out(limitPlace, limitKmh > 0) && limitKmh > 0) {
            int save = enter(c, limitPlace, w, h, m);
            limitSign(c);
            c.restoreToCount(save);
        }
        // 録画の赤い丸は出さない。録画中かは、メニューやCarPlayの「DASH」のボタンで分かる（所長、2026-12-03）。
        if (mode != FULL) {
            out(radarPlace, false);
            out(roundPlace, false);
            out(counts, false);
            out(stats, false);
            return;
        }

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
            out(radarNow() == radarPlace ? roundPlace : radarPlace, false);
            if (!out(radarNow(), true)) {
                int save = enter(c, radarNow(), w, h, m);
                drawRadar(c, tracks);
                c.restoreToCount(save);
            }
            // 印があるときだけ動かす。枠が縮む短い間だけ、細かく描き直す。
            if (!tracks.isEmpty()) postInvalidateDelayed(50);
        } else {
            out(radarPlace, false);
            out(roundPlace, false);
        }
        shownPeople = people;
        shownBikes = bikes;
        shownVehicles = vehicles;
        // 下のほうはハンドルで隠れるので、数字は上に置く。
        // 見つけた数は、1つ以上あるものだけ出す（すっきりさせるため）。
        // 知らせが出ている間は、同じ場所に知らせの帯を出すので、札は隠す。
        int save;
        // トムくんは自分の窓にいて、画面のどこへでも動かせる（2026-12-03）。
        if (tomOut != null) tomOut.setShown(skin != SKIN_STANDARD);
        if (skin != SKIN_STANDARD) {
            if (tomOut != null) tomChip(people, bikes, vehicles, anyCaution());
        }
        boolean chip = skin == SKIN_STANDARD && !noticeShown();
        if (!out(counts, chip) && chip) {
            save = enter(c, counts, w, h, m);
            watchChip(c, people, bikes, vehicles);
            c.restoreToCount(save);
        }
        if (!out(stats, showStats) && showStats) {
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

    /** 見つけた形に合わせた枠。大きい枠が縮んで合い、そのあとは点滅も回転もしない。注意・危険のものだけ、距離の札を付ける。 */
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
        int zone = Radar.zone(t);
        int tint = zone == Radar.DANGER ? RED : zone == Radar.CAUTION ? YELLOW : INK;
        line.setColor(tint);
        // ふだんは薄い白の角だけ。注意・危険のときだけ色を付けて太くする。
        line.setAlpha(zone == Radar.CLEAR ? Math.round(alpha * 0.7f) : alpha);
        boolean small = Math.max(hw, hh) < 22 * d;
        line.setStrokeWidth((zone == Radar.DANGER ? 4f : zone == Radar.CAUTION ? 3f : small ? 1.5f : 2f) * d);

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
            cell.setColor(tint);
            cell.setAlpha(alpha);
            c.drawPath(path, cell);
        }
        // 注意・危険のものには、距離の札を付ける（人は「人 7m」）。
        if (zone != Radar.CLEAR && LockOn.locked(age)) {
            String text = String.format(Locale.US, "%s%.0fm", person ? "人 " : "", Radar.meters(t.bottom));
            pill(c, text, cx - hw, cy - hh - 10 * d, tint, zone == Radar.DANGER ? 0xFFFFFFFF : DARK);
        }
        line.setAlpha(255);
    }


    /**
     * 左上の小さなレーダー。要（ox, oy）が自分の車で、上が前。見つけたものを、向きとおおよその遠さで点にする。
     * 信号や標識が映る真ん中の上を隠さないように、左上に置く。
     */
    /**
     * 車線レーダー：上から見た3車線。下が自分の車、縦は距離（0〜50m、近いほど広く）。
     * 危険（赤）と注意（黄）の範囲は、ふだんは縁だけ。何かが入ったら塗る。
     */
    /**
     * ゲーム風の丸いレーダー。自分は真ん中より少し下で、上が進む向き。距離は、近いところを広く見せる。
     * 地図はまだ出さない（GPSと OpenStreetMap の地図を入れたら、この下に敷く）。
     */
    private void roundRadar(Canvas c, List<Tracker.Track> tracks) {
        float size = roundPlace.baseW * d, r = size / 2, cx = r, cy = r;
        float ox = cx, oy = cy + r * 0.38f, reach = r * 1.3f;
        boolean caution = false, danger = false;
        for (Tracker.Track t : tracks) {
            int z = Radar.zone(t);
            caution |= z == Radar.CAUTION;
            danger |= z == Radar.DANGER;
        }
        cell.setColor(0xDB0B1016);
        c.drawCircle(cx, cy, r - 2 * d, cell);
        int save = c.save();
        path.reset();
        path.addCircle(cx, cy, r - 4 * d, Path.Direction.CW);
        c.clipPath(path);
        boolean map = mapReady();
        if (map) drawMap(c, ox, oy, reach, tiles.paint);
        // カメラが見ている範囲（前の扇形）。
        path.reset();
        path.moveTo(ox, oy);
        oval.set(ox - reach, oy - reach, ox + reach, oy + reach);
        path.arcTo(oval, -90 - 24, 48);
        path.close();
        cell.setColor(CYAN);
        cell.setAlpha(26);
        c.drawPath(path, cell);
        // 距離の輪（10m・25m）。
        line.setColor(SUB);
        line.setAlpha(60);
        line.setStrokeWidth(1.2f * d);
        for (int m : map ? new int[] {25, 50} : new int[] {10, 25}) {
            float rr = map ? reach * m / MAP_REACH_M : reach * (float) Math.sqrt(m / Radar.MAX_M);
            c.drawCircle(ox, oy, rr, line);
            label.setTextSize(9 * d);
            label.setTextAlign(Paint.Align.LEFT);
            label.setColor(SUB);
            c.drawText(m + "m", ox + 3 * d, oy - rr - 2 * d, label);
        }
        // 見つけたもの。横は車線の幅 3.5m として、本当の向きに置く。
        for (Tracker.Track t : tracks) {
            float m = Radar.meters(t.bottom), lane = Radar.lane((t.left + t.right) / 2, t.bottom);
            if (m > Radar.MAX_M || Math.abs(lane) > 1.7f) continue;
            int zone = Radar.zone(lane, m);
            float sx = lane * 3.5f, dist = (float) Math.hypot(sx, m);
            float rr = map ? reach * dist / MAP_REACH_M
                    : reach * (float) Math.sqrt(Math.min(dist, Radar.MAX_M) / Radar.MAX_M);
            float ang = (float) Math.atan2(sx, m);
            float x = ox + rr * (float) Math.sin(ang), y = oy - rr * (float) Math.cos(ang), s = 5 * d;
            cell.setColor(zone == Radar.DANGER ? RED : zone == Radar.CAUTION ? YELLOW : INK);
            cell.setAlpha(zone == Radar.CLEAR ? 200 : 255);
            if (t.kind == Detection.VEHICLE) {
                oval.set(x - s, y - s * 1.5f, x + s, y + s * 1.5f);
                c.drawRoundRect(oval, 2.5f * d, 2.5f * d, cell);
            } else {
                c.drawCircle(x, y, s, cell);
            }
            if (zone == Radar.DANGER) {
                line.setColor(RED);
                line.setAlpha(255);
                line.setStrokeWidth(2 * d);
                c.drawCircle(x, y, s * 2.2f, line);
            }
        }
        c.restoreToCount(save);
        // 自分（矢印と、うすい光）。
        cell.setColor(CYAN);
        cell.setAlpha(40);
        c.drawCircle(ox, oy, 13 * d, cell);
        path.reset();
        path.moveTo(ox, oy - 10 * d);
        path.lineTo(ox + 8 * d, oy + 8 * d);
        path.lineTo(ox, oy + 4 * d);
        path.lineTo(ox - 8 * d, oy + 8 * d);
        path.close();
        cell.setColor(CYAN);
        cell.setAlpha(255);
        c.drawPath(path, cell);
        // わく。気をつけるときは黄、危ないときは赤。
        line.setColor(danger ? RED : caution ? YELLOW : INK);
        line.setAlpha(danger || caution ? 255 : 170);
        line.setStrokeWidth((danger || caution ? 4 : 3) * d);
        c.drawCircle(cx, cy, r - 3 * d, line);
        line.setAlpha(255);
        if (map) {
            // OpenStreetMap の決まり：地図を出すときは、出どころを書く。
            label.setTextSize(8 * d);
            label.setTextAlign(Paint.Align.CENTER);
            label.setColor(SUB);
            c.drawText("© OpenStreetMap", cx, cy + r - 10 * d, label);
        }
    }

    // ---- 宇宙のスキン ----

    /** 星の場所（決まった並び）。x, y は -1〜1、3つ目は大きさ。 */
    private static final float[] STARS = stars(46);
    private static final int VIOLET = 0xFF9B8CFF, NEBULA = 0xFF3B2A7A, SPACE_BG = 0xE6070616;

    private static float[] stars(int n) {
        float[] s = new float[n * 3];
        long seed = 20261203L;
        for (int i = 0; i < n; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float a = ((seed >>> 33) & 0xFFFF) / 65535f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float b = ((seed >>> 33) & 0xFFFF) / 65535f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float c = ((seed >>> 33) & 0xFFFF) / 65535f;
            s[i * 3] = a * 2 - 1;
            s[i * 3 + 1] = b * 2 - 1;
            s[i * 3 + 2] = c;
        }
        return s;
    }

    /**
     * 宇宙のスキンの丸いレーダー。背景は星空、距離の輪は軌道、車は輪のある惑星、人やバイクは光る星、
     * 自分は小さな宇宙船。走っている間は、星が速さに合わせてゆっくり後ろへ流れる。
     */
    private void spaceRadar(Canvas c, List<Tracker.Track> tracks) {
        float size = roundPlace.baseW * d, r = size / 2, cx = r, cy = r;
        float ox = cx, oy = cy + r * 0.38f, reach = r * 1.3f;
        boolean caution = false, danger = false;
        for (Tracker.Track t : tracks) {
            int z = Radar.zone(t);
            caution |= z == Radar.CAUTION;
            danger |= z == Radar.DANGER;
        }
        long now = android.os.SystemClock.uptimeMillis();
        // 外側のぼんやりした光。
        cell.setColor(VIOLET);
        cell.setAlpha(34);
        c.drawCircle(cx, cy, r, cell);
        cell.setColor(SPACE_BG);
        c.drawCircle(cx, cy, r - 3 * d, cell);
        int save = c.save();
        path.reset();
        path.addCircle(cx, cy, r - 4 * d, Path.Direction.CW);
        c.clipPath(path);
        // 星雲（2つの、うすい丸）。
        cell.setColor(NEBULA);
        cell.setAlpha(45);
        c.drawCircle(cx - r * 0.45f, cy - r * 0.35f, r * 0.55f, cell);
        cell.setColor(0xFF15365A);
        cell.setAlpha(40);
        c.drawCircle(cx + r * 0.5f, cy + r * 0.2f, r * 0.45f, cell);
        boolean map = mapReady();
        if (map) drawMap(c, ox, oy, reach, tiles.spacePaint);
        // 星。走っている間は、下へ流れる（速さに合わせて、最大でも1秒に半径の15%）。
        float drift = Float.isNaN(kmh) || kmh < 3 ? 0 : Math.min(kmh, 100) / 100f * 0.15f;
        float shift = drift == 0 ? 0 : (now % 100000) / 1000f * drift;
        for (int i = 0; i < STARS.length; i += 3) {
            float sy = STARS[i + 1] + shift * (0.5f + STARS[i + 2]);
            sy = ((sy + 1) % 2 + 2) % 2 - 1;
            float x = cx + STARS[i] * r, y = cy + sy * r, s = (0.6f + STARS[i + 2] * 1.2f) * d;
            cell.setColor(INK);
            cell.setAlpha(70 + Math.round(STARS[i + 2] * 150));
            c.drawCircle(x, y, s, cell);
        }
        // 見ている範囲（紫の光の帯）。
        path.reset();
        path.moveTo(ox, oy);
        oval.set(ox - reach, oy - reach, ox + reach, oy + reach);
        path.arcTo(oval, -90 - 24, 48);
        path.close();
        cell.setColor(VIOLET);
        cell.setAlpha(52);
        c.drawPath(path, cell);
        // 軌道（距離の輪）。
        line.setColor(VIOLET);
        line.setAlpha(110);
        line.setStrokeWidth(1.2f * d);
        line.setPathEffect(new android.graphics.DashPathEffect(new float[] {3 * d, 4 * d}, 0));
        for (int m : map ? new int[] {25, 50} : new int[] {10, 25}) {
            float rr = map ? reach * m / MAP_REACH_M : reach * (float) Math.sqrt(m / Radar.MAX_M);
            c.drawCircle(ox, oy, rr, line);
            label.setTextSize(9 * d);
            label.setTextAlign(Paint.Align.LEFT);
            label.setColor(VIOLET);
            c.drawText(m + "m", ox + 3 * d, oy - rr - 2 * d, label);
        }
        line.setPathEffect(null);
        // 見つけたもの。車は輪のある惑星、人とバイクは光る星。
        for (Tracker.Track t : tracks) {
            float m = Radar.meters(t.bottom), lane = Radar.lane((t.left + t.right) / 2, t.bottom);
            if (m > Radar.MAX_M || Math.abs(lane) > 1.7f) continue;
            int zone = Radar.zone(lane, m);
            float sx = lane * 3.5f, dist = (float) Math.hypot(sx, m);
            float rr = map ? reach * dist / MAP_REACH_M
                    : reach * (float) Math.sqrt(Math.min(dist, Radar.MAX_M) / Radar.MAX_M);
            float ang = (float) Math.atan2(sx, m);
            float x = ox + rr * (float) Math.sin(ang), y = oy - rr * (float) Math.cos(ang), s = 5 * d;
            int color = zone == Radar.DANGER ? RED : zone == Radar.CAUTION ? YELLOW : 0xFFC9C1FF;
            if (t.kind == Detection.VEHICLE) {
                cell.setColor(color);
                cell.setAlpha(255);
                c.drawCircle(x, y, s, cell);
                line.setColor(color);
                line.setAlpha(200);
                line.setStrokeWidth(1.4f * d);
                oval.set(x - s * 1.9f, y - s * 0.55f, x + s * 1.9f, y + s * 0.55f);
                c.drawOval(oval, line);
            } else {
                spark(c, x, y, s * 1.5f, color);
            }
            if (zone == Radar.DANGER) {
                line.setColor(RED);
                line.setAlpha(255);
                line.setStrokeWidth(2 * d);
                c.drawCircle(x, y, s * 2.4f, line);
            }
        }
        c.restoreToCount(save);
        // 自分：小さな宇宙船と、エンジンの光。
        cell.setColor(CYAN);
        cell.setAlpha(50);
        c.drawCircle(ox, oy + 9 * d, 5 * d, cell);
        path.reset();
        path.moveTo(ox, oy - 11 * d);
        path.cubicTo(ox + 5 * d, oy - 6 * d, ox + 5 * d, oy + 2 * d, ox + 4 * d, oy + 5 * d);
        path.lineTo(ox + 8 * d, oy + 9 * d);
        path.lineTo(ox, oy + 6 * d);
        path.lineTo(ox - 8 * d, oy + 9 * d);
        path.lineTo(ox - 4 * d, oy + 5 * d);
        path.cubicTo(ox - 5 * d, oy + 2 * d, ox - 5 * d, oy - 6 * d, ox, oy - 11 * d);
        path.close();
        cell.setColor(0xFFE6FAFF);
        cell.setAlpha(255);
        c.drawPath(path, cell);
        cell.setColor(CYAN);
        c.drawCircle(ox, oy - 3 * d, 2 * d, cell);
        // わく：紫の光と、細い水色の線。気をつけるときは黄・赤。
        int ring = danger ? RED : caution ? YELLOW : VIOLET;
        line.setColor(ring);
        line.setAlpha(danger || caution ? 255 : 200);
        line.setStrokeWidth((danger || caution ? 4 : 3) * d);
        c.drawCircle(cx, cy, r - 3 * d, line);
        line.setColor(CYAN);
        line.setAlpha(120);
        line.setStrokeWidth(1 * d);
        c.drawCircle(cx, cy, r - 6 * d, line);
        line.setAlpha(255);
        if (map) {
            label.setTextSize(8 * d);
            label.setTextAlign(Paint.Align.CENTER);
            label.setColor(SUB);
            c.drawText("© OpenStreetMap", cx, cy + r - 10 * d, label);
        }
        if (drift > 0) postInvalidateDelayed(100);
    }

    /** 4つの角の光る星。 */
    private void spark(Canvas c, float x, float y, float s, int color) {
        path.reset();
        path.moveTo(x, y - s);
        path.quadTo(x, y, x + s, y);
        path.quadTo(x, y, x, y + s);
        path.quadTo(x, y, x - s, y);
        path.quadTo(x, y, x, y - s);
        path.close();
        cell.setColor(color);
        cell.setAlpha(255);
        c.drawPath(path, cell);
    }

    /** 自分の位置 (ox, oy) を中心に、進む向きが上になるように地図を敷く。 */
    private void drawMap(Canvas c, float ox, float oy, float reach, Paint tilePaint) {
        int z = MapTiles.ZOOM;
        double k = reach / MAP_REACH_M * TileMath.metersPerPx(lat, z);
        double px = TileMath.px(lon, z), py = TileMath.py(lat, z);
        int save = c.save();
        c.translate(ox, oy);
        c.rotate(-bearing);
        int[] r = TileMath.range(lat, lon, z, MAP_REACH_M * 1.6);
        for (int ty = r[1]; ty <= r[3]; ty++) {
            for (int tx = r[0]; tx <= r[2]; tx++) {
                android.graphics.Bitmap b = tiles.get(tx, ty);
                if (b == null) continue;
                float l = (float) ((tx * TileMath.SIZE - px) * k), t = (float) ((ty * TileMath.SIZE - py) * k);
                float s = (float) (TileMath.SIZE * k);
                oval.set(l, t, l + s, t + s);
                c.drawBitmap(b, null, oval, tilePaint);
            }
        }
        c.restoreToCount(save);
    }

    private void radar(Canvas c, List<Tracker.Track> tracks, float x0, float y0, float k) {
        float pw = radarPlace.baseW * d * k, ph = radarPlace.baseH * d * k;
        oval.set(x0, y0, x0 + pw, y0 + ph);
        cell.setColor(GLASS);
        c.drawRoundRect(oval, 16 * d * k, 16 * d * k, cell);
        line.setColor(INK);
        line.setAlpha(30);
        line.setStrokeWidth(1 * d);
        c.drawRoundRect(oval, 16 * d * k, 16 * d * k, line);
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
        line.setColor(INK);
        line.setAlpha(90);
        line.setStrokeWidth(1.5f * d);
        for (float lane : new float[] {-1.5f, -0.5f, 0.5f, 1.5f}) {
            float x = cx + lane * laneW;
            for (float m = 0; m < Radar.MAX_M; m += 2.5f) c.drawLine(x, ly(m, base, top), x, ly(m + 1.3f, base, top), line);
        }
        // 距離の目盛りは、文字だけ（線は引かない）。
        label.setTextSize(9 * d * k);
        label.setTextAlign(Paint.Align.LEFT);
        label.setColor(SUB);
        for (int m : new int[] {10, 25}) {
            c.drawText(m + "m", x0 + 4 * d * k, ly(m, base, top) - 3 * d, label);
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
            cell.setColor(zone == Radar.DANGER ? RED : zone == Radar.CAUTION ? YELLOW : SUB);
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
    private boolean noticeShown() {
        return notice != null && SystemClock.elapsedRealtime() <= noticeUntil;
    }

    /** 知らせの帯。上の真ん中に、注意は黄、危険は赤で出す（デザイン案「注意」「危険」）。 */
    private void noticeBanner(Canvas c, float w, float h) {
        long now = SystemClock.elapsedRealtime();
        if (!noticeShown()) return;
        int color = noticeKind >= Notifier.DANGER ? RED : noticeKind == Notifier.CAUTION ? YELLOW : CYAN;
        String sub = noticeSub();
        label.setTextAlign(Paint.Align.LEFT);
        label.setTextSize(22 * d);
        float tw = label.measureText(notice);
        label.setTextSize(14 * d);
        float sw = sub == null ? 0 : label.measureText(sub);
        float icon = 26 * d, pad = 16 * d, gap = 14 * d;
        float bw = pad + icon + gap + Math.max(tw, sw) + pad + 6 * d, bh = sub == null ? 52 * d : 64 * d;
        float x = (w - bw) / 2, y = 14 * d;
        box.set(x, y, x + bw, y + bh);
        cell.setColor(0x59000000);
        c.drawRoundRect(box.left, box.top + 6 * d, box.right, box.bottom + 8 * d, 20 * d, 20 * d, cell);
        cell.setColor(color);
        c.drawRoundRect(box, 18 * d, 18 * d, cell);
        warnIcon(c, x + pad, y + bh / 2 - icon / 2, icon);
        float tx = x + pad + icon + gap;
        label.setColor(DARK);
        label.setTextSize(22 * d);
        if (sub == null) {
            c.drawText(notice, tx, y + bh / 2 + 8 * d, label);
        } else {
            c.drawText(notice, tx, y + 30 * d, label);
            label.setTextSize(14 * d);
            label.setAlpha(217);
            c.drawText(sub, tx, y + 52 * d, label);
            label.setAlpha(255);
        }
        postInvalidateDelayed(noticeUntil - now + 20);
    }

    /** 帯の2行目。車線のずれか、自分の車線でいちばん近いものの距離。分からなければ出さない。 */
    private String noticeSub() {
        if (notice.contains("車線") || notice.contains("寄って")) {
            if (Float.isNaN(laneOffset)) return null;
            return String.format(Locale.JAPAN, "覚えた車線から %.1f車線", Math.abs(laneOffset));
        }
        float near = Float.NaN;
        for (Tracker.Track t : tracker.confirmedNow()) {
            if (Radar.zone(t) == Radar.CLEAR) continue;
            float mm = Radar.meters(t.bottom);
            if (Float.isNaN(near) || mm < near) near = mm;
        }
        return Float.isNaN(near) ? null : String.format(Locale.JAPAN, "自分の車線・約%.0fm", near);
    }

    /** 三角に「!」の印（帯の色の上に、暗い線で描く）。 */
    private void warnIcon(Canvas c, float x, float y, float s) {
        line.setColor(DARK);
        line.setAlpha(255);
        line.setStrokeWidth(2.4f * d * s / (26 * d));
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        path.reset();
        path.moveTo(x + s * 0.5f, y + s * 0.12f);
        path.lineTo(x + s * 0.1f, y + s * 0.84f);
        path.lineTo(x + s * 0.9f, y + s * 0.84f);
        path.close();
        c.drawPath(path, line);
        c.drawLine(x + s * 0.5f, y + s * 0.42f, x + s * 0.5f, y + s * 0.6f, line);
        c.drawPoint(x + s * 0.5f, y + s * 0.73f, line);
        line.setStrokeCap(Paint.Cap.SQUARE);
        line.setStrokeJoin(Paint.Join.MITER);
    }


    /** 気をつける範囲に、何かいるか。 */
    private boolean anyCaution() {
        for (Tracker.Track t : tracker.confirmedNow()) if (Radar.zone(t) != Radar.CLEAR) return true;
        return false;
    }

    /** トムくんの顔の種類。AIが動いていなければ、理由があれば「お休み中」、なければ「起動中」。 */
    int tomState(boolean caution) {
        if (!aiOn) return aiReason == null || aiReason.isEmpty() ? TomFace.BOOT : TomFace.SLEEP;
        return caution ? TomFace.ALERT : TomFace.WATCH;
    }


    /** トムくんの窓（OverlayService が作る）。無ければ出さない。 */
    TomBubble tomOut;

    /** トムくんの窓に、今の顔と文を渡す。 */
    private void tomChip(int people, int bikes, int vehicles, boolean caution) {
        int state = tomState(caution);
        String main = state == TomFace.WATCH ? "見守り中" : state == TomFace.ALERT ? "気をつけて"
                : state == TomFace.SLEEP ? "お休み中" : "AI 起動中";
        StringBuilder sb = new StringBuilder();
        if (aiOn) {
            if (people > 0) sb.append("人 ").append(people);
            if (bikes > 0) sb.append(sb.length() > 0 ? "・" : "").append("バイク ").append(bikes);
            if (vehicles > 0) sb.append(sb.length() > 0 ? "・" : "").append("車 ").append(vehicles);
            if (stopped) sb.insert(0, sb.length() > 0 ? "停車中・" : "停車中");
        } else {
            sb.append(state == TomFace.SLEEP ? aiReason : "トムくんが目をさましています");
        }
        tomOut.update(state, main, sb.toString(), noticeShown());
    }

    private void watchChip(Canvas c, int people, int bikes, int vehicles) {
        String main = aiOn ? "AI 見守り中" : "AI 休み中";
        StringBuilder sb = new StringBuilder();
        if (aiOn) {
            if (people > 0) sb.append("人 ").append(people);
            if (bikes > 0) sb.append(sb.length() > 0 ? "・" : "").append("バイク ").append(bikes);
            if (vehicles > 0) sb.append(sb.length() > 0 ? "・" : "").append(people + bikes > 0 ? "車 " + vehicles : "前に車 " + vehicles + "台");
        }
        if (!aiOn) sb.append(aiReason == null || aiReason.isEmpty() ? "準備中" : aiReason);
        else if (stopped) sb.insert(0, sb.length() > 0 ? "停車中・" : "停車中");
        String sub = sb.toString();
        label.setTextAlign(Paint.Align.LEFT);
        label.setTextSize(15 * d);
        float mw = label.measureText(main), sw = sub.isEmpty() ? 0 : label.measureText(sub) + 10 * d;
        float cw = 16 * d + 9 * d + 10 * d + mw + sw + 16 * d, ch = 36 * d;
        float x = (counts.baseW * d - cw) / 2, y = (counts.baseH * d - ch) / 2;
        box.set(x, y, x + cw, y + ch);
        cell.setColor(GLASS);
        c.drawRoundRect(box, ch / 2, ch / 2, cell);
        line.setColor(INK);
        line.setAlpha(36);
        line.setStrokeWidth(1 * d);
        c.drawRoundRect(box, ch / 2, ch / 2, line);
        float dx = x + 16 * d + 4.5f * d, dy = y + ch / 2;
        cell.setColor(aiOn ? CYAN : SUB);
        cell.setAlpha(46);
        c.drawCircle(dx, dy, 8.5f * d, cell);
        cell.setAlpha(255);
        c.drawCircle(dx, dy, 4.5f * d, cell);
        float tx = x + 16 * d + 9 * d + 10 * d, ty = dy + 5.5f * d;
        label.setColor(INK);
        c.drawText(main, tx, ty, label);
        if (!sub.isEmpty()) {
            label.setColor(SUB);
            c.drawText(sub, tx + mw + 10 * d, ty, label);
        }
    }

    /** 丸い札（距離など）。左下の角を (x, bottom) に置く。 */
    private void pill(Canvas c, String text, float x, float bottom, int bg, int fg) {
        label.setTextAlign(Paint.Align.LEFT);
        label.setTextSize(14 * d);
        float tw = label.measureText(text), ph = 24 * d;
        box.set(x, bottom - ph, x + tw + 20 * d, bottom);
        cell.setColor(bg);
        c.drawRoundRect(box, ph / 2, ph / 2, cell);
        label.setColor(fg);
        c.drawText(text, x + 10 * d, bottom - 7 * d, label);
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
        // 何も入っていないときは描かない（デザイン案：色は危ないときだけ）。
        if (!hit) return;
        box.set(l, t, r, b);
        cell.setColor(color);
        cell.setAlpha(color == RED ? 90 : 72);
        c.drawRoundRect(box, 4 * d, 4 * d, cell);
        line.setColor(color);
        line.setAlpha(255);
        line.setStrokeWidth(1.5f * d);
        c.drawRoundRect(box, 4 * d, 4 * d, line);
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
