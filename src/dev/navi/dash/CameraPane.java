package dev.navi.dash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.Size;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.List;

/** 地図の場所に出すカメラの映像。下の地図を間違って押さないよう、ここへのタッチは受け止める。 */
class CameraPane extends FrameLayout implements TextureView.SurfaceTextureListener {
    interface Listener {
        void onSurface(SurfaceTexture texture);
        void onCabinSurface(SurfaceTexture texture);
        /** 大きく映すカメラや、小窓を変えた。 */
        void onView(boolean cabinMain, boolean small);
        /** トムくんがはっきり映り続けた。still は、そのときの映像全体。 */
        void onTom(Bitmap still);
        /** ダブルタップで、全画面と元の大きさを切り替える。 */
        void onDoubleTap();
        /** レーダーをダブルタップした。次のスキンにする。 */
        void onSkinNext();
        /** 知らせを出した（注意・危険・標識など）。録画のその場面を、Mac mini へ送る印にする。 */
        void onEvent(int kind);
        /** 車内のカメラが上下逆に付いていると分かった。向きを覚えて、録画も直す。 */
        void onCabinFlip(boolean flip);
        /** 止まっているときに、車の近くに人が来た。still は、そのときの映像全体。 */
        void onGuard(Bitmap still);
    }

    /** 映像の下に入る日時などの文字を、画面に出さないための割合。 */
    private static final float KEEP = 0.92f;

    private final TextureView video;
    private final TextView note;
    private final Listener listener;
    private Size size;
    private final CameraHud hud;

    // ---- 車内カメラ ----

    private static final int SMALL_W = 384, SMALL_H = 216, EDGE = 16, SWIPE = 80;
    /** 2台を使うのは単体版だけ。 */
    private final boolean dual;
    private TextureView cabin;
    private TextView cabinNote, label;
    private View border;
    private Size cabinSize;
    /** 車内のカメラを上下逆に取り付けたとき、180度回して見せる。AIと写真も同じ向きになる。 */
    private boolean cabinFlip;

    void setCabinFlip(boolean on) {
        cabinFlip = on;
        fit(cabin, cabinSize);
    }

    boolean cabinFlip() { return cabinFlip; }

    /** 手で向きを変えたら、自動では変えない。 */
    void stopUpright() { upright.stop(); }

    private final Upright upright = new Upright();
    private long uprightAt = -Upright.EVERY_MS;
    private String cabinMessage = "";
    private long cabinFrame = -1;
    private boolean cabinMain, small = true;
    private float downX, downY;
    private final TomFollow tom = new TomFollow();
    private boolean settled;
    private final Matrix cabinBase = new Matrix();
    private TomMark mark;
    private Bitmap catInput, still;

    /** これより長く新しい映像が届かなければ、止まったと知らせる。 */
    private static final long FROZEN_MS = 1500;
    private long lastFrame = -1, windowStart;
    /** HUDの数字は、読みやすいように2秒に1回だけ変える。 */
    private static final long STATS_MS = 2000;
    private long statsAt;
    private int frames;
    private String message = "";

    CameraPane(Context context, int hudMode, boolean dual, boolean cabinFirst, boolean smallFirst,
            Listener listener) {
        super(context);
        this.listener = listener;
        this.dual = dual;
        cabinMain = dual && cabinFirst;
        small = smallFirst;
        setBackgroundColor(Color.BLACK);
        setClickable(true);
        video = new TextureView(context);
        video.setSurfaceTextureListener(this);
        addView(video);
        hud = new CameraHud(context);
        loadWidgets();
        hud.mode = hudMode;
        addView(hud);
        note = new TextView(context);
        note.setTextColor(Color.WHITE);
        note.setTextSize(18);
        note.setGravity(Gravity.CENTER);
        addView(note);
        if (dual) addCabin(context);
    }

