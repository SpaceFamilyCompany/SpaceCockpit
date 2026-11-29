package dev.navi.dash;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;

import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** ナビの中だけで人や車を見つける。映像の保存も送信もしない。優先度を下げて、録画を優先する。 */
class Detector {
    interface Listener {
        void onResult(List<Detection> found, long at);
        void onFailed();
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread thread =
            new HandlerThread("ai", Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler worker;
    private final Listener listener;
    private final int[] pixels = new int[Detection.INPUT * Detection.INPUT];
    private boolean busy, closed;

    // ここから下は、AI用のスレッドだけで使う。
    private Interpreter ai;
    private ByteBuffer input, boxes, scores;
    private int boxIndex, scoreIndex;

    Detector(final Context context, Listener listener) {
        this.listener = listener;
        thread.start();
        worker = new Handler(thread.getLooper());
        busy = true;
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    load(context);
                    done(null, 0);
                } catch (IOException | RuntimeException | LinkageError e) {
                    failed();
                }
            }
        });
    }

    boolean ready() { return !busy && !closed; }

    /** 320×320の、正しい向きの画像を渡す。画素はここでコピーする。 */
    void submit(Bitmap image, final long at) {
        if (!ready()) return;
        busy = true;
        image.getPixels(pixels, 0, Detection.INPUT, 0, 0, Detection.INPUT, Detection.INPUT);
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    done(detect(), at);
                } catch (RuntimeException e) {
                    failed();
                }
            }
        });
    }

    void close() {
        closed = true;
        worker.removeCallbacksAndMessages(null);
        worker.post(new Runnable() {
            @Override public void run() {
                if (ai != null) ai.close();
                ai = null;
            }
        });
        thread.quitSafely();
    }

    private void load(Context context) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(5 << 20);
        try (InputStream in = context.getAssets().open("ai/detect.tflite")) {
            byte[] part = new byte[65536];
            for (int n; (n = in.read(part)) > 0; ) bytes.write(part, 0, n);
        }
        ByteBuffer model = direct(bytes.size());
        model.put(bytes.toByteArray()).rewind();
        ai = new Interpreter(model, new Interpreter.Options().setNumThreads(2));
        boxIndex = ai.getOutputTensor(0).shape()[2] == 4 ? 0 : 1;
        scoreIndex = 1 - boxIndex;
        input = direct(Detection.INPUT * Detection.INPUT * 3);
        boxes = direct(Detection.ANCHORS * 4 * 4);
        scores = direct(Detection.ANCHORS * Detection.CLASSES * 4);
        // 形が違うモデルを、間違った計算で使わない。
        if (ai.getInputTensor(0).numBytes() != input.capacity()
                || ai.getOutputTensor(boxIndex).numBytes() != boxes.capacity()
                || ai.getOutputTensor(scoreIndex).numBytes() != scores.capacity()) {
            throw new IllegalStateException("モデルの形が違います");
        }
    }

    private static ByteBuffer direct(int size) {
        return ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    }

    private List<Detection> detect() {
        input.rewind();
        for (int p : pixels) {
            input.put((byte) (p >> 16));
            input.put((byte) (p >> 8));
            input.put((byte) p);
        }
        input.rewind();
        boxes.rewind();
        scores.rewind();
        Map<Integer, Object> out = new HashMap<>();
        out.put(boxIndex, boxes);
        out.put(scoreIndex, scores);
        ai.runForMultipleInputsOutputs(new Object[] {input}, out);
        boxes.rewind();
        scores.rewind();
        return Detection.decode(boxes.asFloatBuffer(), scores.asFloatBuffer());
    }

    private void done(final List<Detection> found, final long at) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (closed) return;
                busy = false;
                if (found != null) listener.onResult(found, at);
            }
        });
    }

    private void failed() {
        ui.post(new Runnable() {
            // busy のままにして、失敗を繰り返さない。
            @Override public void run() { if (!closed) listener.onFailed(); }
        });
    }
}
