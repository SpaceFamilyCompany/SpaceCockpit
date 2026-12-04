package dev.navi.dash;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.display.DisplayManager;
import android.media.MediaCodec;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.view.Display;
import android.view.Surface;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * カメラの表示と録画。片方だけでも、両方同時でも使える。
 * 音声は録らず、送信もしない。録画はこのアプリの保存場所に入れ、古いものから消す。
 * 表示と録画を切り替えると、録画は新しいファイルに分かれ、その間の短い時間は録画されない。
 */
class DriveCamera {
    interface Listener { void onState(boolean recording, String message); }

    private static final int FPS = 30;

    private QualityPolicy.Level quality = QualityPolicy.Level.HD;
    /** 録画のサイズ。画面に出す映像（size）は、負荷を抑えるため720pまでにする。 */
    private Size recordSize;

    private final Context context;
    private final Handler handler;
    private final Listener listener;
    private final CameraManager manager;
    private RecordingStore store;
    private final Context appContext;
    /** 車内カメラか。ファイル名に -in を付け、向きは前のカメラと同じに扱う。 */
    private final boolean cabin;
    /** 車内のカメラを上下逆に取り付けたとき、録画を180度回して残す。次に開いたときから効く。 */
    private volatile boolean flip;
    private File writing;
    /** 今の1本を、残す場所へ移したか。 */
    private File kept;

    private CameraDevice camera;
    private CameraCaptureSession session;
    private SegmentRecorder recorder;
    private Surface previewSurface;
    private CaptureRequest.Builder request;
    private Range<Integer> evRange;
    private Range<Integer>[] rates;
    private float evStep;
    private int exposure = Exposure.DEFAULT;
    private boolean recording;
    private Size size;
    /** 開き直すたびに増やし、前のカメラからの通知を無視する。 */
    private int generation;

    void flip(boolean on) { flip = on; }

    DriveCamera(Context context, Handler handler, boolean cabin, Listener listener) {
        this.cabin = cabin;
        this.context = context;
        this.handler = handler;
        this.listener = listener;
        manager = context.getSystemService(CameraManager.class);
        appContext = context.getApplicationContext();
        store = pickStore(context);
        Health.event("RECORD dir " + (store.onSd() ? "sd" : "internal"));
    }

    /**
     * 録画の置き場所。SDカードが入っていれば、SDカードのこのアプリの場所（40GBまで）。
     * なければ本体（4GBまで）。所長の希望（2026-12-03）：学習用に、録画を多く残す。
     */
    static RecordingStore pickStore(Context context) {
        File[] all = context.getExternalFilesDirs("drive");
        for (File f : all) {
            if (f == null) continue;
            try {
                if (android.os.Environment.isExternalStorageRemovable(f)
                        && android.os.Environment.MEDIA_MOUNTED.equals(android.os.Environment.getExternalStorageState(f))) {
                    return new RecordingStore(f, RecordingStore.SD_MAX_BYTES, true);
                }
            } catch (IllegalArgumentException e) {
                // まだ認識されていない場所（SDカードの準備中）。本体を使い、次のファイルで選び直す。
            }
        }
        File base = context.getExternalFilesDir("drive");
        return new RecordingStore(base != null ? base : new File(context.getFilesDir(), "drive"));
    }

    Size size() { return size; }

    Size recordSize() { return recordSize; }

    /** 次に録画を始めるときの画質。 */
    void setQuality(QualityPolicy.Level level) { quality = level; }

    /** 明るさを変える。録画は止めない。 */
    void setExposure(int level) {
        exposure = level;
        if (session == null || request == null) return;
        try {
            applyExposure();
            session.setRepeatingRequest(request.build(), null, handler);
        } catch (CameraAccessException | RuntimeException e) {
            Health.error("camera exposure", e);
        }
    }

