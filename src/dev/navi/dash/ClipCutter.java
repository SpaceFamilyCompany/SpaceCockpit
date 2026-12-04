package dev.navi.dash;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * 録画（約1分）から、場面の前後だけを、圧縮し直さずに切り出す。録画は1秒ごとにキーフレームがあるので、
 * 始めは「その前のキーフレーム」になる（最大1秒早く始まる）。
 */
final class ClipCutter {
    private ClipCutter() { }

    /** src の fromMs〜toMs（録画の頭からのミリ秒）を dst に書く。書けたら true。 */
    static boolean cut(File src, long fromMs, long toMs, File dst) {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        boolean ok = false;
        try {
            ex.setDataSource(src.getAbsolutePath());
            int track = -1;
            MediaFormat format = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    track = i;
                    format = f;
                    break;
                }
            }
            if (track < 0) return false;
            ex.selectTrack(track);
            ex.seekTo(Math.max(0, fromMs) * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            mux = new MediaMuxer(dst.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int out = mux.addTrack(format);
            mux.start();
            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long first = -1;
            int frames = 0;
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                long t = ex.getSampleTime();
                if (t > toMs * 1000) break;
                if (first < 0) first = t;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = t - first;
                info.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                mux.writeSampleData(out, buf, info);
                frames++;
                ex.advance();
            }
            ok = frames > 0;
        } catch (IOException | RuntimeException e) {
            Health.event("CLIP failed " + e.getClass().getSimpleName());
            ok = false;
        } finally {
            ex.release();
            if (mux != null) {
                try {
                    mux.stop();
                } catch (RuntimeException e) {
                    ok = false;
                }
                mux.release();
            }
        }
        if (!ok) dst.delete();
        return ok;
    }
}
