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
    private final RecordingStore store;

    private CameraDevice camera;
    private CameraCaptureSession session;
    private SegmentRecorder recorder;
    private Surface previewSurface;
    private boolean recording;
    private Size size;
    /** 開き直すたびに増やし、前のカメラからの通知を無視する。 */
    private int generation;

    DriveCamera(Context context, Handler handler, Listener listener) {
        this.context = context;
        this.handler = handler;
        this.listener = listener;
        manager = context.getSystemService(CameraManager.class);
        File base = context.getExternalFilesDir("drive");
        store = new RecordingStore(base != null ? base : new File(context.getFilesDir(), "drive"));
    }

    Size size() { return size; }

    Size recordSize() { return recordSize; }

    /** 次に録画を始めるときの画質。 */
    void setQuality(QualityPolicy.Level level) { quality = level; }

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
            String id = ids[Math.floorMod(index, ids.length)];
            CameraCharacteristics info = manager.getCameraCharacteristics(id);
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
        Integer sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
        Integer facing = info.get(CameraCharacteristics.LENS_FACING);
        int screen = 90 * context.getSystemService(DisplayManager.class)
                .getDisplay(Display.DEFAULT_DISPLAY).getRotation();
        int base = sensor == null ? 0 : sensor;
        boolean front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
        final long need = segment() * 2;
        recorder = new SegmentRecorder(recordSize.getWidth(), recordSize.getHeight(),
                quality.bitrate, FPS,
                Math.floorMod(front ? base + screen : base - screen, 360),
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

    private File newFile(File current) { return newFile(current, segment() * 2); }

    private File newFile(File current, long need) {
        if (!store.ready()) return null;
        SimpleDateFormat stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US);
        File file = store.file(stamp.format(new Date()));
        // 書き終えたばかりの1本は残す。
        return store.makeRoom(need, file.getParentFile().getUsableSpace(), current) ? file : null;
    }

    private void startSession(final List<Surface> targets, final boolean record, final int mine) {
        try {
            final CaptureRequest.Builder request = camera.createCaptureRequest(
                    record ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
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
                        fail("カメラを始められません");
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    if (mine == generation) fail("この組み合わせでは使えません");
                }
            }));
        } catch (CameraAccessException | RuntimeException e) {
            fail("カメラを始められません");
        }
    }

    private void fail(String message) {
        close();
        listener.onState(false, message);
    }

    void close() {
        generation++;
        recording = false;
        // 録画用の映像の出口がなくなる前に、カメラを止める。
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
        if (recorder != null) { recorder.stop(); recorder = null; }
        if (previewSurface != null) { previewSurface.release(); previewSurface = null; }
    }
}
