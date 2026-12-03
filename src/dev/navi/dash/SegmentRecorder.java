package dev.navi.dash;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 映像だけを、1分ごとの MP4 に分けて保存する。音声は録らない。
 * 圧縮は止めずに書き込み先だけを替えるので、区切りでコマを落とさない。
 * 電源が急に切れると、書き込み中の最後の1本は再生できないことがある。
 */
class SegmentRecorder {
    interface Files {
        /** 次の保存先。空きがなければ null。current は、書き込みを終えたばかりのファイル。 */
        File next(File current);
    }

    interface Listener { void onError(); }

    private static final String TYPE = MediaFormat.MIMETYPE_VIDEO_AVC;

    private final HandlerThread thread = new HandlerThread("record");
    private final CountDownLatch ended = new CountDownLatch(1);
    private final SegmentClock clock = new SegmentClock();
    private final Files files;
    private final Listener listener;
    private final int rotation;
    private final MediaCodec codec;
    private final Surface input;

    // ここから下は、録画用のスレッドだけで使う。
    private MediaFormat format;
    private MediaMuxer muxer;
    private File file;
    private int track, samples;
    private boolean broken;

    SegmentRecorder(int width, int height, int bitrate, int fps, int rotation,
            Files files, Listener listener) throws IOException {
        this.files = files;
        this.listener = listener;
        this.rotation = rotation;
        MediaFormat f = MediaFormat.createVideoFormat(TYPE, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        codec = MediaCodec.createEncoderByType(TYPE);
        Surface surface = null;
        try {
            thread.start();
            codec.setCallback(new Callback(), new Handler(thread.getLooper()));
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = codec.createInputSurface();
            codec.start();
        } catch (RuntimeException e) {
            codec.release();
            if (surface != null) surface.release();
            thread.quitSafely();
            throw e;
        }
        input = surface;
    }

    Surface input() { return input; }

    /** 最後のコマまで書いてから閉じる。 */
    void stop() {
        try {
            codec.signalEndOfInputStream();
            ended.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // すでに止まっている場合。下でファイルを閉じる。
        }
        final CountDownLatch closed = new CountDownLatch(1);
        new Handler(thread.getLooper()).post(new Runnable() {
            @Override public void run() {
                broken = true;
                closeFile();
                closed.countDown();
            }
        });
        try {
            closed.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            codec.stop();
        } catch (RuntimeException e) {
            // エラーの後は止められないことがある。
        }
        codec.release();
        input.release();
        thread.quitSafely();
    }

    private void write(MediaCodec c, int index, MediaCodec.BufferInfo info) throws IOException {
        long time = info.presentationTimeUs;
        boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
        SegmentClock.Action action = clock.next(time, key);
        if (action == SegmentClock.Action.SKIP) return;
        if (action == SegmentClock.Action.NEW_FILE) openFile();
        if (clock.askKey(time)) {
            Bundle ask = new Bundle();
            ask.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            c.setParameters(ask);
        }
        ByteBuffer data = c.getOutputBuffer(index);
        if (data == null) return;
        data.position(info.offset);
        data.limit(info.offset + info.size);
        MediaCodec.BufferInfo out = new MediaCodec.BufferInfo();
        out.set(info.offset, info.size, clock.inFile(time),
                info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME);
        muxer.writeSampleData(track, data, out);
        samples++;
    }

    private void openFile() throws IOException {
        if (format == null) throw new IOException("映像の形式が分かりません");
        File last = file;
        closeFile();
        File next = files.next(last);
        if (next == null) throw new IOException("空き容量が足りません");
        file = next;
        samples = 0;
        muxer = new MediaMuxer(next.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        muxer.setOrientationHint(rotation);
        track = muxer.addTrack(format);
        muxer.start();
    }

    private void closeFile() {
        if (muxer != null) {
            try {
                if (samples > 0) muxer.stop();
            } catch (RuntimeException e) {
                // 容量不足などで、最後まで書けなかった場合。
            }
            try {
                muxer.release();
            } catch (RuntimeException e) {
                // 閉じるときの失敗は、次の録画に影響させない。
            }
            muxer = null;
        }
        // 1コマもないファイルだけを消す。
        if (file != null && samples == 0) file.delete();
        file = null;
    }

    private void failed(Exception e) {
        if (broken) return;
        Health.error("recorder", e);
        broken = true;
        closeFile();
        ended.countDown();
        listener.onError();
    }

    private class Callback extends MediaCodec.Callback {
        @Override public void onInputBufferAvailable(MediaCodec c, int index) { }

        @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat f) { format = f; }

        @Override public void onError(MediaCodec c, MediaCodec.CodecException e) { failed(e); }

        @Override
        public void onOutputBufferAvailable(MediaCodec c, int index, MediaCodec.BufferInfo info) {
            boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
            try {
                if (!broken && !config && info.size > 0) write(c, index, info);
            } catch (IOException | RuntimeException e) {
                failed(e);
            }
            try {
                c.releaseOutputBuffer(index, false);
            } catch (RuntimeException e) {
                // 止めている途中に届いた場合。
            }
            if (end) ended.countDown();
        }
    }
}
