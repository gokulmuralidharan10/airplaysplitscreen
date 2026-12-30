package com.splitcast.tv;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.audiofx.DynamicsProcessing;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Silences whatever other apps are playing without pausing them.
 *
 * <p>Android has no per-app volume, and TVs have a single volume for everything. What it does allow
 * is attaching a sound effect to another app's audio session, so we attach one that turns the level
 * all the way down. Session numbers are only listed in the audio service's report, which takes the
 * DUMP permission, granted once over adb. Android removes the effects if our process dies, so the
 * show can't get stuck on mute.
 */
final class ShowMuter {
    private static final String TAG = "SplitCast";
    private static final float SILENCE_DB = -200f;
    private static final long RECHECK_MS = 3000;

    private final Context context;
    private final AudioManager audioManager;
    private final Handler handler;
    private final Runnable update = this::update;
    private final Map<Integer, DynamicsProcessing> effects = new HashMap<>(); // handler thread only
    private volatile boolean active;
    private boolean warned;

    /** Episodes, adverts and app switches open new sessions, so look again whenever playback changes. */
    private final AudioManager.AudioPlaybackCallback playbackChanged = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
            handler.removeCallbacks(update);
            handler.post(update);
        }
    };

    ShowMuter(Context context) {
        this.context = context;
        audioManager = context.getSystemService(AudioManager.class);
        HandlerThread thread = new HandlerThread("show-muter");
        thread.start();
        handler = new Handler(thread.getLooper());
        audioManager.registerAudioPlaybackCallback(playbackChanged, handler);
    }

    static boolean isAllowed(Context context) {
        return context.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED;
    }

    void setActive(boolean active) {
        if (this.active == active) return;
        this.active = active;
        handler.removeCallbacks(update);
        handler.post(update);
    }

    void shutdown() {
        audioManager.unregisterAudioPlaybackCallback(playbackChanged);
        active = false;
        handler.removeCallbacks(update);
        handler.post(update);
        handler.getLooper().quitSafely();
    }

    private void update() {
        if (!active) {
            effects.values().forEach(DynamicsProcessing::release);
            effects.clear();
            return;
        }
        if (isAllowed(context)) {
            String dump = readAudioReport();
            if (dump != null) apply(PlaybackDump.otherAppSessions(dump, Process.myUid()));
        }
        handler.removeCallbacks(update);
        handler.postDelayed(update, RECHECK_MS);
    }

    private void apply(Set<Integer> sessions) {
        for (Iterator<Map.Entry<Integer, DynamicsProcessing>> it = effects.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, DynamicsProcessing> e = it.next();
            if (sessions.contains(e.getKey())) continue;
            e.getValue().release();
            it.remove();
        }
        for (int session : sessions) {
            if (!effects.containsKey(session)) mute(session);
        }
    }

    private void mute(int session) {
        DynamicsProcessing effect = null;
        try {
            effect = new DynamicsProcessing(Integer.MAX_VALUE, session, null);
            effect.setInputGainAllChannelsTo(SILENCE_DB);
            effect.setEnabled(true);
            effects.put(session, effect);
            Log.i(TAG, "muted audio session " + session);
        } catch (RuntimeException e) {
            if (effect != null) effect.release();
            if (!warned) Log.w(TAG, "can't mute audio session " + session, e);
            warned = true;
        }
    }

    /** What {@code dumpsys audio} prints. */
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})
    private String readAudioReport() {
        try {
            IBinder service = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, Context.AUDIO_SERVICE);
            if (service == null) return null;
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
                try (ParcelFileDescriptor out = pipe[1]) {
                    service.dumpAsync(out.getFileDescriptor(), new String[0]);
                }
                ByteArrayOutputStream text = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) > 0) text.write(buffer, 0, n);
                return text.toString("UTF-8");
            }
        } catch (Exception e) {
            if (!warned) Log.w(TAG, "can't read the audio report", e);
            warned = true;
            return null;
        }
    }
}
