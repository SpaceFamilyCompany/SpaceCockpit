package dev.navi.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.Locale;

/** 走行データだけを出す HUD。道案内の矢印、点滅、動く飾り、最高速度は出さない。 */
class HudView extends View {
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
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
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.elapsedRealtime();
        float w = getWidth(), h = getHeight(), split = w * 0.62f;

        // 左：速度
        float kmh = data.kmh(now);
        float size = Math.min(h * 0.46f, split * 0.40f);
        write(c, Float.isNaN(kmh) ? "--" : String.format(Locale.US, "%.0f", kmh),
                split / 2, h * 0.50f, size, skin.accent, light);
        write(c, "km/h", split / 2, h * 0.50f + 28 * d, 20 * d, skin.sub, Typeface.DEFAULT);

        // 左下：方角・標高・距離
        float bearing = data.bearing(now), altitude = data.altitude(now);
        float y = h * 0.82f, third = split / 3;
        item(c, third * 0.5f, y, "方角", DriveData.direction(bearing));
        item(c, third * 1.5f, y, "標高", Float.isNaN(altitude) ? "--"
                : String.format(Locale.US, "%.0f m", altitude));
        item(c, third * 2.5f, y, "今回の距離", String.format(Locale.US, "%.1f km", data.km()));

        // 右：G。データがなければ点を出さない。
        float cx = (split + w) / 2, cy = h * 0.44f;
        float r = Math.min((w - split) * 0.40f, h * 0.30f);
        line.setStrokeWidth(2 * d);
        line.setColor(skin.sub);
        for (float k = 0.5f; k <= 1f; k += 0.5f) {
            box.set(cx - r * k, cy - r * k, cx + r * k, cy + r * k);
            c.drawOval(box, line);
        }
        c.drawLine(cx - r, cy, cx + r, cy, line);
        c.drawLine(cx, cy - r, cx, cy + r, line);
        float forward = data.forward(now), side = data.side(now);
        boolean known = !Float.isNaN(forward) && !Float.isNaN(side);
        float g = known ? (float) Math.hypot(forward, side) : 0;
        if (known) {
            // 外側の円が 0.5G。はみ出す分は円の上に置く。
            float k = r / Math.max(0.5f, g);
            text.setColor(skin.accent);
            c.drawCircle(cx + side * k, cy - forward * k, 8 * d, text);
        }
        item(c, cx, y, "加速度", known ? String.format(Locale.US, "%.2f G", g) : "--");

        write(c, data.hasGps(now) ? "GPS 受信中" : "GPS 待ち", split / 2, 22 * d, 14 * d,
                skin.sub, Typeface.DEFAULT);
    }

    private void item(Canvas c, float x, float y, String name, String value) {
        write(c, name, x, y, 13 * d, skin.sub, Typeface.DEFAULT);
        write(c, value, x, y + 26 * d, 21 * d, skin.text, Typeface.DEFAULT);
    }

    private void write(Canvas c, String s, float x, float y, float size, int color, Typeface face) {
        text.setTypeface(face);
        text.setTextSize(size);
        text.setColor(color);
        c.drawText(s, x, y, text);
    }
}
