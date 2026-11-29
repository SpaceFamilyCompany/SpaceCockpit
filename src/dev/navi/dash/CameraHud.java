package dev.navi.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * カメラの映像に重ねる表示。画面だけに出し、録画には入れない。
 * 人（ピンク）と車など（水色）を、AIが見つけたときだけ丸で追いかける。
 * 見逃しや間違いがある。丸がなくても、安全という意味ではない。中央の照準は飾り。
 */
class CameraHud extends View {
    static final int FULL = 0, SIMPLE = 1, OFF = 2;

    private static final int CYAN = 0xFF4DF3FF;
    private static final int PINK = 0xFFFF4FA3;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private final float d;
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.JAPAN);

    int mode = FULL;
    boolean recording;
    float kmh = Float.NaN;
    /** AIが動いていて、新しい結果があるときだけ true。 */
    boolean aiOn;
    final Tracker tracker = new Tracker();

    CameraHud(Context context) {
        super(context);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        fill.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        // 映像が明るくても見えるように、影を付ける。
        fill.setShadowLayer(3 * d, 0, 0, 0xFF000000);
        line.setShadowLayer(2 * d, 0, 0, 0x99000000);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (mode == OFF) return;
        float w = getWidth(), h = getHeight(), m = 12 * d;
        corners(c, m, w, h);

        fill.setColor(CYAN);
        fill.setTextSize(30 * d);
        fill.setTextAlign(Paint.Align.RIGHT);
        c.drawText(time.format(new Date()), w - m - 14 * d, m + 38 * d, fill);
        if (!Float.isNaN(kmh)) {
            fill.setTextAlign(Paint.Align.LEFT);
            c.drawText(String.format(Locale.US, "%.0f km/h", kmh), m + 14 * d, h - m - 16 * d, fill);
        }
        if (recording) {
            fill.setColor(0xFFFF3B30);
            c.drawCircle(m + 24 * d, m + 26 * d, 8 * d, fill);
        }
        if (mode != FULL) return;
        reticle(c, w / 2, h / 2, Math.min(w, h) * 0.12f);

        int people = 0, vehicles = 0;
        if (aiOn) {
            List<Tracker.Track> tracks = tracker.visible(SystemClock.elapsedRealtime());
            for (Tracker.Track t : tracks) {
                if (t.kind == Detection.PERSON) people++;
                else vehicles++;
                target(c, t, w, h);
            }
            // 丸があるときだけ、滑らかに動かす。
            if (!tracks.isEmpty()) postInvalidateDelayed(50);
        }
        meter(c, m + 24 * d, h, aiOn ? people : -1, PINK, true);
        meter(c, w - m - 24 * d, h, aiOn ? vehicles : -1, CYAN, false);
    }

    /** 見つけたものを囲む丸。 */
    private void target(Canvas c, Tracker.Track t, float w, float h) {
        float x = (t.left + t.right) / 2 * w, y = (t.top + t.bottom) / 2 * h;
        float r = Math.max((t.right - t.left) * w, (t.bottom - t.top) * h) / 2;
        r = Math.max(18 * d, Math.min(r, h * 0.45f));
        line.setColor(t.kind == Detection.PERSON ? PINK : CYAN);
        line.setStrokeWidth(2.5f * d);
        oval.set(x - r, y - r, x + r, y + r);
        for (int a = 20; a < 360; a += 90) c.drawArc(oval, a, 50, false, line);
        float tick = 8 * d;
        c.drawLine(x - r - tick, y, x - r, y, line);
        c.drawLine(x + r, y, x + r + tick, y, line);
        c.drawLine(x, y - r - tick, x, y - r, line);
        c.drawLine(x, y + r, x, y + r + tick, line);
    }

    /** 見つけた数のメーター（10まで）。AIが止まっているときは 0 ではなく「--」にする。 */
    private void meter(Canvas c, float x, float h, int count, int color, boolean person) {
        float cellW = 16 * d, cellH = 10 * d, gap = 4 * d;
        float total = 10 * cellH + 9 * gap, top = (h - total) / 2;
        for (int i = 0; i < 10; i++) {
            float y = top + i * (cellH + gap);
            fill.setColor(10 - i <= count ? color : 0x40FFFFFF);
            c.drawRect(x - cellW / 2, y, x + cellW / 2, y + cellH, fill);
        }
        fill.setColor(color);
        float y = top - 16 * d;
        if (person) {
            c.drawCircle(x, y - 10 * d, 4 * d, fill);
            oval.set(x - 6 * d, y - 4 * d, x + 6 * d, y + 14 * d);
            c.drawArc(oval, 180, 180, true, fill);
        } else {
            c.drawRect(x - 10 * d, y - 4 * d, x + 10 * d, y + 3 * d, fill);
            c.drawRect(x - 6 * d, y - 10 * d, x + 6 * d, y - 4 * d, fill);
            c.drawCircle(x - 6 * d, y + 4 * d, 3 * d, fill);
            c.drawCircle(x + 6 * d, y + 4 * d, 3 * d, fill);
        }
        fill.setTextSize(18 * d);
        fill.setTextAlign(Paint.Align.CENTER);
        c.drawText(count < 0 ? "--" : String.valueOf(count), x, top + total + 22 * d, fill);
    }

    private void corners(Canvas c, float m, float w, float h) {
        float len = 46 * d, cut = 12 * d;
        line.setStrokeWidth(2.5f * d);
        for (int i = 0; i < 4; i++) {
            boolean right = i % 2 == 1, bottom = i >= 2;
            float x = right ? w - m : m, y = bottom ? h - m : m;
            float sx = right ? -1 : 1, sy = bottom ? -1 : 1;
            path.reset();
            path.moveTo(x + sx * len, y);
            path.lineTo(x + sx * cut, y);
            path.lineTo(x, y + sy * cut);
            path.lineTo(x, y + sy * len);
            line.setColor(right == bottom ? CYAN : PINK);
            c.drawPath(path, line);
        }
    }

    private void reticle(Canvas c, float x, float y, float r) {
        oval.set(x - r, y - r, x + r, y + r);
        line.setStrokeWidth(2 * d);
        line.setColor(CYAN);
        for (int a = 15; a < 360; a += 90) c.drawArc(oval, a, 60, false, line);
        float g = 5 * d;
        line.setStrokeWidth(1.5f * d);
        c.drawLine(x - g, y, x + g, y, line);
        c.drawLine(x, y - g, x, y + g, line);
    }
}