    private void addCabin(Context context) {
        cabin = new TextureView(context);
        cabin.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
                listener.onCabinSurface(t);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {
                fit(cabin, cabinSize);
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
                listener.onCabinSurface(null);
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {
                cabinFrame = SystemClock.elapsedRealtime();
                // 映像が届くたびに少しずつ動かす。
                follow(cabinFrame);
            }
        });
        addView(cabin);
        cabinNote = new TextView(context);
        cabinNote.setTextColor(Color.WHITE);
        cabinNote.setTextSize(14);
        cabinNote.setGravity(Gravity.CENTER);
        addView(cabinNote);
        mark = new TomMark(context);
        addView(mark);
        catInput = Bitmap.createBitmap(Detection.INPUT, Detection.INPUT, Bitmap.Config.ARGB_8888);
        border = new View(context);
        GradientDrawable line = new GradientDrawable();
        line.setStroke(2, 0xCCFFFFFF);
        border.setBackground(line);
        addView(border);
        label = new TextView(context);
        label.setTextColor(Color.WHITE);
        label.setTextSize(12);
        label.setBackgroundColor(0x99000000);
        label.setPadding(8, 2, 8, 2);
        addView(label);
        arrange();
    }

    /** 大きい映像と小窓を入れ替える。カメラは開き直さないので、録画は途切れない。 */
    private void arrange() {
        View big = cabinMain ? cabin : video, little = cabinMain ? video : cabin;
        place(big, false);
        place(little, true);
        place(cabinNote, !cabinMain);
        place(mark, !cabinMain);
        place(border, true);
        bringChildToFront(little);
        if (!cabinMain) {
            bringChildToFront(hud);
            bringChildToFront(note);
            bringChildToFront(little);
        }
        bringChildToFront(mark);
        bringChildToFront(cabinNote);
        bringChildToFront(border);
        bringChildToFront(label);
        // 隠すときも映像の出口は残し、録画を開き直さない。
        big.setAlpha(1f);
        little.setAlpha(small ? 1f : 0f);
        border.setVisibility(small ? VISIBLE : GONE);
        label.setVisibility(small ? VISIBLE : GONE);
        label.setText(cabinMain ? "前" : "車内");
        LayoutParams l = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.RIGHT);
        l.setMargins(0, 0, EDGE, EDGE);
        label.setLayoutParams(l);
        hud.setVisibility(cabinMain ? GONE : VISIBLE);
        mark.setVisibility(cabinMain || small ? VISIBLE : GONE);
        note.setVisibility(!cabinMain && note.length() > 0 ? VISIBLE : GONE);
        cabinNote.setVisibility(cabinNote.length() > 0 && (cabinMain || small) ? VISIBLE : GONE);
    }

    private void place(View v, boolean little) {
        LayoutParams p = little
                ? new LayoutParams(SMALL_W, SMALL_H, Gravity.BOTTOM | Gravity.RIGHT)
                : new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        if (little) p.setMargins(0, 0, EDGE, EDGE);
        v.setLayoutParams(p);
    }

    /** 左右のスワイプで前と車内を切り替え、上下のスワイプで小窓を出し入れする。小窓を押しても切り替わる。 */
    private final GestureDetector taps = new GestureDetector(getContext(),
            new GestureDetector.SimpleOnGestureListener() {
        @Override public boolean onDown(MotionEvent e) { return true; }
        @Override public boolean onDoubleTap(MotionEvent e) {
            listener.onDoubleTap();
            return true;
        }
        /** 2回目を待ってから、小窓を押したときだけ入れ替える。 */
        @Override public boolean onSingleTapConfirmed(MotionEvent e) {
            if (dual && small && e.getX() > getWidth() - SMALL_W - EDGE
                    && e.getY() > getHeight() - SMALL_H - EDGE) {
                cabinMain = !cabinMain;
                hud.tracker.clear();
                arrange();
                listener.onView(cabinMain, small);
            }
            return true;
        }
    });

    /** 浮かぶ部品を動かしている間は、映像の操作（スワイプ・ダブルタップ）にしない。 */
    private WidgetPlace held;
    private boolean heldMoved, heldScaling;
    private float heldLastX, heldLastY;
    private long heldDownAt;
    /** 2本指の間の長さと、真ん中（前の動き）。 */
    private float pinchDist, pinchX, pinchY;

    private android.content.SharedPreferences prefs() {
        return getContext().getSharedPreferences("dash", Context.MODE_PRIVATE);
    }

    private void loadWidgets() {
        android.content.SharedPreferences p = prefs();
        for (WidgetPlace w : hud.widgets) {
            w.x = p.getFloat("w_" + w.key + "_x", -1);
            w.y = p.getFloat("w_" + w.key + "_y", -1);
            w.scale = p.getFloat("w_" + w.key + "_s", 1);
        }
        hud.radarFull = p.getBoolean("radarFull", false);
    }

    private void saveWidget(WidgetPlace w) {
        prefs().edit().putFloat("w_" + w.key + "_x", w.x).putFloat("w_" + w.key + "_y", w.y)
                .putFloat("w_" + w.key + "_s", w.scale).putBoolean("radarFull", hud.radarFull).apply();
    }

    /**
     * 浮かぶ部品の上：1本指で動かす、2本指で大きさを変える。動かさずに長押しすると、
     * レーダーは道に範囲を重ねるかを切り替え、ほかの部品は最初の場所と大きさに戻る。
     */
    private static float spread(MotionEvent e) {
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    private boolean widgetTouch(MotionEvent e) {
        int act = e.getActionMasked();
        float w = hud.getWidth(), h = hud.getHeight(), m = hud.margin(), d = hud.density();
        // 部品が自分の窓にあるときは、そちらで動かす。
        if (!hud.floats.isEmpty()) return false;
        if (act == MotionEvent.ACTION_DOWN) {
            held = null;
            if (hud.mode != CameraHud.FULL) return false;
            for (WidgetPlace p : hud.widgets) {
                if (p == hud.stats && !hud.showStats) continue;
                // 今の見た目で使っていないレーダーには触れない。
                if ((p == hud.radarPlace || p == hud.roundPlace) && p != hud.radarNow()) continue;
                if (p == hud.counts && hud.skin != CameraHud.SKIN_STANDARD) continue;
                if (p.hit(e.getX(), e.getY(), w, h, m, d)) { held = p; break; }
            }
            if (held == null) return false;
            heldMoved = false;
            heldScaling = false;
            heldLastX = e.getX();
            heldLastY = e.getY();
            heldDownAt = SystemClock.uptimeMillis();
            return true;
        }
        if (held == null) return false;
        if (act == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2) {
            // 2本目の指は、部品の外に置いてもよい（小さい部品でもつまめるように）。
            heldScaling = true;
            heldMoved = true;
            pinchDist = spread(e);
            pinchX = (e.getX(0) + e.getX(1)) / 2;
            pinchY = (e.getY(0) + e.getY(1)) / 2;
            return true;
        }
        if (act == MotionEvent.ACTION_MOVE && e.getPointerCount() >= 2 && heldScaling) {
            // 指の真ん中を基準に大きさを変え、2本指のまま動かせば部品も一緒に動く。
            float dist = spread(e), fx = (e.getX(0) + e.getX(1)) / 2, fy = (e.getY(0) + e.getY(1)) / 2;
            if (pinchDist > 24 * d && dist > 24 * d) {
                float f = dist / pinchDist;
                if (Math.abs(f - 1) > 0.004f) {
                    held.zoomAt(f, fx, fy, w, h, m, d);
                    pinchDist = dist;
                }
            } else {
                pinchDist = dist;
            }
            held.move(fx - pinchX, fy - pinchY, w, h, m, d);
            pinchX = fx;
            pinchY = fy;
            hud.invalidate();
            return true;
        }
        if (act == MotionEvent.ACTION_POINTER_UP) {
            // 1本だけ残ったら、その指で続けて動かせるようにする（離した瞬間に跳ばないように）。
            int keep = e.getActionIndex() == 0 ? 1 : 0;
            if (e.getPointerCount() == 2) {
                heldScaling = false;
                heldLastX = e.getX(keep);
                heldLastY = e.getY(keep);
            }
            return true;
        }
        if (act == MotionEvent.ACTION_MOVE && e.getPointerCount() == 1 && !heldScaling) {
            float dx = e.getX() - heldLastX, dy = e.getY() - heldLastY;
            if (heldMoved || Math.hypot(dx, dy) > 8 * d) {
                heldMoved = true;
                held.move(dx, dy, w, h, m, d);
                heldLastX = e.getX();
                heldLastY = e.getY();
                hud.invalidate();
            }
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            // レーダーをダブルタップすると、見た目（スキン）を順に切り替える（所長の希望、2026-12-03）。
            if (!heldMoved && act == MotionEvent.ACTION_UP && held == hud.radarNow()
                    && SystemClock.uptimeMillis() - heldDownAt < 300) {
                long now = SystemClock.uptimeMillis();
                if (now - radarTapAt < 350) {
                    radarTapAt = 0;
                    listener.onSkinNext();
                } else {
                    radarTapAt = now;
                }
            }
            if (!heldMoved && act == MotionEvent.ACTION_UP && SystemClock.uptimeMillis() - heldDownAt > 600) {
                if (held == hud.radarNow()) {
                    hud.radarFull = !hud.radarFull;
                    Health.event("RADAR full=" + hud.radarFull);
                } else {
                    held.reset();
                }
            }
            if (heldMoved) held.settle(w, h, m, d);
            saveWidget(held);
            held = null;
            hud.invalidate();
        }
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (widgetTouch(e)) return true;
        taps.onTouchEvent(e);
        if (!dual) return true;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            float dx = e.getX() - downX, dy = e.getY() - downY;
            if (Math.abs(dx) > SWIPE && Math.abs(dx) > Math.abs(dy)) cabinMain = !cabinMain;
            else if (Math.abs(dy) > SWIPE) small = dy < 0;
            else return true;
            hud.tracker.clear();
            arrange();
            listener.onView(cabinMain, small);
        }
        return true;
    }

    void setCabinState(Size size, String message) {
        if (!dual) return;
        cabinSize = size;
        cabinMessage = message;
        cabinFrame = -1;
        cabinNote.setText(message.isEmpty() ? "" : "車内: " + message);
        arrange();
        fit(cabin, size);
    }

    String viewState() {
        return !dual ? "road" : (cabinMain ? "cabin" : "road") + (small ? "+small" : "")
                + " cabinFrameAgo=" + (cabinFrame < 0 ? -1 : SystemClock.elapsedRealtime() - cabinFrame);
    }

    /** 設定の画面で選んだ表示に変える。映像を押しても変わらない（間違って消さないため）。 */
    /** 車線のはみ出しの知らせ（補助）。設定で切れる。 */
    private final LaneWatch lane = new LaneWatch();
    private Beeper beeper;
    private boolean laneOn = true;
    private final int[] laneRow = new int[RAW_W];
    private final int[][] laneRows = new int[LaneWatch.ROWS.length][];
    private final Stillness stillness = new Stillness();

    void setLaneWarn(boolean on) { laneOn = on; }

    /** 知らせの係（V2）。音・声・画面の短い文字。 */
    private Notifier notifier;
    private Speaker speaker;
    private final Approach approach = new Approach();
    private boolean approachOn = true;
    private final int[] apIds = new int[32];
    private final float[] apX = new float[32], apB = new float[32];

    void setApproachWarn(boolean on) { approachOn = on; }
    void setVoice(boolean on) { notifier().voiceOn = on; }
    void setShowStats(boolean on) { hud.showStats = on; hud.invalidate(); }

    /**
     * カメラの上の部品を、それぞれ自分の窓にして、画面のどこへでも動かせるようにする（2026-12-03）。
     * camX, camY, camW, camH は、カメラの窓の場所と大きさ。最初は、今までカメラの中にあった場所に出す。
     */
    void attachFloats(android.view.WindowManager windows, int camX, int camY, int camW, int camH) {
        final android.content.SharedPreferences p = prefs();
        final float m = hud.margin(), d = hud.density();
        WidgetFloat.Owner owner = new WidgetFloat.Owner() {
            @Override public void paint(android.graphics.Canvas c, WidgetPlace w) { hud.paintWidget(c, w); }
            @Override public void longPress(WidgetPlace w) {
                if (w == hud.radarNow()) {
                    hud.radarFull = !hud.radarFull;
                    Health.event("RADAR full=" + hud.radarFull);
                    saveWidget(w);
                } else {
                    w.reset();
                    saveWidget(w);
                    WidgetFloat f = hud.floats.get(w);
                    if (f != null) f.reset(camX + Math.round(w.ox(camW, m, d)), camY + Math.round(w.oy(camH, m, d)));
                }
                hud.invalidate();
            }
            @Override public void doubleTap(WidgetPlace w) {
                if (w == hud.radarNow()) listener.onSkinNext();
            }
            @Override public void scaled(WidgetPlace w) { saveWidget(w); }
        };
        for (WidgetPlace w : hud.widgets) {
            if (hud.floats.containsKey(w)) continue;
            WidgetFloat f = new WidgetFloat(getContext(), w, owner, windows, p,
                    camX + Math.round(w.ox(camW, m, d)), camY + Math.round(w.oy(camH, m, d)));
            f.attach();
            hud.floats.put(w, f);
        }
        hud.invalidate();
    }

    private void detachFloats() {
        for (WidgetFloat f : hud.floats.values()) f.detach();
        hud.floats.clear();
        if (hud.tomOut != null) hud.tomOut.detach();
        hud.tomOut = null;
    }

    /** 止まっていると見ているか（大きい録画を送ってよいかに使う）。 */
    boolean stopped() { return hud.stopped; }

    void setTom(TomBubble tom) {
        hud.tomOut = tom;
        hud.invalidate();
    }

    void setHudSkin(int skin) {
        hud.skin = skin;
        if (skin != CameraHud.SKIN_STANDARD && hud.tiles == null) {
            hud.tiles = new MapTiles(getContext(), new MapTiles.Listener() {
                @Override public void onTile() { hud.invalidate(); }
            });
        }
        hud.invalidate();
    }

    /** GPSの位置。速さが分かる間だけ、向きも変える（止まると向きがふらつくため）。 */
    void setPosition(double lat, double lon, float bearing, boolean moving) {
        hud.lat = lat;
        hud.lon = lon;
        if (moving) hud.bearing = bearing;
        hud.invalidate();
    }

    /** 高速道路の最高速度。kmh が 0 なら消す。 */
    void setLimit(int kmh, boolean assumed) {
        hud.limitKmh = kmh;
        hud.limitAssumed = assumed;
        hud.invalidate();
    }

    void clearPosition() {
        hud.lat = Double.NaN;
        hud.invalidate();
    }
    void setLayerAlpha(int a) { hud.layerAlpha = a; hud.invalidate(); }

    private Notifier notifier() {
        if (notifier != null) return notifier;
        if (beeper == null) beeper = new Beeper(new android.os.Handler(android.os.Looper.getMainLooper()));
        if (speaker == null) speaker = new Speaker(getContext());
        notifier = new Notifier(new Notifier.Out() {
            @Override public void beep(int count) { beeper.play(count); }
            @Override public void say(String text) { speaker.say(text); }
            @Override public void hush() { speaker.hush(); }
            @Override public boolean speaking() { return speaker.speaking(); }
            @Override public boolean inCall() { return speaker.inCall(); }
            @Override public void show(String text, int kind) {
                hud.notice = text;
                hud.noticeKind = kind;
                hud.noticeUntil = SystemClock.elapsedRealtime() + Notifier.SHOW_MS;
                hud.invalidate();
                Health.event("NOTICE kind=" + kind + " " + text);
                listener.onEvent(kind);
            }
        });
        return notifier;
    }

    /** 前の車や人に、急に近づいていないかを見る。 */
    private final Guard guard = new Guard();
    private final int[] gKinds = new int[32];
    private final float[] gMeters = new float[32], gLanes = new float[32];

    /** 止まっているときの見張り。近くに人が来たら、声で知らせて、映像を残す。 */
    private void checkGuard() {
        java.util.List<Tracker.Track> list = hud.tracker.confirmedNow();
        int n = 0;
        for (Tracker.Track t : list) {
            if (n == gKinds.length) break;
            gKinds[n] = t.kind;
            gMeters[n] = Radar.meters(t.bottom);
            gLanes[n] = Radar.lane((t.left + t.right) / 2, t.bottom);
            n++;
        }
        long now = SystemClock.elapsedRealtime();
        if (!guard.step(hud.stopped, gKinds, gMeters, gLanes, n, now)) return;
        Health.event(String.format(java.util.Locale.US, "GUARD person m=%.1f", guard.lastMeters));
        notifier().post(Notifier.SIGN, "guard", "車の近くに人がいます", now);
        // 前の映像を1枚（1分に1回までなので、その都度作る）。
        Bitmap front = video.isAvailable() ? video.getBitmap(960, 540) : null;
        listener.onGuard(front);
        if (front != null) front.recycle();
    }

    private void checkApproach(long at) {
        if (!approachOn) return;
        // 2.15.1：止まっているときは、前への接近を知らせない（コンビニの駐車場で、店の中の人や光に「前に近づいています」と
        // 鳴っていた、2026-12-04 19:07）。止まっているときに近くへ来た人は、見張り（guard）が知らせる。
        if (hud.stopped) return;
        java.util.List<Tracker.Track> list = hud.tracker.confirmedNow();
        int n = 0;
        for (Tracker.Track t : list) {
            if (n == apIds.length) break;
            apIds[n] = t.id;
            apX[n] = (t.left + t.right) / 2;
            apB[n] = t.bottom;
            n++;
        }
        int level = approach.step(apIds, apX, apB, n, at);
        if (level == Alarm.DANGER) notifier().post(Notifier.DANGER, "front", "前に近づいています", SystemClock.elapsedRealtime());
        else if (level == Alarm.WARNING) notifier().post(Notifier.CAUTION, "front", "前との間が詰まっています", SystemClock.elapsedRealtime());
        if (level > 0) Health.event("APPROACH level=" + level + " ttc=" + approach.lastTtc);
    }

    /** 見つけたものの記録（録画に重ねるため）。前のカメラだけ。 */
    private Trace trace;
    void setTrace(Trace t) { trace = t; }

    /** ウインカーの音（試し）。鳴っている間と、その後3秒は、はみ出しの音を鳴らさない。 */
    private BlinkerMic blinker;
    void setBlinker(BlinkerMic b) { blinker = b; }

    /** 前のカメラの映像（raw）から、車線を調べる行を、幅480・高さ270の位置に直して取り出す。 */
    private final int[][] band = new int[Stillness.ROWS][];
    private long bandAt = -Stillness.GAP_MS;

    /** 映像全体を幅480・高さ270に直したときの y の行を、画面の映像から取る（灰色）。見えない行は null。 */
    private int[] sampleRow(int y270, int[] out, float vw, float vh) {
        float yv = y270 / 270f * frameH - frameTop;
        int yr = Math.round(yv * RAW_H / vh);
        if (yr < 0 || yr >= RAW_H) return null;
        raw.getPixels(laneRow, 0, RAW_W, 0, yr, RAW_W, 1);
        if (out == null) out = new int[LaneWatch.W];
        for (int x = 0; x < LaneWatch.W; x++) {
            float xv = x / (float) LaneWatch.W * frameW - (frameW - vw) / 2;
            int xr = Math.round(xv * RAW_W / vw);
            if (xr < 0 || xr >= RAW_W) { out[x] = 0; continue; }
            out[x] = LaneWatch.gray(laneRow[xr]);
        }
        return out;
    }

    private void checkLane(long now) {
        if (!laneOn || frameW <= 0 || frameH <= 0) return;
        float vw = video.getWidth(), vh = video.getHeight();
        if (vw <= 0 || vh <= 0) return;
        for (int i = 0; i < LaneWatch.ROWS.length; i++) {
            laneRows[i] = sampleRow(LaneWatch.ROWS[i], laneRows[i], vw, vh);
        }
        // 止まっているかを見る帯（建物や電柱のあたり）。1秒に1回だけ取る。
        if (now - bandAt >= Stillness.GAP_MS) {
            bandAt = now;
            for (int i = 0; i < Stillness.ROWS; i++) {
                band[i] = sampleRow(Stillness.Y0 + i * Stillness.YSTEP, band[i], vw, vh);
            }
        }
        // 見つけた車や人の真下では、線を探さない（前の車の下の光を線と見ないため）。枠は録画全体の割合に直す。
        for (Tracker.Track t : hud.tracker.confirmedNow()) {
            LaneWatch.mask(laneRows, Radar.frameX(t.left), Radar.frameY(t.top), Radar.frameX(t.right), Radar.frameY(t.bottom));
        }
        int level = lane.step(laneRows);
        // 止まっているときは、車線の知らせを出さない（駐車場のフェンスを車線と見て鳴ったため、2026-12-03）。
        // GPSの速さが分かれば、そちらを使う。
        boolean still = stillness.step(band, now);
        // 動き出して10秒たつまでは、知らせを出さない（駐車場の中や、雨粒で一瞬動いたと見えたとき）。
        boolean hold = !stillness.settled(now);
        // 曲がっている間と直後は鳴らさず、曲がった先の道の車線を覚え直す。
        boolean turning = stillness.turning(now);
        if (turning) {
            lane.forget();
            hold = true;
        }
        if (!Float.isNaN(hud.kmh)) {
            still = hud.kmh < 3;
            hold = hud.kmh < 10;
        }
        if (still != hud.stopped) Health.event("STILL " + (still ? "stopped" : "moving") + String.format(java.util.Locale.US, " ratio=%.2f", stillness.lastRatio));
        hud.stopped = still;
        // HUDに、覚えた車線と今見えている線を渡す（映像の表示の割合に直す）。
        float sx = frameW / LaneWatch.W, off = (frameW - vw) / 2;
        hud.laneRefY = (LaneWatch.REF_ROW * frameH - frameTop) / vh;
        hud.laneSlope = 2.2f * sx / (frameH / 270f) * vh / vw;
        hud.memLeft = (lane.left() * sx - off) / vw;
        hud.memRight = (lane.right() * sx - off) / vw;
        hud.seeLeft = Float.isNaN(lane.seenLeft) ? Float.NaN : (lane.seenLeft * sx - off) / vw;
        hud.seeRight = Float.isNaN(lane.seenRight) ? Float.NaN : (lane.seenRight * sx - off) / vw;
        hud.laneOffset = lane.offset();
        // 2.15 の直し（東京の湾岸の高架、2026-12-04）：カーブや合流では片方の線が見えなくなり、残った線だけで「寄っている」と
        // 思い違いをしていた（8件ほぼすべて）。左右の線がどちらも見えているときだけ知らせる。
        boolean bothLines = !Float.isNaN(lane.seenLeft) && !Float.isNaN(lane.seenRight);
        boolean quiet = still || hold || !bothLines || (blinker != null && blinker.active(now));
        int shown = quiet ? 0 : level;
        if (shown != hud.laneLevel) {
            if (shown > 0 || hud.laneLevel > 0) Health.event("LANE level=" + level + (still ? " quiet (stopped)" : hold ? " quiet (starting)" : !bothLines ? " quiet (one line)" : quiet ? " quiet (blinker)" : "")
                    + (hud.radarFull ? "" : " (radar small)"));
            if (trace != null && shown > 0) trace.lane(System.currentTimeMillis(), shown);
        }
        hud.laneLevel = shown;
        if (shown > 0) hud.laneAt = now;
        if (hud.radarFull) hud.invalidate();
        // はみ出しの知らせは、道に範囲を重ねている（レーダーの全画面）ときだけ出す。所長の決定（2026-12-03）。
        if (shown == 0 || !hud.radarFull) return;
        notifier().post(Notifier.CAUTION, "lane",
                laneText(shown >= Alarm.WARNING, hud.laneOffset), now);
    }

    /** 寄った向きが分かれば「右に寄っています」のように言う（デザイン案「車線の記憶」）。 */
    static String laneText(boolean over, float offset) {
        if (Float.isNaN(offset) || offset == 0) return over ? "車線をはみ出しています" : "車線に寄っています";
        String side = offset > 0 ? "右" : "左";
        return over ? side + "にはみ出しています" : side + "に寄っています";
    }

    void setHud(int mode) {
        hud.mode = mode;
        hud.invalidate();
    }

    void setState(Size size, String message) {
        this.size = size;
        this.message = message;
        lastFrame = -1;
        windowStart = SystemClock.elapsedRealtime();
        statsAt = windowStart;
        frames = 0;
        hud.fps = -1;
        showNote(message);
        fit();
    }

    private void showNote(String text) {
        if (!text.contentEquals(note.getText())) note.setText(text);
        note.setVisibility(text.isEmpty() || cabinMain ? View.GONE : View.VISIBLE);
    }

    /** 1秒に2回呼ぶ。止まった映像を、今の映像だと思わせない。 */
    // ---- AI ----

    private static final long AI_POLL_MS = 50, AI_STALE_MS = Tracker.LOST_MS;
    private static final int RAW_W = 720, RAW_H = 1280;
    /** 向きを直す前の映像。画面の部品の中では、縦長で届く。 */
    private final Bitmap raw = Bitmap.createBitmap(RAW_W, RAW_H, Bitmap.Config.ARGB_8888);
    private final Bitmap objects = Bitmap.createBitmap(
            Detection.INPUT, Detection.INPUT, Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(objects);
    private final Bitmap signals = Bitmap.createBitmap(
            SignalDecoder.INPUT, SignalDecoder.INPUT, Bitmap.Config.ARGB_8888);
    private final Canvas signalCanvas = new Canvas(signals);
    private final SignalLog signalLog = new SignalLog();
    private boolean rightNext;
    /** 画面の中での、映像全体の大きさ。上はそろい、左右と下は枠からはみ出すことがある。 */
    private float frameW, frameH;
    private long radarTapAt;
    /** 画面の上端より上に隠れている映像の高さ（映像の画素）。 */
    private float frameTop;
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix toInput = new Matrix();
    private Detector detector;
    private AiPace pace = new AiPace();
    private boolean aiAllowed, aiFailed, live;
    private long aiAt = -1;
    private final Runnable look = new Runnable() {
        @Override public void run() {
            if (detector == null) return;
            if (detector.ready() && pace.due(SystemClock.elapsedRealtime())) {
                long at = SystemClock.elapsedRealtime();
                boolean road = live && video.isAvailable() && lastFrame >= 0 && !cabinMain;
                boolean inside = dual && cabin.isAvailable() && cabinFrame >= 0
                        && at - cabinFrame < FROZEN_MS;
                // 車内のカメラの向きは、開いてから数回だけ、3秒おきに調べる。
                if (inside && !upright.done() && at - uprightAt >= Upright.EVERY_MS) {
                    uprightAt = at;
                    drawCat();
                    detector.submitUpright(catInput, at);
                // 運転の補助を優先し、猫は車内を大きく映すときだけ探す。前のAIの回数は減らさない。
                } else if (inside && cabinMain) {
                    drawCat();
                    detector.submitCat(catInput, at);
                } else if (road) {
                    video.getBitmap(raw);
                    checkLane(at);
                    if (pace.signalTurn() && frameW > 0) {
                    drawSignals();
                    detector.submitSignals(signals, at);
                } else {
                    // 左と右を交互に調べる。新しいものを確かめるときだけ、同じ側をもう1回調べる。
                    if (!hud.tracker.again()) rightNext = !rightNext;
                    Region region = rightNext ? Region.RIGHT : Region.LEFT;
                    drawObjects(region);
                    detector.submitObjects(objects, at, region);
                    }
                }
            }
            postDelayed(this, AI_POLL_MS);
        }
    };

    /** 拡大する前の車内の映像全体（枠に合わせて切れた部分は除く）を、320×320にする。 */
    private void drawCat() {
        cabin.getBitmap(raw);
        float vw = cabin.getWidth(), vh = cabin.getHeight();
        toInput.setScale(vw / RAW_W, vh / RAW_H);
        toInput.postConcat(cabinBase);
        toInput.postScale(Detection.INPUT / vw, Detection.INPUT / vh);
        Canvas c = new Canvas(catInput);
        c.drawColor(Color.BLACK);
        c.drawBitmap(raw, toInput, smooth);
    }

    /** 残す場面の写真。drawCat で取り込んだ映像を、16:9で描く。 */
    private Bitmap still() {
        if (still == null) still = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888);
        float vw = cabin.getWidth(), vh = cabin.getHeight();
        Matrix m = new Matrix();
        m.setScale(vw / RAW_W, vh / RAW_H);
        m.postConcat(cabinBase);
        m.postScale(960 / vw, 540 / vh);
        new Canvas(still).drawBitmap(raw, m, smooth);
        return still;
    }

    /** 追っている位置と拡大を、車内の映像と枠に反映する。 */
    private void follow(long now) {
        if (!dual) return;
        tom.move(now);
        // 追っていないときは、毎コマ描き直さない（描画の負荷で熱くなるため）。
        boolean still = tom.cat() == null && Math.abs(tom.zoom() - 1) < 0.002f;
        if (still && settled) return;
        settled = still;
        float vw = cabin.getWidth(), vh = cabin.getHeight();
        Matrix m = new Matrix(cabinBase);
        m.postScale(tom.zoom(), tom.zoom());
        m.postTranslate(tom.shiftX(vw), tom.shiftY(vh));
        cabin.setTransform(m);
        cabin.invalidate();
        mark.set(tom.cat(), tom.zoom(), tom.shiftX(mark.getWidth()), tom.shiftY(mark.getHeight()));
    }

    /** 画面に出ている形と同じ向きにして、調べる範囲だけを切り出す。遠くの人のため、先に縮めない。 */
    private void drawObjects(Region region) {
        float vw = video.getWidth(), vh = video.getHeight();
        toInput.setScale(vw / RAW_W, vh / RAW_H);
        toInput.postConcat(video.getTransform(null));
        toInput.postTranslate(-region.left * vw, -region.top * vh);
        toInput.postScale(Detection.INPUT / (region.width() * vw),
                Detection.INPUT / (region.height() * vh));
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(raw, toInput, smooth);
    }

    /** Macで確かめたときと同じ、映像全体の中央（幅も高さも3分の2、上端から）を使う。余白は114の灰色。 */
    private void drawSignals() {
        float k = SignalDecoder.INPUT / (frameW * 2 / 3);
        toInput.setScale((float) video.getWidth() / RAW_W, (float) video.getHeight() / RAW_H);
        toInput.postConcat(video.getTransform(null));
        toInput.postTranslate(-((video.getWidth() - frameW) / 2 + frameW / 6), frameTop);
        toInput.postScale(k, k);
        signalCanvas.drawColor(0xFF727272);
        signalCanvas.save();
        signalCanvas.clipRect(0, 0, SignalDecoder.INPUT, frameH * 2 / 3 * k);
        signalCanvas.drawBitmap(raw, toInput, smooth);
        signalCanvas.restore();
    }

    /** AIを止めている理由を、札に出す。 */
    void setAiReason(String reason) { hud.aiReason = aiFailed ? "止まりました" : reason; }

    /** 熱やメモリが厳しいときは false にする。録画を優先して、AIを止める。 */
    void allowAi(boolean allowed) {
        aiAllowed = allowed && hud.mode == CameraHud.FULL && !aiFailed;
        if (aiAllowed && detector == null) {
            pace = new AiPace();
            detector = new Detector(getContext(), new Detector.Listener() {
                @Override public void onResult(List<Detection> found, long at, Region region) {
                    if (!pace.finished(at, SystemClock.elapsedRealtime())) {
                        onFailed();
                        return;
                    }
                    aiAt = at;
                    lastFound = found.size();
                    hud.tracker.update(found, at, region);
                    if (trace != null) trace.objects(System.currentTimeMillis(), hud.tracker.confirmedNow());
                    checkApproach(at);
                    checkGuard();
                    hud.aiOn = live;
                    hud.invalidate();
                }
                @Override public void onSignals(List<SignalDecoder.Signal> found, long at) {
                    // 画面には出さず、正しいかを後で確かめるために、種類と数だけをログに残す。
                    long now = SystemClock.elapsedRealtime();
                    pace.rest(at, now);
                    String line = signalLog.next(found, now);
                    if (line != null) Health.event("SIGNAL " + line + " ms=" + (now - at));
                }
                @Override public void onUpright(float margin, long at) {
                    pace.rest(at, SystemClock.elapsedRealtime());
                    upright.add(margin);
                    if (!upright.done()) return;
                    Health.event("CABIN upright sure=" + upright.sure() + " flip=" + upright.shouldFlip());
                    if (upright.shouldFlip()) {
                        setCabinFlip(!cabinFlip);
                        listener.onCabinFlip(cabinFlip);
                    }
                }
                @Override public void onCat(Detection cat, long at) {
                    long now = SystemClock.elapsedRealtime();
                    if (!pace.finished(at, now)) {
                        onFailed();
                        return;
                    }
                    if (tom.found(cat, now)) listener.onTom(still());
                }
                @Override public void onFailed() {
                    aiFailed = true;
                    release();
                }
            });
            post(look);
        } else if (!aiAllowed) {
            release();
        }
    }

    /** 直前の1回でAIが見つけた数。枠が出ないときに、AIと追跡のどちらかを後で調べる。 */
    private int lastFound = -1;

    String aiState() {
        return (aiFailed ? "stopped" : detector == null ? "off" : "on") + " aiMs=" + pace.lastMs()
                + " found=" + lastFound + " shown=" + hud.tracker.visible(SystemClock.elapsedRealtime()).size();
    }

    /** AIを止めて、使っていたメモリを返す。 */
    void release() {
        detachFloats();
        if (hud.tiles != null) hud.tiles.close();
        if (beeper != null) {
            beeper.release();
            beeper = null;
        }
        if (speaker != null) {
            speaker.release();
            speaker = null;
        }
        notifier = null;
        removeCallbacks(look);
        if (detector != null) detector.close();
        detector = null;
        aiAt = -1;
        hud.aiOn = false;
        hud.tracker.clear();
        hud.invalidate();
        tom.clear();
    }

    void tick(float kmh, boolean recording, int freeMb) {
        long now = SystemClock.elapsedRealtime();
        if (trace != null) trace.flush();
        if (now - statsAt >= STATS_MS) {
            hud.fps = Math.round(frames * 1000f / (now - statsAt));
            frames = 0;
            statsAt = now;
            hud.freeMb = freeMb;
            hud.vitals = Health.vitals();
            pace.temperature(hud.vitals.temp);
        }
        boolean frozen = now - (lastFrame < 0 ? windowStart : lastFrame) > FROZEN_MS;
        if (message.isEmpty()) {
            video.setAlpha(frozen || (cabinMain && !small) ? 0f : 1f);
            showNote(frozen ? "映像が止まっています" : "");
        }
        if (dual && cabinMessage.isEmpty()) {
            boolean stopped = cabinFrame >= 0 && now - cabinFrame > FROZEN_MS;
            cabin.setAlpha(stopped || (!cabinMain && !small) ? 0f : 1f);
            cabinNote.setText(stopped ? "車内の映像が止まっています" : "");
            cabinNote.setVisibility(stopped && (cabinMain || small) ? VISIBLE : GONE);
        }
        live = message.isEmpty() && !frozen && !cabinMain;
        follow(now);
        if (!live) hud.fps = -1;
        if (!live || aiAt < 0 || now - aiAt > AI_STALE_MS) {
            hud.aiOn = false;
            hud.tracker.clear();
        }
        hud.kmh = kmh;
        hud.recording = recording;
        hud.invalidate();
    }

    /** 下の文字を除いた映像が、枠いっぱいに広がるように合わせる。はみ出す部分は切れる。 */
    private void fit() {
        fit(video, size);
    }

    private void fit(TextureView target, Size size) {
        if (target == null) return;
        float vw = target.getWidth(), vh = target.getHeight();
        if (size == null || vw == 0 || vh == 0 || getDisplay() == null) return;
        float pw = size.getWidth(), ph = size.getHeight(), cx = vw / 2, cy = vh / 2;
        int rotation = getDisplay().getRotation();
        Matrix m = new Matrix();
        boolean side = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270;
        if (side) {
            RectF buffer = new RectF(0, 0, ph, pw);
            buffer.offset(cx - buffer.centerX(), cy - buffer.centerY());
            m.setRectToRect(new RectF(0, 0, vw, vh), buffer, Matrix.ScaleToFit.FILL);
            m.postRotate(90 * (rotation - 2), cx, cy);
        } else {
            m.setScale(ph / vw, pw / vh, cx, cy);
            if (rotation == Surface.ROTATION_180) m.postRotate(180, cx, cy);
        }
        float shownW = side ? pw : ph, shownH = side ? ph : pw;
        float scale = Math.max(vw / shownW, vh / (shownH * KEEP));
        m.postScale(scale, scale, cx, cy);
        // 下の文字の上の線（KEEP）を枠の下にそろえる。全画面で横長になると、上が切れて道がよく見える
        // （所長の希望、2026-12-03。前は上をそろえていて、全画面では空ばかり映った）。ふだんの大きさでは、前と同じ。
        float top = Math.max(0, shownH * scale * KEEP - vh);
        if (target == video) {
            frameW = shownW * scale;
            frameH = shownH * scale;
            frameTop = top;
            // 距離のものさしは録画全体の割合なので、画面との対応を教える。
            Radar.view(vw, vh, frameW, frameH, top);
        }
        if (target == cabin && cabinFlip) m.postRotate(180, cx, cy);
        m.postTranslate(0, (shownH * scale - vh) / 2 - top);
        if (target == cabin) {
            cabinBase.set(m);
            settled = false;
        }
        target.setTransform(m);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
        listener.onSurface(t);
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { fit(); }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
        listener.onSurface(null);
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {
        frames++;
        lastFrame = SystemClock.elapsedRealtime();
    }
}
