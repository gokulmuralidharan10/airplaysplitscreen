package com.splitcast.tv;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Runs the native receiver on a desktop and records what a client sends. */
public final class HostTest implements NativeServer.Listener {
    private final FileOutputStream video;
    private int sounds;
    private int soundHash;
    private int frames, sizes, stops;
    private long lastTime = Long.MIN_VALUE;

    private HostTest(String path) throws IOException {
        video = new FileOutputStream(path);
    }

    public static void main(String[] args) throws Exception {
        HostTest test = new HostTest(args[0]);
        byte[] address = {0x02, 1, 2, 3, 4, (byte) 0xff};
        for (int run = 0; run < 2; run++) { // starting again must work after a stop
            if (!NativeServer.nativeStart("Host Test", address, args[1], 1920, 1080, 30, test)) {
                throw new IllegalStateException("did not start");
            }
            if (run == 0) NativeServer.nativeStop();
        }
        while (System.in.read() != -1) NativeServer.nativeReset(); // each input byte is a reset
        NativeServer.nativeStop();
        System.out.printf("RESULT frames=%d sizes=%d stops=%d%n", test.frames, test.sizes, test.stops);
        System.out.printf("SOUND packets=%d hash=%d%n", test.sounds, test.soundHash);
    }

    @Override public void onAdvertise(String name, String type, int port, byte[] txt) {
        System.out.println("ADVERTISE " + type + " " + port + " " + name + " " + TxtRecord.parse(txt));
    }

    @Override public synchronized void onVideoSize(int width, int height) {
        sizes++;
        System.out.println("SIZE " + width + "x" + height);
    }

    @Override public synchronized void onVideo(byte[] data, long timeUs) {
        if (timeUs <= lastTime) System.out.println("TIME WENT BACKWARDS");
        lastTime = timeUs;
        if (H264.parameterSets(data) != null) System.out.println("KEYFRAME at frame " + frames);
        frames++;
        try {
            video.write(data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override public void onVideoPaused(boolean paused) { System.out.println("PAUSED " + paused); }
    @Override public void onAudioFormat(int type) { System.out.println("AUDIO " + type); }
    @Override public synchronized void onAudio(byte[] data, long timeUs) {
        sounds++;
        soundHash += java.util.Arrays.hashCode(data); // the sum doesn't depend on order
    }
    @Override public void onVolume(double level) {}
    @Override public void onFeedback() {}
    @Override public synchronized void onMirrorStop() {
        stops++;
        lastTime = Long.MIN_VALUE; // the next session has its own clock
        System.out.println("STOP");
    }
    @Override public void onConnectionLost() { System.out.println("LOST"); }
}
