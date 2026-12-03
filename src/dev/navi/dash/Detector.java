package dev.navi.dash;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ナビの中だけで、人や車（PicoDet）と信号（OpenLenda）を見つける。映像の保存も送信もしない。
 * 1回に動かすのはどちらか1つ。優先度を下げて、録画を優先する。
 */
class Detector {
    interface Listener {
        void onResult(List<Detection> found, long at, Region region);
        void onSignals(List<SignalDecoder.Signal> found, long at);
        void onCat(Detection cat, long at);
        /** margin は、渡した向きの自信から、180度回した向きの自信を引いたもの。 */
        void onUpright(float margin, long at);
        void onFailed();
    }

    private static final int THREADS = 2;
    private static final float[] MEAN = {0.485f, 0.456f, 0.406f}, STD = {0.229f, 0.224f, 0.225f};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread thread =
            new HandlerThread("ai", Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler worker;
    private final Listener listener;
    private final int[] pixels = new int[SignalDecoder.INPUT * SignalDecoder.INPUT];
    private boolean busy, closed;

    // ここから下は、AI用のスレッドだけで使う。
    private OrtEnvironment env;
    private OrtSession objects, signals;
    private FloatBuffer objectInput, signalInput;

    Detector(final Context context, Listener listener) {
        this.listener = listener;
        thread.start();
        worker = new Handler(thread.getLooper());
        busy = true;
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    load(context);
                    ui.post(new Runnable() { @Override public void run() { busy = false; } });
                } catch (IOException | OrtException | RuntimeException | LinkageError e) {
                    Health.error("ai load", e);
                    failed();
                }
            }
        });
    }

    boolean ready() { return !busy && !closed; }

    /** 320×320の、正しい向きの画像を渡す。画素はここでコピーする。 */
    void submitObjects(Bitmap image, final long at, final Region region) {
        if (!take(image, Detection.INPUT)) return;
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    final List<Detection> found = findObjects(region);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (closed) return;
                            busy = false;
                            listener.onResult(found, at, region);
                        }
                    });
                } catch (OrtException | RuntimeException e) {
                    Health.error("ai objects", e);
                    failed();
                }
            }
        });
    }

    /** 車内の映像全体を320×320にして渡し、猫を探す。 */
    void submitCat(Bitmap image, final long at) {
        if (!take(image, Detection.INPUT)) return;
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    final Detection cat = findCat();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (closed) return;
                            busy = false;
                            listener.onCat(cat, at);
                        }
                    });
                } catch (OrtException | RuntimeException e) {
                    Health.error("ai cat", e);
                    failed();
                }
            }
        });
    }

    /** 車内の映像を、そのままと180度回した向きで調べ、どちらが正しい向きらしいかを返す。 */
    void submitUpright(Bitmap image, final long at) {
        if (!take(image, Detection.INPUT)) return;
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    float now = confidence();
                    // 正方形の画素を逆の順に並べると、180度回した画像になる。
                    int n = Detection.INPUT * Detection.INPUT;
                    for (int i = 0, j = n - 1; i < j; i++, j--) {
                        int t = pixels[i];
                        pixels[i] = pixels[j];
                        pixels[j] = t;
                    }
                    final float margin = now - confidence();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (closed) return;
                            busy = false;
                            listener.onUpright(margin, at);
                        }
                    });
                } catch (OrtException | RuntimeException e) {
                    Health.error("ai upright", e);
                    failed();
                }
            }
        });
    }

    private float confidence() throws OrtException {
        try (OrtSession.Result out = runObjects()) {
            return Upright.confidence(Detection.scores(((OnnxTensor) out.get(0)).getFloatBuffer()));
        }
    }

    /** 416×416の、正しい向きの画像（余白は114の灰色）を渡す。 */
    void submitSignals(Bitmap image, final long at) {
        if (!take(image, SignalDecoder.INPUT)) return;
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    final List<SignalDecoder.Signal> found = findSignals();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (closed) return;
                            busy = false;
                            listener.onSignals(found, at);
                        }
                    });
                } catch (OrtException | RuntimeException e) {
                    Health.error("ai signals", e);
                    failed();
                }
            }
        });
    }

    private boolean take(Bitmap image, int size) {
        if (!ready()) return false;
        busy = true;
        image.getPixels(pixels, 0, size, 0, 0, size, size);
        return true;
    }

    void close() {
        closed = true;
        worker.removeCallbacksAndMessages(null);
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    if (objects != null) objects.close();
                    if (signals != null) signals.close();
                } catch (OrtException e) {
                    Health.error("ai close", e);
                }
                objects = signals = null;
            }
        });
        thread.quitSafely();
    }

    private void load(Context context) throws IOException, OrtException {
        Health.event("AI load");
        env = OrtEnvironment.getEnvironment();
        env.setTelemetry(false);
        // ナビで測ったとき、PicoDet は標準、OpenLenda は XNNPACK のほうが速かった。
        try (OrtSession.SessionOptions plain = new OrtSession.SessionOptions();
                OrtSession.SessionOptions xnn = new OrtSession.SessionOptions()) {
            plain.setIntraOpNumThreads(THREADS);
            // 計算を待つ間に、CPUを使い続けないようにする。
            plain.addConfigEntry("session.intra_op.allow_spinning", "0");
            objects = env.createSession(asset(context, "ai/objects.onnx"), plain);
            xnn.addXnnpack(Collections.singletonMap("intra_op_num_threads", "" + THREADS));
            xnn.setIntraOpNumThreads(1);
            xnn.addConfigEntry("session.intra_op.allow_spinning", "0");
            signals = env.createSession(asset(context, "ai/signals.onnx"), xnn);
        }
        objectInput = floats(Detection.INPUT);
        signalInput = floats(SignalDecoder.INPUT);
    }

    private static byte[] asset(Context context, String name) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(5 << 20);
        try (InputStream in = context.getAssets().open(name)) {
            byte[] part = new byte[65536];
            for (int n; (n = in.read(part)) > 0; ) bytes.write(part, 0, n);
        }
        return bytes.toByteArray();
    }

    private static FloatBuffer floats(int size) {
        return ByteBuffer.allocateDirect(size * size * 3 * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer();
    }

    private List<Detection> findObjects(Region region) throws OrtException {
        try (OrtSession.Result out = runObjects()) {
            return Detection.decode(((OnnxTensor) out.get(0)).getFloatBuffer(), region);
        }
    }

    private Detection findCat() throws OrtException {
        try (OrtSession.Result out = runObjects()) {
            return Detection.cat(((OnnxTensor) out.get(0)).getFloatBuffer());
        }
    }

    private OrtSession.Result runObjects() throws OrtException {
        int n = Detection.INPUT * Detection.INPUT;
        for (int i = 0; i < n; i++) {
            int p = pixels[i];
            objectInput.put(i, ((p >> 16 & 255) / 255f - MEAN[0]) / STD[0]);
            objectInput.put(n + i, ((p >> 8 & 255) / 255f - MEAN[1]) / STD[1]);
            objectInput.put(2 * n + i, ((p & 255) / 255f - MEAN[2]) / STD[2]);
        }
        objectInput.rewind();
        Map<String, OnnxTensor> in = new HashMap<>();
        try (OnnxTensor image = OnnxTensor.createTensor(env, objectInput,
                     new long[] {1, 3, Detection.INPUT, Detection.INPUT});
                // 1にすると、枠の位置が320×320の画素で返る。
                OnnxTensor scale = OnnxTensor.createTensor(env, new float[][] {{1, 1}})) {
            in.put("image", image);
            in.put("scale_factor", scale);
            return objects.run(in);
        }
    }

    private List<SignalDecoder.Signal> findSignals() throws OrtException {
        int n = SignalDecoder.INPUT * SignalDecoder.INPUT;
        for (int i = 0; i < n; i++) {
            int p = pixels[i];
            // YOLOX と同じ、青・緑・赤の順で0〜255。
            signalInput.put(i, p & 255);
            signalInput.put(n + i, p >> 8 & 255);
            signalInput.put(2 * n + i, p >> 16 & 255);
        }
        signalInput.rewind();
        try (OnnxTensor image = OnnxTensor.createTensor(env, signalInput,
                     new long[] {1, 3, SignalDecoder.INPUT, SignalDecoder.INPUT});
                OrtSession.Result out = signals.run(Collections.singletonMap("images", image))) {
            return SignalDecoder.decode(((OnnxTensor) out.get(0)).getFloatBuffer());
        }
    }

    private void failed() {
        ui.post(new Runnable() {
            // busy のままにして、失敗を繰り返さない。
            @Override public void run() { if (!closed) listener.onFailed(); }
        });
    }
}
