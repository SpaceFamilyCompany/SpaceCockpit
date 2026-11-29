package dev.navi.dash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.os.SystemClock;
import android.util.Size;
import android.view.Gravity;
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
        void onHudMode(int mode);
    }

    /** 映像の下に入る日時などの文字を、画面に出さないための割合。 */
    private static final float KEEP = 0.92f;

    private final TextureView video;
    private final TextView note;
    private final Listener listener;
    private Size size;
    private final CameraHud hud;

    /** これより長く新しい映像が届かなければ、止まったと知らせる。 */
    private static final long FROZEN_MS = 1500;
    private long lastFrame = -1, windowStart;
    private String message = "";

    CameraPane(Context context, int hudMode, Listener listener) {
        super(context);
        this.listener = listener;
        setBackgroundColor(Color.BLACK);
        setClickable(true);
        video = new TextureView(context);
        video.setSurfaceTextureListener(this);
        addView(video);
        hud = new CameraHud(context);
        hud.mode = hudMode;
        addView(hud);
        // 映像を押すたびに、フル → シンプル → オフ と切り替える。
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                hud.mode = (hud.mode + 1) % 3;
                CameraPane.this.listener.onHudMode(hud.mode);
                hud.invalidate();
            }
        });
        note = new TextView(context);
        note.setTextColor(Color.WHITE);
        note.setTextSize(18);
        note.setGravity(Gravity.CENTER);
        addView(note);
    }

    void setState(Size size, String message) {
        this.size = size;
        this.message = message;
        lastFrame = -1;
        windowStart = SystemClock.elapsedRealtime();
        showNote(message);
        fit();
    }

    private void showNote(String text) {
        if (!text.contentEquals(note.getText())) note.setText(text);
        note.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** 1秒に2回呼ぶ。止まった映像を、今の映像だと思わせない。 */
    // ---- AI ----

    private static final long AI_POLL_MS = 50, AI_STALE_MS = 1500;
    private final Bitmap raw = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888);
    private final Bitmap upright = Bitmap.createBitmap(
            Detection.INPUT, Detection.INPUT, Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(upright);
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix toInput = new Matrix();
    private Detector detector;
    private AiPace pace = new AiPace();
    private boolean aiAllowed, aiFailed, live;
    private long aiAt = -1;
    private final Runnable look = new Runnable() {
        @Override public void run() {
            if (detector == null) return;
            if (detector.ready() && pace.due(SystemClock.elapsedRealtime()) && live && video.isAvailable() && lastFrame >= 0) {
                long at = SystemClock.elapsedRealtime();
                video.getBitmap(raw);
                // 画面に出ている形と同じ向き・同じ範囲にしてから、AIに渡す。
                // こうすると、見つけた位置をそのまま画面に重ねられる。
                float vw = video.getWidth(), vh = video.getHeight();
                toInput.setScale(vw / raw.getWidth(), vh / raw.getHeight());
                toInput.postConcat(video.getTransform(null));
                toInput.postScale(Detection.INPUT / vw, Detection.INPUT / vh);
                canvas.drawColor(Color.BLACK);
                canvas.drawBitmap(raw, toInput, smooth);
                detector.submit(upright, at);
            }
            postDelayed(this, AI_POLL_MS);
        }
    };

    /** 熱やメモリが厳しいときは false にする。録画を優先して、AIを止める。 */
    void allowAi(boolean allowed) {
        aiAllowed = allowed && hud.mode == CameraHud.FULL && !aiFailed;
        if (aiAllowed && detector == null) {
            pace = new AiPace();
            detector = new Detector(getContext(), new Detector.Listener() {
                @Override public void onResult(List<Detection> found, long at) {
                    if (!pace.finished(at, SystemClock.elapsedRealtime())) {
                        onFailed();
                        return;
                    }
                    aiAt = at;
                    hud.tracker.update(found, at);
                    hud.aiOn = live;
                    hud.invalidate();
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

    String aiState() {
        return (aiFailed ? "stopped" : detector == null ? "off" : "on") + " aiMs=" + pace.lastMs();
    }

    /** AIを止めて、使っていたメモリを返す。 */
    void release() {
        removeCallbacks(look);
        if (detector != null) detector.close();
        detector = null;
        aiAt = -1;
        hud.aiOn = false;
        hud.tracker.clear();
        hud.invalidate();
    }

    void tick(float kmh, boolean recording) {
        long now = SystemClock.elapsedRealtime();
        boolean frozen = now - (lastFrame < 0 ? windowStart : lastFrame) > FROZEN_MS;
        if (message.isEmpty()) {
            video.setAlpha(frozen ? 0f : 1f);
            showNote(frozen ? "映像が止まっています" : "");
        }
        live = message.isEmpty() && !frozen;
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
        float vw = video.getWidth(), vh = video.getHeight();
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
        // 上をそろえて、文字のある下の部分を枠の外に出す。
        m.postTranslate(0, (shownH * scale - vh) / 2);
        video.setTransform(m);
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
        lastFrame = SystemClock.elapsedRealtime();
    }
}
