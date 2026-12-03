package dev.navi.dash;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * トムくんの顔（ゲーム風のスキンで、AIの札に出す）。デザイン案「HUD トムくんと丸いミニマップ」の絵を、そのまま線で描く。
 * 64×64 の升目で描いて、大きさに合わせて縮める。毛の色は仮（グレーのしま）。
 */
final class TomFace {
    static final int BOOT = 0, WATCH = 1, SLEEP = 2, ALERT = 3;
    static final int FUR = 0xFF9AA3AD, FUR_DARK = 0xFF5E6872, EAR = 0xCCE9A5B0, NOSE = 0xFFE58C9B;
    static final int INK = 0xFFEAF2F8, DARK = 0xFF0B0F14, CYAN = 0xFF5AD2FF, AMBER = 0xFFFFB020, SUB = 0xFFA9B8C6;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();

    TomFace() {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    static int ring(int state) {
        return state == WATCH ? CYAN : state == ALERT ? AMBER : state == SLEEP ? 0xFF5B6775 : SUB;
    }

    /** (cx, cy) を中心に、直径 size の丸い札として描く。blink はまばたき中か。 */
    void avatar(Canvas c, float cx, float cy, float size, int state, boolean blink) {
        float r = size / 2;
        fill.setColor(0xFF16202B);
        c.drawCircle(cx, cy, r, fill);
        stroke.setColor(ring(state));
        stroke.setStrokeWidth(size * 0.045f);
        c.drawCircle(cx, cy, r, stroke);
        int save = c.save();
        float k = size * 0.86f / 64f;
        c.translate(cx - 32 * k, cy - 32 * k);
        c.scale(k, k);
        face(c, state, blink);
        c.restoreToCount(save);
        badge(c, cx + r * 0.72f, cy - r * 0.72f, size * 0.42f, state);
    }

    private void face(Canvas c, int state, boolean blink) {
        fill.setColor(FUR);
        poly(c, 12, 30, 15, 7, 30, 19);
        poly(c, 52, 30, 49, 7, 34, 19);
        fill.setColor(EAR);
        poly(c, 16, 24, 17.5f, 12, 25, 19);
        poly(c, 48, 24, 46.5f, 12, 39, 19);
        fill.setColor(FUR);
        oval.set(10, 18, 54, 56);
        c.drawOval(oval, fill);
        stroke.setColor(FUR_DARK);
        stroke.setStrokeWidth(2.2f);
        c.drawLine(32, 19, 32, 25, stroke);
        c.drawLine(26, 20, 27.5f, 25, stroke);
        c.drawLine(38, 20, 36.5f, 25, stroke);
        stroke.setStrokeWidth(2);
        c.drawLine(11, 36, 17, 36, stroke);
        c.drawLine(11, 41, 16, 41, stroke);
        c.drawLine(53, 36, 47, 36, stroke);
        c.drawLine(53, 41, 48, 41, stroke);
        for (float ex : new float[] {24, 40}) eye(c, ex, state, blink);
        fill.setColor(NOSE);
        poly(c, 30, 42, 34, 42, 32, 44.4f);
        stroke.setColor(DARK);
        stroke.setStrokeWidth(1.6f);
        if (state == ALERT) {
            fill.setColor(DARK);
            oval.set(29.4f, 45.8f, 34.6f, 50.2f);
            c.drawOval(oval, fill);
        } else {
            path.reset();
            path.moveTo(28, 46);
            path.quadTo(30, 48, 32, 46);
            path.quadTo(34, 48, 36, 46);
            c.drawPath(path, stroke);
        }
        stroke.setColor(INK);
        stroke.setAlpha(190);
        stroke.setStrokeWidth(1.1f);
        c.drawLine(20, 43, 10, 41, stroke);
        c.drawLine(20, 46, 10, 47, stroke);
        c.drawLine(44, 43, 54, 41, stroke);
        c.drawLine(44, 46, 54, 47, stroke);
        stroke.setAlpha(255);
    }

    private void eye(Canvas c, float ex, int state, boolean blink) {
        stroke.setColor(DARK);
        stroke.setStrokeWidth(2.4f);
        if (state == SLEEP || ((state == WATCH || state == ALERT) && blink)) {
            path.reset();
            path.moveTo(ex - 5, 35);
            path.quadTo(ex, 39.5f, ex + 5, 35);
            c.drawPath(path, stroke);
        } else if (state == BOOT) {
            c.drawLine(ex - 5, 35, ex + 5, 35, stroke);
            fill.setColor(DARK);
            oval.set(ex - 4, 33, ex + 4, 37.5f);
            c.drawArc(oval, 0, 180, true, fill);
        } else if (state == ALERT) {
            fill.setColor(0xFFFFF6E0);
            c.drawCircle(ex, 35, 6, fill);
            fill.setColor(DARK);
            c.drawCircle(ex, 35, 3.6f, fill);
            fill.setColor(0xFFFFFFFF);
            c.drawCircle(ex + 1.2f, 33.8f, 1.2f, fill);
        } else {
            fill.setColor(DARK);
            c.drawCircle(ex, 35, 5, fill);
            fill.setColor(CYAN);
            c.drawCircle(ex + 1.6f, 33.4f, 1.8f, fill);
        }
    }

    /** 右上の小さな印。size は直径。 */
    private void badge(Canvas c, float cx, float cy, float size, int state) {
        float k = size / 20f;
        int save = c.save();
        c.translate(cx - 10 * k, cy - 10 * k);
        c.scale(k, k);
        stroke.setStrokeWidth(2.2f);
        if (state == WATCH) {
            stroke.setColor(CYAN);
            oval.set(4, 4, 20, 20);
            c.drawArc(oval, 180, 90, false, stroke);
            oval.set(8, 9, 16, 17);
            c.drawArc(oval, 180, 90, false, stroke);
            fill.setColor(CYAN);
            c.drawCircle(13, 12, 1.8f, fill);
        } else if (state == SLEEP) {
            stroke.setColor(SUB);
            stroke.setStrokeWidth(2);
            path.reset();
            path.moveTo(5, 5); path.lineTo(11, 5); path.lineTo(5, 12); path.lineTo(11, 12);
            c.drawPath(path, stroke);
            stroke.setStrokeWidth(1.6f);
            path.reset();
            path.moveTo(12, 12); path.lineTo(16, 12); path.lineTo(12, 16.5f); path.lineTo(16, 16.5f);
            c.drawPath(path, stroke);
        } else if (state == ALERT) {
            fill.setColor(AMBER);
            c.drawCircle(10, 10, 9, fill);
            stroke.setColor(DARK);
            stroke.setStrokeWidth(2.6f);
            c.drawLine(10, 5, 10, 11, stroke);
            fill.setColor(DARK);
            c.drawCircle(10, 14.6f, 1.5f, fill);
        } else {
            stroke.setColor(SUB);
            stroke.setAlpha(90);
            stroke.setStrokeWidth(2.4f);
            c.drawCircle(10, 10, 7.5f, stroke);
            stroke.setAlpha(255);
            stroke.setColor(CYAN);
            oval.set(2.5f, 2.5f, 17.5f, 17.5f);
            c.drawArc(oval, -90, 90, false, stroke);
        }
        c.restoreToCount(save);
    }

    private void poly(Canvas c, float... p) {
        path.reset();
        path.moveTo(p[0], p[1]);
        for (int i = 2; i < p.length; i += 2) path.lineTo(p[i], p[i + 1]);
        path.close();
        c.drawPath(path, fill);
    }
}
