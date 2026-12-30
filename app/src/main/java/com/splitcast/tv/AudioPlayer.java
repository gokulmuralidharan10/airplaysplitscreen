package com.splitcast.tv;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Plays the phone's sound mixed in with the TV's. It never asks for audio focus, because that
 * would pause whatever is being watched.
 */
final class AudioPlayer extends Thread {
    private static final String TAG = "SplitCast";
    static final int AAC_ELD = 8;
    private static final int SAMPLE_RATE = 44100;
    /** AudioSpecificConfig for AAC-ELD, 44.1 kHz stereo, 480 samples per frame. */
    private static final byte[] AAC_ELD_CONFIG = {(byte) 0xf8, (byte) 0xe8, 0x50, 0x00};

    private final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(40); // about 0.4 s
    private volatile boolean running = true;
    private volatile boolean muted;
    private volatile float volume = 1f;
    private long frames;

    AudioPlayer(boolean muted) {
        super("audio-player");
        this.muted = muted;
    }

    void setMuted(boolean muted) {
        this.muted = muted;
    }

    void setVolume(double volume) {
        this.volume = (float) volume;
    }

    void submit(byte[] packet) {
        if (muted || !isAacEld(packet)) return;
        while (!queue.offer(packet)) queue.poll(); // drop the oldest to stay close to live
    }

    /** AAC-ELD frames start 0x8c-0x8e on current iOS and 0x80-0x82 on old versions. */
    private static boolean isAacEld(byte[] packet) {
        return (packet[0] & 0xf0) == 0x80;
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
        while (running) {
            MediaCodec codec = null;
            AudioTrack track = null;
            try {
                // Hold no audio output while muted, so the TV app's sound is left alone.
                while (muted) Thread.sleep(100);
                codec = openCodec();
                track = openTrack();
                track.play();
                while (running && !muted) step(codec, track);
            } catch (InterruptedException e) {
                return;
            } catch (IllegalStateException | IOException | UnsupportedOperationException e) {
                if (!running) return;
                Log.e(TAG, "audio failed; restarting it", e);
                try {
                    Thread.sleep(500);
                } catch (InterruptedException stop) {
                    return;
                }
            } finally {
                if (codec != null) codec.release();
                if (track != null) track.release();
            }
        }
    }

    private void step(MediaCodec codec, AudioTrack track) throws InterruptedException {
        byte[] packet = queue.poll(10, TimeUnit.MILLISECONDS);
        if (packet != null) {
            int in = codec.dequeueInputBuffer(10_000);
            if (in >= 0) {
                ByteBuffer input = codec.getInputBuffer(in);
                input.clear();
                input.put(packet);
                codec.queueInputBuffer(in, 0, packet.length, frames++ * 480 * 1_000_000 / SAMPLE_RATE, 0);
            }
        }
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int out;
        while ((out = codec.dequeueOutputBuffer(info, 0)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
            if (out < 0) continue;
            if (info.size > 0 && !muted) {
                ByteBuffer pcm = codec.getOutputBuffer(out);
                pcm.position(info.offset).limit(info.offset + info.size);
                track.setVolume(volume);
                track.write(pcm, info.size, AudioTrack.WRITE_BLOCKING);
            }
            codec.releaseOutputBuffer(out, false);
        }
    }

    private static MediaCodec openCodec() throws IOException {
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2);
        format.setByteBuffer("csd-0", ByteBuffer.wrap(AAC_ELD_CONFIG));
        MediaCodec codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(format, null, null, 0);
        codec.start();
        return codec;
    }

    private static AudioTrack openTrack() {
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build();
        int min = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        return new AudioTrack.Builder()
                .setAudioFormat(format)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build())
                .setBufferSizeInBytes(min * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
    }
}
