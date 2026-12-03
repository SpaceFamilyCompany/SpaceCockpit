package dev.navi.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** 追っているトムくんの四隅の枠と名前。 */
class TomMark extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Detection cat;
    private float zoom = 1, x, y;

    TomMark(Context context) {
        super(context);
        paint.setColor(0xFFFFD34D);
        paint.setStrokeWidth(4);
        paint.setTextSize(24);
    }

    void set(Detection cat, float zoom, float x, float y) {
        this.cat = cat;
        this.zoom = zoom;
        this.x = x;
        this.y = y;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        if (cat == null) return;
        float l = cat.left * getWidth() * zoom + x, r = cat.right * getWidth() * zoom + x;
        float t = cat.top * getHeight() * zoom + y, b = cat.bottom * getHeight() * zoom + y;
        float n = Math.min(r - l, b - t) / 4;
        for (float[] p : new float[][] {{l, t, n, n}, {r, t, -n, n}, {l, b, n, -n}, {r, b, -n, -n}}) {
            c.drawLine(p[0], p[1], p[0] + p[2], p[1], paint);
            c.drawLine(p[0], p[1], p[0], p[1] + p[3], paint);
        }
        c.drawText("TOM", l, Math.max(24, t - 8), paint);
    }
}
