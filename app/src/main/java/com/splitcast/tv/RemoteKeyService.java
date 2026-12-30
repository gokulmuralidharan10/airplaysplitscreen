package com.splitcast.tv;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Passes remote button presses to the window editor. Android only offers this to accessibility services. */
public final class RemoteKeyService extends AccessibilityService {
    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        MirrorService service = MirrorService.current();
        return service != null && service.onRemoteKey(event);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override public void onInterrupt() {}
}
