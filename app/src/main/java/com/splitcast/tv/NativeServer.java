package com.splitcast.tv;

/** The AirPlay receiver, implemented in C on top of UxPlay's protocol library. */
final class NativeServer {
    /** Called on protocol threads; implementations must return quickly. */
    interface Listener {
        void onAdvertise(String name, String type, int port, byte[] txt);
        void onVideoSize(int width, int height);
        /** One H.264 access unit with start codes; key frames may begin with SPS and PPS. */
        void onVideo(byte[] data, long timeUs);
        void onVideoPaused(boolean paused);
        /** AirPlay compression type: 2 ALAC, 4 AAC-LC, 8 AAC-ELD. */
        void onAudioFormat(int compressionType);
        void onAudio(byte[] data, long timeUs);
        void onVolume(double level);
        void onFeedback();
        void onMirrorStop();
        void onConnectionLost();
    }

    static {
        System.loadLibrary("splitcast");
    }

    static native boolean nativeStart(String name, byte[] hwAddress, String keyFile,
            int width, int height, int fps, Listener listener);

    static native void nativeStop();

    /** Drops all clients but keeps listening. Never call from a {@link Listener} method. */
    static native void nativeReset();

    private NativeServer() {}
}
