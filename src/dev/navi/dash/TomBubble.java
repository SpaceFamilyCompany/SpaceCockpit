package dev.navi.dash;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * トムくんの丸を、カメラの外にも出せる、自分だけの小さな窓にする（所長の希望、2026-12-03）。
 * 画面のどこへでも指で動かせて、場所は覚える。ふだんは丸だけで、知らせがあるときだけ横に札が開く。
 * 画面の右半分にいるときは、札は左へ開く。丸を押すと、今の様子を5秒だけ見せる。
 */
final class TomBubble extends View {
    static final String TOM_X = "tomX", TOM_Y = "tomY";
    static final long SHOW_MS = 5000, ANIM_MS = 220;
    private static final int INK = 0xFFEAF2F8, SUB = 0xFFA9B8C6, GLASS = 0xD90A1018, YELLOW = 0xFFFFB020;

    private final WindowManager windows;
    private final SharedPreferences prefs;
    private final float d;
    private final int av;
    private final WindowManager.LayoutParams lp;
    private final TomFace face = new TomFace();
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cell = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    /** 丸の左上（画面の座標）。窓は、開くと丸の横へ広がる。 */
    private int circleX, circleY;
    private int state = TomFace.BOOT, last = -1;
    private String main = "AI 起動中", sub = "", lastSub = "";
    private boolean quiet, attached, shown = true;
    private long openUntil, animAt;
    private float open;
    private int panelW;

