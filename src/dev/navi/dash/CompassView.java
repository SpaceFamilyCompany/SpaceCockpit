package dev.navi.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * 北がどちらかを示す針。上が車の進行方向。この機種に磁気センサーはないので、GPS の進む向きを使う。
 * 止まっている間は向きが分からないので、最後の向きを薄く残す。
 */
class CompassView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path needle = new Path();
    private final int text, accent;
    private float heading = Float.NaN;
    private boolean live;

    CompassView(Context context, int text, int accent) {
        super(context);
        this.text = text;
        this.accent = accent;
    }

    void set(float degrees) {
        boolean now = !Float.isNaN(degrees);
        if (now == live && (!now || degrees == heading)) return;
        live = now;
        if (now) heading = degrees;
        invalidate();
    }

    /** 前回の最後の向き。起動し直しても、薄く出す。 */
    void restore(float degrees) {
        if (degrees >= 0 && degrees < 360) heading = degrees;
        invalidate();
    }

    float heading() { return heading; }

    @Override protected void onDraw(Canvas c) {
        float h = getHeight(), r = h * 0.46f, cx = r + h * 0.12f, cy = h / 2;
        boolean known = !Float.isNaN(heading);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3);
        paint.setColor(accent);
        paint.setAlpha(150);
        c.drawCircle(cx, cy, r, paint);
        // 上の三角は車の前。文字盤のほうが回る。
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(text);
        needle.rewind();
        needle.moveTo(cx, cy - r + h * 0.04f);
        needle.lineTo(cx - h * 0.05f, cy - r - h * 0.035f);
        needle.lineTo(cx + h * 0.05f, cy - r - h * 0.035f);
        needle.close();
        c.drawPath(needle, paint);
        paint.setTextAlign(Paint.Align.CENTER);
        if (known) {
            int alpha = live ? 255 : 110;
            c.save();
            c.rotate(-heading, cx, cy);
            needle.rewind();
            needle.moveTo(cx, cy - r * 0.55f);
            needle.lineTo(cx - r * 0.16f, cy);
            needle.lineTo(cx + r * 0.16f, cy);
            needle.close();
            paint.setColor(0xFFFF5A5A);
            paint.setAlpha(alpha);
            c.drawPath(needle, paint);
            needle.rewind();
            needle.moveTo(cx, cy + r * 0.55f);
            needle.lineTo(cx - r * 0.16f, cy);
            needle.lineTo(cx + r * 0.16f, cy);
            needle.close();
            paint.setColor(text);
            paint.setAlpha(alpha / 2);
            c.drawPath(needle, paint);
            c.restore();
            String[] names = {"北", "東", "南", "西"};
            paint.setTextSize(h * 0.15f);
            for (int i = 0; i < 4; i++) {
                double a = Math.toRadians(i * 90 - heading);
                float x = cx + (float) Math.sin(a) * r * 0.76f;
                float y = cy - (float) Math.cos(a) * r * 0.76f + h * 0.055f;
                paint.setColor(i == 0 ? 0xFFFF5A5A : text);
                paint.setAlpha(alpha);
                c.drawText(names[i], x, y, paint);
            }
        }
        paint.setTextAlign(Paint.Align.LEFT);
        float x = cx + r + h * 0.15f;
        paint.setColor(text);
        paint.setAlpha(live ? 255 : 150);
        paint.setTextSize(h * 0.26f);
        c.drawText(known ? DriveData.direction(heading) : "--", x, cy, paint);
        paint.setTextSize(h * 0.12f);
        c.drawText(live ? "進行方向" : known ? "最後の向き" : "GPS待ち", x, cy + h * 0.22f, paint);
    }
}
