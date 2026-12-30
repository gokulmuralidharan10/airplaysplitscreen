package com.splitcast.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/** The floating window over the current app. Main thread only. */
final class OverlayWindow {
    private static final int ACCENT = 0xFFFFB703;

    private final Context context;
    private final Settings settings;
    private final WindowManager windowManager;

    private FrameLayout root;
    private TextureView video;
    private Surface surface;
    private TextView message;
    private TextView hint;
    private WindowManager.LayoutParams params;
    private int sourceWidth;
    private int sourceHeight;

    OverlayWindow(Context context, Settings settings) {
        this.context = context;
        this.settings = settings;
        windowManager = context.getSystemService(WindowManager.class);
    }

    boolean isShown() {
        return root != null;
    }

    /** @param onSurface receives the surface to draw video on, once it exists */
    void show(int width, int height, Consumer<Surface> onSurface) {
        hide();
        sourceWidth = width;
        sourceHeight = height;

        root = new FrameLayout(context);
        root.setBackgroundColor(Color.BLACK);

        video = new TextureView(context);
        video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int w, int h) {
                surface = new Surface(texture);
                onSurface.accept(surface);
            }

            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int w, int h) {}

            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                return true;
            }

            @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
        });
        root.addView(video);

        message = new TextView(context);
        message.setTextColor(Color.WHITE);
        message.setTextSize(16);
        message.setGravity(Gravity.CENTER);
        root.addView(message, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        hint = new TextView(context);
        hint.setTextColor(Color.WHITE);
        hint.setBackgroundColor(0xCC000000);
        hint.setTextSize(12);
        hint.setPadding(16, 12, 16, 12);
        hint.setVisibility(View.GONE);
        root.addView(hint, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // Not FLAG_NOT_TOUCHABLE: Android 12+ makes such overlays see-through.
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.setTitle("SplitCast");
        applyLayout();
        windowManager.addView(root, params);
    }

    void hide() {
        if (root == null) return;
        windowManager.removeViewImmediate(root);
        if (surface != null) surface.release();
        root = null;
        surface = null;
    }

    void setSourceSize(int width, int height) {
        sourceWidth = width;
        sourceHeight = height;
        refresh();
    }

    void setMessage(String text) {
        if (root != null) message.setText(text);
    }

    /** Makes the window invisible without losing the video surface. */
    void setConcealed(boolean concealed) {
        if (root == null) return;
        params.alpha = concealed ? 0f : 1f;
        windowManager.updateViewLayout(root, params);
    }

    /** Shows the controls and a border; null hides them. */
    void setHint(String text) {
        if (root == null) return;
        hint.setText(text);
        hint.setVisibility(text == null ? View.GONE : View.VISIBLE);
        GradientDrawable border = null;
        if (text != null) {
            border = new GradientDrawable();
            border.setStroke(6, ACCENT);
        }
        root.setForeground(border);
    }

    /**
     * Re-reads the layout settings and moves the window there.
     *
     * @return whether the window's position or size changed
     */
    boolean refresh() {
        if (root == null) return false;
        int x = params.x, y = params.y, width = params.width, height = params.height;
        applyLayout();
        windowManager.updateViewLayout(root, params);
        return x != params.x || y != params.y || width != params.width || height != params.height;
    }

    @SuppressWarnings("deprecation") // the replacement needs a newer Android than we support
    private void applyLayout() {
        DisplayMetrics screen = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(screen);
        WindowLayout layout = WindowLayout.compute(settings.preset(), screen.widthPixels, screen.heightPixels,
                sourceWidth, sourceHeight, settings.scale(), settings.dx(), settings.dy());
        params.x = layout.x;
        params.y = layout.y;
        params.width = layout.width;
        params.height = layout.height;
        video.setLayoutParams(new FrameLayout.LayoutParams(layout.videoWidth, layout.videoHeight, Gravity.CENTER));
    }
}