    TomBubble(Context context, WindowManager windows, SharedPreferences prefs) {
        super(context);
        this.windows = windows;
        this.prefs = prefs;
        d = context.getResources().getDisplayMetrics().density;
        av = Math.round(48 * d);
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        circleX = prefs.getInt(TOM_X, (dm.widthPixels * 2 / 3) - av / 2);
        circleY = prefs.getInt(TOM_Y, Math.round(16 * d));
        lp = new WindowManager.LayoutParams(av, av,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.setFitInsetsTypes(0);
        lp.setTitle("DashboardTom");
        clamp();
        lp.x = circleX;
        lp.y = circleY;
        setContentDescription("トムくん");
    }

    void attach() {
        if (attached) return;
        windows.addView(this, lp);
        attached = true;
        setVisibility(shown ? VISIBLE : GONE);
    }

    void detach() {
        if (!attached) return;
        windows.removeViewImmediate(this);
        attached = false;
    }

    /** 標準のスキンでは出さない。 */
    void setShown(boolean on) {
        if (shown == on) return;
        shown = on;
        if (attached) setVisibility(on ? VISIBLE : GONE);
    }

    /** カメラの絵を描くたびに呼ばれる。変わったときだけ描き直す。quiet は、知らせの帯が出ていて札を開かないとき。 */
    void update(int state, String main, String sub, boolean quiet) {
        long now = SystemClock.uptimeMillis();
        boolean someone = sub.contains("人") || sub.contains("バイク");
        if (state != last || (someone && !sub.equals(lastSub) && state == TomFace.WATCH)) openUntil = now + SHOW_MS;
        boolean changed = state != this.state || !main.equals(this.main) || !sub.equals(this.sub) || quiet != this.quiet;
        last = state;
        lastSub = sub;
        this.state = state;
        this.main = main;
        this.sub = sub;
        this.quiet = quiet;
        if (changed || wantOpen(now) != (open > 0)) invalidate();
    }

    private boolean wantOpen(long now) {
        return !quiet && (state == TomFace.ALERT || state == TomFace.BOOT || now < openUntil);
    }

    /** 丸が画面の右半分にあるか（札を左へ開く）。 */
    private boolean opensLeft() {
        return circleX + av / 2 > getResources().getDisplayMetrics().widthPixels / 2;
    }

    private int fullWidth() {
        label.setTextSize(15 * d);
        float mw = label.measureText(main);
        label.setTextSize(12 * d);
        float sw = sub.isEmpty() ? 0 : label.measureText(sub);
        return Math.round(av + 10 * d + Math.max(mw, sw) + 18 * d);
    }

    /** 窓の大きさと場所を、丸の場所と札の幅に合わせる。 */
    private void place(int width) {
        int x = opensLeft() ? circleX + av - width : circleX;
        if (lp.width == width && lp.x == x && lp.y == circleY) return;
        lp.width = width;
        lp.x = x;
        lp.y = circleY;
        if (attached) windows.updateViewLayout(this, lp);
    }

    private void clamp() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        circleX = Math.max(0, Math.min(dm.widthPixels - av, circleX));
        circleY = Math.max(0, Math.min(dm.heightPixels - av, circleY));
    }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        boolean want = wantOpen(now);
        float step = Math.min(Math.max((now - animAt) / (float) ANIM_MS, 0), 1);
        animAt = now;
        float target = want ? 1 : 0;
        if (open != target) {
            if (want && open == 0) panelW = fullWidth();
            open = want ? Math.min(1, open + step) : Math.max(0, open - step);
            postInvalidateDelayed(16);
        } else if (want && now < openUntil && state != TomFace.ALERT && state != TomFace.BOOT) {
            postInvalidateDelayed(openUntil - now + 5);
        }
        if (want) panelW = Math.max(panelW, fullWidth());
        // 開いている間は窓を札の幅に、閉じたら丸の大きさに戻す（後ろのタッチをふさがない）。
        place(open > 0 ? panelW : av);
        float w = getWidth(), ch = av;
        boolean left = opensLeft();
        float ax = left ? w - av : 0;
        float o = open * open * (3 - 2 * open);
        if (o > 0.01f && w > av) {
            float pw = av + (w - av) * o;
            float x0 = left ? w - pw : 0;
            box.set(x0, 0, x0 + pw, ch);
            cell.setColor(GLASS);
            c.drawRoundRect(box, ch / 2, ch / 2, cell);
            line.setStyle(Paint.Style.STROKE);
            line.setColor(INK);
            line.setAlpha(36);
            line.setStrokeWidth(1 * d);
            c.drawRoundRect(box, ch / 2, ch / 2, line);
            int save = c.save();
            c.clipRect(box);
            int alpha = Math.round(255 * Math.max(0, (o - 0.4f) / 0.6f));
            float tx = left ? x0 + 18 * d : av + 10 * d;
            label.setTextAlign(Paint.Align.LEFT);
            label.setTextSize(15 * d);
            label.setColor(state == TomFace.ALERT ? YELLOW : state == TomFace.SLEEP ? SUB : INK);
            label.setAlpha(alpha);
            c.drawText(main, tx, sub.isEmpty() ? ch / 2 + 5.5f * d : 19 * d, label);
            if (!sub.isEmpty()) {
                label.setTextSize(12 * d);
                label.setColor(SUB);
                label.setAlpha(alpha);
                c.drawText(sub, tx, 35 * d, label);
            }
            c.restoreToCount(save);
        }
        boolean blink = now % 4000 < 160;
        face.avatar(c, ax + av / 2f, ch / 2, av - 6 * d, state, blink);
        if (state == TomFace.WATCH || state == TomFace.ALERT) {
            postInvalidateDelayed(blink ? 170 - now % 4000 : 4000 - now % 4000);
        }
    }

    // ---- 指で動かす ----

    private float downX, downY;
    private int startX, startY;
    private boolean moved;

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                startX = circleX;
                startY = circleY;
                moved = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (!moved && Math.hypot(dx, dy) < 10 * d) return true;
                moved = true;
                circleX = Math.round(startX + dx);
                circleY = Math.round(startY + dy);
                clamp();
                place(lp.width);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                if (moved) {
                    prefs.edit().putInt(TOM_X, circleX).putInt(TOM_Y, circleY).apply();
                    Health.event("TOM at " + circleX + "," + circleY);
                } else {
                    // 押したら、今の様子を見せる。
                    openUntil = SystemClock.uptimeMillis() + SHOW_MS;
                    invalidate();
                }
                return true;
            default:
                return true;
        }
    }
}
