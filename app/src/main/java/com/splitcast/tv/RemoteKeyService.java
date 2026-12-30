package com.splitcast.tv;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Passes remote button presses to the window editor. Android only offers this to accessibility services. */
public final class RemoteKeyService extends AccessibilityService {
    private static boolean connected;

    /** Whether Android is really delivering buttons, not just whether the setting is on. */
    static boolean isConnected() {
        return connected;
    }

    @Override
    protected void onServiceConnected() {
        connected = true;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        connected = false;
        return super.onUnbind(intent);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        MirrorService service = MirrorService.current();
        return service != null && service.onRemoteKey(event);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override public void onInterrupt() {}
}