    /** FPS までで、いちばん速い設定。同じ速さなら、下がりにくいほう。指定しないと、この機種は20fpsになる。 */
    private Range<Integer> fastest() {
        Range<Integer> best = null;
        if (rates != null) for (Range<Integer> r : rates) {
            if (r.getUpper() > FPS) continue;
            if (best == null || r.getUpper() > best.getUpper()
                    || (r.getUpper().equals(best.getUpper()) && r.getLower() > best.getLower())) {
                best = r;
            }
        }
        return best;
    }

    private void applyExposure() {
        int value = evRange == null ? 0
                : Exposure.index(exposure, evRange.getLower(), evRange.getUpper(), evStep);
        request.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, value);
        Health.event("EXPOSURE level=" + exposure + " value=" + value + " range=" + evRange
                + " step=" + evStep);
    }

    /** 1つのファイルの大きさ（約1分）。 */
    private long segment() { return quality.bitrate / 8L * 60; }

    /** preview が null なら表示せず、record が false なら録画しない。 */
    void update(int index, SurfaceTexture preview, final boolean record) {
        close();
        if (preview == null && !record) {
            listener.onState(false, "");
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            fail("カメラの許可がありません");
            return;
        }
        final int mine = generation;
        try {
            String[] ids = manager.getCameraIdList();
            if (ids.length == 0) {
                fail("カメラが見つかりません");
                return;
            }
            // 車内カメラがないときに、前のカメラを代わりに開かない。
            if (index >= ids.length) {
                fail("カメラが見つかりません");
                return;
            }
            String id = ids[index];
            CameraCharacteristics info = manager.getCameraCharacteristics(id);
            evRange = info.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            rates = info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            Rational step = info.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
            evStep = step == null ? 0 : step.floatValue();
            size = choose(info, false, 1280, 720);
            recordSize = record ? choose(info, true, quality.width, quality.height) : null;
            if (size == null || (record && recordSize == null)) {
                fail("使える映像サイズがありません");
                return;
            }
            final List<Surface> targets = new ArrayList<>();
            if (preview != null) {
                preview.setDefaultBufferSize(size.getWidth(), size.getHeight());
                previewSurface = new Surface(preview);
                targets.add(previewSurface);
            }
            if (record) {
                prepareRecorder(info, mine);
                targets.add(recorder.input());
            }
            manager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice device) {
                    if (mine != generation) { device.close(); return; }
                    camera = device;
                    startSession(targets, record, mine);
                }
                @Override public void onDisconnected(CameraDevice device) {
                    device.close();
                    if (mine == generation) fail("カメラが切断されました");
                }
                @Override public void onError(CameraDevice device, int error) {
                    device.close();
                    if (mine == generation) fail("カメラのエラー: " + error);
                }
            }, handler);
        } catch (CameraAccessException | IOException | RuntimeException e) {
            Health.error("camera open", e);
            fail("カメラを始められません");
        }
    }

    private Size choose(CameraCharacteristics info, boolean record, int maxW, int maxH) {
        StreamConfigurationMap map =
                info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return null;
        Size[] sizes = record ? map.getOutputSizes(MediaCodec.class)
                : map.getOutputSizes(SurfaceTexture.class);
        Size best = null;
        if (sizes == null) return null;
        for (Size s : sizes) {
            if (s.getWidth() > maxW || s.getHeight() > maxH) continue;
            // YouTube でも使いやすいように、16:9 だけを使う。
            if (s.getWidth() * 9 != s.getHeight() * 16) continue;
            if (best == null || s.getWidth() * s.getHeight() > best.getWidth() * best.getHeight()) {
                best = s;
            }
        }
        return best;
    }

    private void prepareRecorder(CameraCharacteristics info, final int mine) throws IOException {
        // 始める前に、空きがあるかを確かめる。
        if (newFile(null) == null) throw new IOException("空き容量が足りません");
        forget();
        Integer sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
        Integer facing = info.get(CameraCharacteristics.LENS_FACING);
        int screen = 90 * context.getSystemService(DisplayManager.class)
                .getDisplay(Display.DEFAULT_DISPLAY).getRotation();
        int base = sensor == null ? 0 : sensor;
        // この機種の2台目は「前面」と名乗るが、つないだ外部カメラなので向きは1台目と同じにする。
        boolean front = !cabin && facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
        final long need = segment() * 2;
        recorder = new SegmentRecorder(recordSize.getWidth(), recordSize.getHeight(),
                quality.bitrate, FPS,
                Math.floorMod((front ? base + screen : base - screen) + (flip ? 180 : 0), 360),
                new SegmentRecorder.Files() {
                    @Override public File next(File current) { return newFile(current, need); }
                }, new SegmentRecorder.Listener() {
                    @Override public void onError() {
                        handler.post(new Runnable() {
                            @Override public void run() {
                                if (mine == generation) fail("録画が止まりました（空き容量を確認）");
                            }
                        });
                    }
                });
    }

    /** 今書いている車内の録画を、自動で消えない場所へ移す。 */
    synchronized boolean keep(File dir) {
        if (!recording || writing == null || writing.equals(kept)) return false;
        if (!TomShots.keep(writing, dir)) return false;
        kept = writing;
        return true;
    }

    private File newFile(File current) { return newFile(current, segment() * 2); }

    private File newFile(File current, long need) {
        // 車のエンジンをかけた直後は、SDカードがまだ使えず本体に書き始めることがある（2026-12-04、東京を走った1時間が
        // 本体の4GBに入って上書きされかけた）。新しいファイルを作るたびに選び直し、SDカードが使えるようになったら移る。
        if (!store.onSd()) {
            RecordingStore again = pickStore(appContext);
            if (again.onSd()) {
                store = again;
                Health.event("RECORD dir sd (late mount)");
            }
        }
        if (!store.ready()) return null;
        SimpleDateFormat stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US);
        File file = store.file(stamp.format(new Date()) + (cabin ? "-in" : ""));
        // 書き終えたばかりの1本は残す。
        if (!store.makeRoom(need, file.getParentFile().getUsableSpace(), current)) return null;
        forget();
        writing = file;
        RecordingStore.WRITING.add(file);
        return file;
    }

    private void forget() {
        if (writing != null) RecordingStore.WRITING.remove(writing);
        writing = null;
    }

    private void startSession(final List<Surface> targets, final boolean record, final int mine) {
        try {
            request = camera.createCaptureRequest(
                    record ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
            applyExposure();
            Range<Integer> rate = fastest();
            if (rate != null) request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, rate);
            Health.event("FPS target=" + rate);
            List<OutputConfiguration> outputs = new ArrayList<>();
            for (Surface s : targets) {
                request.addTarget(s);
                outputs.add(new OutputConfiguration(s));
            }
            camera.createCaptureSession(new SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR, outputs, context.getMainExecutor(),
                    new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    if (mine != generation) { s.close(); return; }
                    session = s;
                    try {
                        s.setRepeatingRequest(request.build(), null, handler);
                        recording = record;
                        listener.onState(recording, "");
                    } catch (CameraAccessException | RuntimeException e) {
                        Health.error("camera request", e);
                        fail("カメラを始められません");
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    if (mine == generation) fail("この組み合わせでは使えません");
                }
            }));
        } catch (CameraAccessException | RuntimeException e) {
            Health.error("camera session", e);
            fail("カメラを始められません");
        }
    }

    private void fail(String message) {
        close();
        listener.onState(false, message);
    }

    void close() {
        long begin = SystemClock.elapsedRealtime();
        generation++;
        recording = false;
        request = null;
        // 録画用の映像の出口がなくなる前に、カメラを止める。
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
        if (recorder != null) { recorder.stop(); recorder = null; }
        forget();
        if (previewSurface != null) { previewSurface.release(); previewSurface = null; }
        // 画面のスレッドで待つので、長くかかったときは残す。
        long took = SystemClock.elapsedRealtime() - begin;
        if (took >= 300) Health.event("SLOW camera close ms=" + took);
    }
}
