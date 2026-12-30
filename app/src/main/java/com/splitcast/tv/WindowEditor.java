package com.splitcast.tv;

import android.os.Handler;
import android.view.KeyEvent;

import java.util.function.BooleanSupplier;

/**
 * Remote-control editing of the window while another app is in front. Holding Menu starts it;
 * until then every button goes to the app being watched. Main thread only.
 */
final class WindowEditor {
    private static final long HOLD_MS = 700;
    private static final long IDLE_MS = 12_000;
    private static final double STEP = 0.02;
    private static final double SCALE_STEP = 0.05;

    private final Handler handler;
    private final Settings settings;
    private final OverlayWindow window;
    private final Runnable onSoundChanged;
    private final BooleanSupplier canMuteShow;
    private final Runnable start = this::start;
    private final Runnable stop = this::stop;
    private boolean editing;
    /** The button whose press ended editing; its release must not reach the app either. */
    private int swallowUp = KeyEvent.KEYCODE_UNKNOWN;

    WindowEditor(Handler handler, Settings settings, OverlayWindow window, Runnable onSoundChanged,
            BooleanSupplier canMuteShow) {
        this.handler = handler;
        this.settings = settings;
        this.window = window;
        this.onSoundChanged = onSoundChanged;
        this.canMuteShow = canMuteShow;
    }

    /** @return true to keep the button from the app underneath */
    boolean onKey(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (!down && code == swallowUp) {
            swallowUp = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if (!editing) {
            if (code == KeyEvent.KEYCODE_MENU && window.isShown()) {
                if (!down) handler.removeCallbacks(start);
                else if (event.getRepeatCount() == 0) handler.postDelayed(start, HOLD_MS);
            }
            return false;
        }
        if (code == KeyEvent.KEYCODE_MENU && !down) {
            return false; // end of the hold that started editing; the app saw the press
        }
        return down ? onEditKey(code) : isEditKey(code);
    }

    private boolean onEditKey(int code) {
        if (!isEditKey(code)) return false;
        handler.removeCallbacks(stop);
        handler.postDelayed(stop, IDLE_MS);
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: move(-STEP, 0); break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: move(STEP, 0); break;
            case KeyEvent.KEYCODE_DPAD_UP: move(0, -STEP); break;
            case KeyEvent.KEYCODE_DPAD_DOWN: move(0, STEP); break;
            case KeyEvent.KEYCODE_MEDIA_REWIND: resize(-SCALE_STEP); break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: resize(SCALE_STEP); break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                settings.setPreset(settings.preset().next());
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                settings.setSoundMode(settings.soundMode().next());
                onSoundChanged.run();
                break;
            default: // Back
                swallowUp = code;
                stop();
                return true;
        }
        window.refresh();
        showHint();
        return true;
    }

    private static boolean isEditKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_BACK:
                return true;
            default:
                return false;
        }
    }

    private void start() {
        if (!window.isShown()) return;
        editing = true;
        showHint();
        handler.postDelayed(stop, IDLE_MS);
    }

    void stop() {
        handler.removeCallbacks(start);
        handler.removeCallbacks(stop);
        editing = false;
        window.setHint(null);
    }

    /** Ignores presses that would push past the edge, so they don't have to be undone later. */
    private void move(double dx, double dy) {
        double oldX = settings.dx();
        double oldY = settings.dy();
        settings.setOffset(oldX + dx, oldY + dy);
        if (!window.refresh()) settings.setOffset(oldX, oldY);
    }

    private void resize(double by) {
        double old = settings.scale();
        settings.setScale(Math.max(WindowLayout.MIN_SCALE, Math.min(WindowLayout.MAX_SCALE, old + by)));
        if (!window.refresh()) settings.setScale(old);
    }

    private String soundLabel() {
        SoundMode mode = settings.soundMode();
        return mode.label + (mode == SoundMode.PHONE && !canMuteShow.getAsBoolean() ? " (needs setup)" : "");
    }

    private void showHint() {
        window.setHint(settings.preset().label
                + "\nOK: next layout"
                + (settings.preset().isHalf() ? "" : "\nArrows: move\n⏪ ⏩: smaller / bigger")
                + "\n⏯: sound: " + soundLabel()
                + "\nBack: done");
    }
}
