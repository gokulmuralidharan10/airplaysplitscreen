package com.splitcast.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

import java.io.File;

/** Keeps the AirPlay receiver running and shows the window whenever a phone is mirroring. */
public final class MirrorService extends Service implements NativeServer.Listener {
    private static final String TAG = "SplitCast";
    private static final int NOTIFICATION_ID = 1;
    private static final long WATCHDOG_MS = 5_000;
    private static final long CLIENT_TIMEOUT_MS = 15_000; // phones check in every two seconds
    private static final long TEST_WINDOW_MS = 60_000;

    private static volatile MirrorService current;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable watchdog = this::checkClient;
    private final Runnable endTest = this::endTestWindow;
    private Handler worker; // starts and stops the server, which can block
    private Settings settings;
    private Advertiser advertiser;
    private OverlayWindow window;
    private WindowEditor editor;
    private ShowMuter muter;
    private volatile boolean serverRunning;
    private volatile long lastHeard;

    // The current mirroring session, guarded by this.
    private VideoDecoder video;
    private AudioPlayer audio;
    private boolean paused;

    static MirrorService current() {
        return current;
    }

    static void start(Context context) {
        context.startForegroundService(new Intent(context, MirrorService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(
                new NotificationChannel("receiver", "AirPlay receiver", NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION_ID, new Notification.Builder(this, "receiver")
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("SplitCast is ready for screen mirroring")
                .build());

        settings = new Settings(this);
        advertiser = new Advertiser(this);
        window = new OverlayWindow(this, settings);
        editor = new WindowEditor(main, settings, window, this::applySound,
                () -> ShowMuter.isAllowed(this));
        muter = new ShowMuter(this);
        HandlerThread thread = new HandlerThread("server-control");
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(this::startServer);
        main.postDelayed(watchdog, WATCHDOG_MS);
        current = this;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        current = null;
        main.removeCallbacksAndMessages(null);
        editor.stop();
        window.hide();
        muter.shutdown();
        worker.post(this::stopServer);
        worker.getLooper().quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    boolean isServerRunning() {
        return serverRunning;
    }

    // --- Controls (main thread) ---

    boolean onRemoteKey(KeyEvent event) {
        return editor.onKey(event);
    }

    void applyLayout() {
        window.refresh();
    }

    void applySound() {
        SoundMode mode = settings.soundMode();
        boolean phoneShowing;
        synchronized (this) {
            if (audio != null) audio.setMuted(!mode.playsPhone());
            phoneShowing = video != null && !paused;
        }
        // With the phone gone or locked, the show gets its sound back.
        muter.setActive(phoneShowing && mode == SoundMode.PHONE);
    }

    /** Picks up a changed picture quality, which phones only read when they connect. */
    void restartServer() {
        worker.post(() -> {
            stopServer();
            startServer();
        });
    }

    /** Shows an empty phone-shaped window so the layout can be tried without a phone. */
    void showTestWindow() {
        synchronized (this) {
            if (video != null) return;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) return;
        window.show(498, 1080, surface -> {});
        window.setMessage("SplitCast test\n\nOpen another app.\nThis closes after a minute.");
        main.removeCallbacks(endTest);
        main.postDelayed(endTest, TEST_WINDOW_MS);
    }

    private void endTestWindow() {
        editor.stop();
        window.hide();
    }

    // --- Server (worker thread) ---

    private void startServer() {
        boolean fullHd = settings.fullHd();
        serverRunning = NativeServer.nativeStart(settings.receiverName(), settings.hardwareAddress(),
                new File(getFilesDir(), "airplay.pem").getPath(),
                fullHd ? 1920 : 1280, fullHd ? 1080 : 720, 30, this);
        if (!serverRunning) Log.e(TAG, "AirPlay receiver failed to start");
    }

    private void stopServer() {
        serverRunning = false;
        advertiser.withdrawAll();
        NativeServer.nativeStop();
        endSession();
    }

    private void checkClient() {
        boolean active;
        synchronized (this) {
            active = video != null;
        }
        if (active && SystemClock.elapsedRealtime() - lastHeard > CLIENT_TIMEOUT_MS) {
            Log.w(TAG, "phone stopped responding");
            onConnectionLost();
        }
        main.postDelayed(watchdog, WATCHDOG_MS);
    }

    // --- Session ---

    private void showSession(VideoDecoder decoder, int width, int height) {
        main.removeCallbacks(endTest);
        editor.stop();
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Log.e(TAG, "can't show the window: 'display over other apps' is not allowed");
            return;
        }
        window.show(width, height, decoder::setSurface);
    }

    private void endSession() {
        VideoDecoder oldVideo;
        AudioPlayer oldAudio;
        synchronized (this) {
            oldVideo = video;
            oldAudio = audio;
            video = null;
            audio = null;
            paused = false;
        }
        applySound();
        if (oldAudio != null) oldAudio.shutdown();
        if (oldVideo != null) {
            oldVideo.shutdown(); // before the window takes its surface away
            main.post(() -> {
                editor.stop();
                window.hide();
            });
        }
    }

    // --- NativeServer.Listener (protocol threads) ---

    @Override
    public void onAdvertise(String name, String type, int port, byte[] txt) {
        advertiser.advertise(name, type, port, txt);
    }

    @Override
    public synchronized void onVideoSize(int width, int height) {
        lastHeard = SystemClock.elapsedRealtime();
        if (video != null) {
            video.setSize(width, height);
            main.post(() -> window.setSourceSize(width, height));
            return;
        }
        VideoDecoder decoder = new VideoDecoder(settings.softwareDecoder());
        decoder.setSize(width, height);
        decoder.start();
        video = decoder;
        paused = false;
        applySound();
        main.post(() -> showSession(decoder, width, height));
    }

    @Override
    public synchronized void onVideo(byte[] data, long timeUs) {
        lastHeard = SystemClock.elapsedRealtime();
        if (video != null) video.submit(data, timeUs);
    }

    @Override
    public synchronized void onVideoPaused(boolean paused) {
        this.paused = paused;
        applySound();
        main.post(() -> window.setConcealed(paused));
    }

    @Override
    public synchronized void onAudioFormat(int compressionType) {
        if (compressionType != AudioPlayer.AAC_ELD) {
            Log.w(TAG, "ignoring audio-only stream, type " + compressionType);
            return;
        }
        if (audio != null) return;
        audio = new AudioPlayer(!settings.soundMode().playsPhone());
        audio.start();
    }

    @Override
    public synchronized void onAudio(byte[] data, long timeUs) {
        if (audio != null) audio.submit(data);
    }

    @Override
    public synchronized void onVolume(double level) {
        if (audio != null) audio.setVolume(level);
    }

    @Override
    public void onFeedback() {
        lastHeard = SystemClock.elapsedRealtime();
    }

    @Override
    public void onMirrorStop() {
        endSession();
    }

    @Override
    public void onConnectionLost() {
        worker.post(() -> {
            endSession();
            NativeServer.nativeReset();
        });
    }
}
