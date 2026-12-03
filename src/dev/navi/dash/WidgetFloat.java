package dev.navi.dash;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * カメラの上の部品（レーダー・地図、速さ、本体の様子など）を、自分だけの小さな窓にする（所長の希望、2026-12-03）。
 * カメラの外（左の画面の上）も含め、画面のどこへでも1本指で動かせて、2本指で大きさを変えられる。
 * 絵は CameraHud が描く。動かさずに長押し・ダブルタップしたときは、持ち主に知らせる。
 */
final class WidgetFloat extends View {
    interface Owner {
        void paint(Canvas c, WidgetPlace p);
        void longPress(WidgetPlace p);
        void doubleTap(WidgetPlace p);
        /** 大きさを変えたので、覚えておいてほしい。 */
        void scaled(WidgetPlace p);
    }

    final WidgetPlace place;
    private final Owner owner;
    private final WindowManager windows;
    private final SharedPreferences prefs;
    private final float d;
    private final WindowManager.LayoutParams lp;
    private boolean attached;

    WidgetFloat(Context context, WidgetPlace place, Owner owner, WindowManager windows,
            SharedPreferences prefs, int defaultX, int defaultY) {
        super(context);
        this.place = place;
        this.owner = owner;
        this.windows = windows;
        this.prefs = prefs;
        d = context.getResources().getDisplayMetrics().density;
        lp = new WindowManager.LayoutParams(size(place.width(d)), size(place.height(d)),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.setFitInsetsTypes(0);
        lp.setTitle("DashboardWidget-" + place.key);
        lp.x = prefs.getInt("f_" + place.key + "_x", defaultX);
        lp.y = prefs.getInt("f_" + place.key + "_y", defaultY);
        clamp();
        setVisibility(GONE);
    }

    private static int size(float px) { return Math.max(1, (int) Math.ceil(px)); }

    void attach() {
        if (attached) return;
        windows.addView(this, lp);
        attached = true;
    }

    void detach() {
        if (!attached) return;
        windows.removeViewImmediate(this);
        attached = false;
    }

    /** 出すか隠すか。出すときは描き直す。 */
    void show(boolean on) {
        int v = on ? VISIBLE : GONE;
        if (getVisibility() != v) setVisibility(v);
        if (on) invalidate();
    }

    /** 最初の場所（カメラの中の、前の場所）と大きさに戻す。 */
    void reset(int defaultX, int defaultY) {
        prefs.edit().remove("f_" + place.key + "_x").remove("f_" + place.key + "_y").apply();
        lp.x = defaultX;
        lp.y = defaultY;
        resize();
    }

    private void clamp() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        lp.x = Math.max(0, Math.min(dm.widthPixels - lp.width, lp.x));
        lp.y = Math.max(0, Math.min(dm.heightPixels - lp.height, lp.y));
    }

    private void resize() {
        lp.width = size(place.width(d));
        lp.height = size(place.height(d));
        clamp();
        if (attached) windows.updateViewLayout(this, lp);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int save = c.save();
        c.scale(place.scale, place.scale);
        owner.paint(c, place);
        c.restoreToCount(save);
    }

    // ---- 指で動かす・大きさを変える ----

    private float downX, downY, pinch;
    private int startX, startY;
    private boolean moved, scaling;
    private long downAt, lastTapAt;

    private static float spread(MotionEvent e) {
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                startX = lp.x;
                startY = lp.y;
                moved = false;
                scaling = false;
                downAt = SystemClock.uptimeMillis();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() == 2) {
                    scaling = true;
                    moved = true;
                    pinch = spread(e);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (scaling && e.getPointerCount() >= 2) {
                    float now = spread(e);
                    if (pinch > 0 && now > 0) {
                        int cx = lp.x + lp.width / 2, cy = lp.y + lp.height / 2;
                        place.zoom(now / pinch);
                        pinch = now;
                        lp.x = cx - size(place.width(d)) / 2;
                        lp.y = cy - size(place.height(d)) / 2;
                        resize();
                    }
                    return true;
                }
                if (scaling) return true;
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (!moved && Math.hypot(dx, dy) < 10 * d) return true;
                moved = true;
                lp.x = Math.round(startX + dx);
                lp.y = Math.round(startY + dy);
                clamp();
                if (attached) windows.updateViewLayout(this, lp);
                return true;
            case MotionEvent.ACTION_UP: {
                long now = SystemClock.uptimeMillis();
                if (moved) {
                    prefs.edit().putInt("f_" + place.key + "_x", lp.x).putInt("f_" + place.key + "_y", lp.y).apply();
                    if (scaling) owner.scaled(place);
                    Health.event("WIDGET " + place.key + " at " + lp.x + "," + lp.y + " scale=" + place.scale);
                } else if (now - downAt > 600) {
                    owner.longPress(place);
                } else if (now - lastTapAt < 350) {
                    lastTapAt = 0;
                    owner.doubleTap(place);
                } else {
                    lastTapAt = now;
                }
                return true;
            }
            default:
                return true;
        }
    }
}
