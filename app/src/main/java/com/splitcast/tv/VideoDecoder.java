package com.splitcast.tv;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Decodes the mirrored H.264 stream onto a surface as soon as frames arrive.
 *
 * <p>The phone sends a key frame only at the start and when the picture changes shape, so frames
 * are never skipped before decoding: they queue up until the surface exists, and when we fall
 * behind it is the drawing that gets skipped.
 */
final class VideoDecoder extends Thread {
    private static final String TAG = "SplitCast";
    private static final String MIME = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final int MAX_QUEUE = 900;
    private static final int LATE_QUEUE = 4;
    private static final long MAX_DRAW_GAP_MS = 100;
    private static final int MAX_FRAME_BYTES = 4 << 20;

    private static final class Frame {
        final byte[] data;
        final long timeUs;

        Frame(byte[] data, long timeUs) {
            this.data = data;
            this.timeUs = timeUs;
        }
    }

    private final LinkedBlockingQueue<Frame> queue = new LinkedBlockingQueue<>();
    private final boolean preferSoftware;
    private volatile int width = 1920;
    private volatile int height = 1080;
    private volatile boolean running = true;
    private Surface surface;

    private MediaCodec codec;
    private byte[][] parameterSets;
    private long lastDrawn;

    VideoDecoder(boolean preferSoftware) {
        super("video-decoder");
        this.preferSoftware = preferSoftware;
    }

    void setSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    /** Frames arriving before this is called wait in the queue. */
    synchronized void setSurface(Surface surface) {
        this.surface = surface;
        notifyAll();
    }

    void submit(byte[] data, long timeUs) {
        if (queue.size() >= MAX_QUEUE) {
            // Hopelessly behind. Start over at the next key frame.
            Log.w(TAG, "video queue overflow");
            queue.clear();
        }
        queue.add(new Frame(data, timeUs));
    }

    void shutdown() {
        running = false;
        interrupt();
        try {
            join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void run() {
        try {
            synchronized (this) {
                while (surface == null) wait();
            }
            while (running) {
                Frame frame = queue.poll(5, TimeUnit.MILLISECONDS);
                try {
                    if (frame != null) decode(frame);
                    if (codec != null) drain();
                } catch (IllegalStateException | IOException e) {
                    Log.e(TAG, "video decoder failed; waiting for the next key frame", e);
                    releaseCodec();
                }
            }
        } catch (InterruptedException e) {
            // shutting down
        } finally {
            releaseCodec();
        }
    }

    private void decode(Frame frame) throws IOException {
        byte[][] sets = H264.parameterSets(frame.data);
        if (sets != null && (codec == null || !Arrays.deepEquals(sets, parameterSets))) {
            releaseCodec();
            openCodec(sets);
        }
        if (codec == null) return; // nothing to decode from until a key frame arrives

        int index;
        while ((index = codec.dequeueInputBuffer(5000)) < 0) {
            if (!running) return;
            drain();
        }
        ByteBuffer input = codec.getInputBuffer(index);
        if (input == null || input.capacity() < frame.data.length) {
            codec.queueInputBuffer(index, 0, 0, frame.timeUs, 0);
            Log.w(TAG, "dropped oversized frame: " + frame.data.length);
            return;
        }
        input.clear();
        input.put(frame.data);
        codec.queueInputBuffer(index, 0, frame.data.length, frame.timeUs, 0);
    }

    private void drain() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int index;
        while ((index = codec.dequeueOutputBuffer(info, 0)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
            if (index < 0) continue;
            // When behind, skip drawing to catch up, but never let the picture freeze.
            long now = SystemClock.elapsedRealtime();
            boolean draw = queue.size() < LATE_QUEUE || now - lastDrawn >= MAX_DRAW_GAP_MS;
            if (draw) lastDrawn = now;
            codec.releaseOutputBuffer(index, draw);
        }
    }

    private void openCodec(byte[][] sets) throws IOException {
        MediaFormat format = MediaFormat.createVideoFormat(MIME, width, height);
        format.setByteBuffer("csd-0", ByteBuffer.wrap(sets[0]));
        format.setByteBuffer("csd-1", ByteBuffer.wrap(sets[1]));
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_FRAME_BYTES);
        format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);

        String software = preferSoftware ? findSoftwareDecoder() : null;
        codec = software != null ? MediaCodec.createByCodecName(software) : MediaCodec.createDecoderByType(MIME);
        codec.configure(format, surface, null, 0);
        codec.start();
        parameterSets = sets;
        Log.i(TAG, "video decoder " + codec.getName() + " at " + width + "x" + height);
    }

    private static String findSoftwareDecoder() {
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (info.isEncoder() || !Arrays.asList(info.getSupportedTypes()).contains(MIME)) continue;
            // isSoftwareOnly() needs Android 10; the platform's own codecs have fixed name prefixes.
            if (info.getName().startsWith("c2.android.") || info.getName().startsWith("OMX.google.")) {
                return info.getName();
            }
        }
        return null;
    }

    private void releaseCodec() {
        if (codec != null) codec.release();
        codec = null;
    }
}
