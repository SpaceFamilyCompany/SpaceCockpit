package dev.navi.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.Locale;

/**
 * 走行データだけを出す HUD。左は速度の弧、右は方位の丸。カメラの HUD と同じ色と四隅の枠にそろえる。
 * 道案内の矢印、点滅、流れる文字、最高速度や制限速度は出さない（確かめていない値を出さない）。
 */
class HudView extends View {
    /** 弧の最大の目盛り。速度の上限ではない。 */
    private static final float SCALE_KMH = 140;
    private static final float START = 150, SWEEP = 240;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path mark = new Path();
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final DriveData data;
    private final Skin skin;
    private final float d;

    HudView(Context context, DriveData data, Skin skin) {
        super(context);
        this.data = data;
        this.skin = skin;
        d = getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        text.setFontFeatureSettings("tnum");
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.elapsedRealtime();
        float w = getWidth(), h = getHeight(), pad = 10 * d, split = w * 0.58f;
        corners(c, pad, pad, w - pad, h - pad);
        boolean gps = data.hasGps(now);
        write(c, gps ? "● GPS" : "○ GPS 待ち", pad + 52 * d, pad + 26 * d, 14 * d,
                gps ? skin.accent : skin.sub, bold);
        write(c, String.format(Locale.US, "%.1f km", data.km()), w - pad - 56 * d,
                pad + 26 * d, 15 * d, skin.text, bold);
        speed(c, split / 2 + pad / 2, h * 0.56f, Math.min(split * 0.40f, h * 0.36f),
                data.kmh(now));
        compass(c, (split + w) / 2, h * 0.47f, Math.min((w - split) * 0.36f, h * 0.24f),
                data.bearing(now));
        float altitude = data.altitude(now), fwd = data.forward(now), side = data.side(now);
        boolean g = !Float.isNaN(fwd) && !Float.isNaN(side);
        float y = h - pad - 22 * d, third = (w - split) / 2;
        item(c, split + third * 0.5f, y, "標高", Float.isNaN(altitude) ? "--"
                : String.format(Locale.US, "%.0f m", altitude));
        item(c, split + third * 1.5f, y, "G", g
                ? String.format(Locale.US, "%.2f", Math.hypot(fwd, side)) : "--");
    }

    /** 速度の数字と、0〜140の弧。分からないときは弧を塗らない。 */
    private void speed(Canvas c, float cx, float cy, float r, float kmh) {
        box.set(cx - r, cy - r, cx + r, cy + r);
        line.setStrokeWidth(10 * d);
        line.setColor(skin.sub);
        line.setAlpha(70);
        c.drawArc(box, START, SWEEP, false, line);
        if (!Float.isNaN(kmh)) {
            line.setColor(skin.accent);
            line.setAlpha(255);
            c.drawArc(box, START, SWEEP * Math.min(1, kmh / SCALE_KMH), false, line);
        }
        line.setStrokeWidth(2 * d);
        line.setColor(skin.sub);
        line.setAlpha(255);
        for (int v = 0; v <= SCALE_KMH; v += 20) {
            double a = Math.toRadians(START + SWEEP * v / SCALE_KMH);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            c.drawLine(cx + cos * (r - 14 * d), cy + sin * (r - 14 * d),
                    cx + cos * (r - 24 * d), cy + sin * (r - 24 * d), line);
            write(c, String.valueOf(v), cx + cos * (r - 40 * d), cy + sin * (r - 40 * d) + 5 * d,
                    12 * d, skin.sub, Typeface.DEFAULT);
        }
        write(c, Float.isNaN(kmh) ? "--" : String.format(Locale.US, "%.0f", kmh),
                cx, cy + r * 0.22f, r * 0.62f, skin.text, light);
        write(c, "km/h", cx, cy + r * 0.52f, 16 * d, skin.sub, Typeface.DEFAULT);
    }

    /** 上が車の前。文字盤が回り、赤い「北」がある方向が北。 */
    private void compass(Canvas c, float cx, float cy, float r, float heading) {
        line.setStrokeWidth(3 * d);
        line.setColor(skin.accent);
        line.setAlpha(150);
        c.drawCircle(cx, cy, r, line);
        text.setColor(skin.text);
        mark.rewind();
        mark.moveTo(cx, cy - r + 6 * d);
        mark.lineTo(cx - 8 * d, cy - r - 8 * d);
        mark.lineTo(cx + 8 * d, cy - r - 8 * d);
        mark.close();
        c.drawPath(mark, text);
        boolean known = !Float.isNaN(heading);
        if (known) {
            String[] names = {"北", "東", "南", "西"};
            for (int i = 0; i < 4; i++) {
                double a = Math.toRadians(i * 90 - heading);
                write(c, names[i], cx + (float) Math.sin(a) * r * 0.72f,
                        cy - (float) Math.cos(a) * r * 0.72f + 7 * d, 18 * d,
                        i == 0 ? 0xFFFF5A5A : skin.text, bold);
            }
        }
        write(c, known ? DriveData.direction(heading) : "--", cx, cy + 9 * d, 26 * d,
                skin.text, bold);
        write(c, known ? "進行方向" : "方位は走ると出ます", cx, cy + r + 24 * d, 13 * d, skin.sub,
                Typeface.DEFAULT);
    }

    private void corners(Canvas c, float l, float t, float r, float b) {
        float n = 22 * d;
        line.setStrokeWidth(3 * d);
        line.setAlpha(255);
        line.setColor(skin.accent);
        c.drawLine(l, t, l + n, t, line);
        c.drawLine(l, t, l, t + n, line);
        c.drawLine(r, b, r - n, b, line);
        c.drawLine(r, b, r, b - n, line);
        line.setColor(0xFFFF4FA3);
        c.drawLine(r, t, r - n, t, line);
        c.drawLine(r, t, r, t + n, line);
        c.drawLine(l, b, l + n, b, line);
        c.drawLine(l, b, l, b - n, line);
    }

    private void item(Canvas c, float x, float y, String name, String value) {
        write(c, name, x, y - 22 * d, 12 * d, skin.sub, Typeface.DEFAULT);
        write(c, value, x, y + 4 * d, 22 * d, skin.text, bold);
    }

    private void write(Canvas c, String s, float x, float y, float size, int color, Typeface face) {
        text.setTypeface(face);
        text.setTextSize(size);
        text.setColor(color);
        c.drawText(s, x, y, text);
    }
}
