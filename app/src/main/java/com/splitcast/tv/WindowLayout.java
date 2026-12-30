package com.splitcast.tv;

/** Works out where the mirrored picture goes on the TV. Pure arithmetic, no Android types. */
final class WindowLayout {
    enum Preset {
        SIDE_RIGHT("Side panel, right"),
        SIDE_LEFT("Side panel, left"),
        HALF_RIGHT("Half screen, right"),
        HALF_LEFT("Half screen, left"),
        TOP_RIGHT("Corner, top right"),
        TOP_LEFT("Corner, top left"),
        BOTTOM_RIGHT("Corner, bottom right"),
        BOTTOM_LEFT("Corner, bottom left");

        final String label;

        Preset(String label) {
            this.label = label;
        }

        Preset next() {
            return values()[(ordinal() + 1) % values().length];
        }

        boolean isHalf() {
            return this == HALF_RIGHT || this == HALF_LEFT;
        }

        boolean isSide() {
            return this == SIDE_RIGHT || this == SIDE_LEFT;
        }

        boolean isRight() {
            return this == SIDE_RIGHT || this == HALF_RIGHT || this == TOP_RIGHT || this == BOTTOM_RIGHT;
        }

        boolean isTop() {
            return this == TOP_RIGHT || this == TOP_LEFT;
        }
    }

    static final double MIN_SCALE = 0.4;
    static final double MAX_SCALE = 2.0;

    /** Window position and size on screen. */
    final int x, y, width, height;
    /** Picture size; smaller than the window only in the half-screen presets. */
    final int videoWidth, videoHeight;

    private WindowLayout(int x, int y, int width, int height, int videoWidth, int videoHeight) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.videoWidth = videoWidth;
        this.videoHeight = videoHeight;
    }

    /**
     * @param scale size relative to the preset's natural size
     * @param dx    horizontal nudge from the preset position, as a fraction of screen width
     * @param dy    vertical nudge, as a fraction of screen height
     */
    static WindowLayout compute(Preset preset, int screenW, int screenH, int sourceW, int sourceH,
            double scale, double dx, double dy) {
        if (sourceW <= 0 || sourceH <= 0) {
            sourceW = 9;
            sourceH = 16;
        }
        if (preset.isHalf()) {
            int w = screenW / 2;
            int[] video = fit(sourceW, sourceH, w, screenH);
            return new WindowLayout(preset.isRight() ? screenW - w : 0, 0, w, screenH, video[0], video[1]);
        }

        double boxW = screenW * (preset.isSide() ? 0.5 : 0.35);
        double boxH = screenH * (preset.isSide() ? 1.0 : 0.5);
        int[] size = fit(sourceW, sourceH,
                Math.min(boxW * scale, screenW), Math.min(boxH * scale, screenH));

        int margin = preset.isSide() ? 0 : screenH / 40;
        int x = preset.isRight() ? screenW - size[0] - margin : margin;
        int y = preset.isSide() ? (screenH - size[1]) / 2
                : preset.isTop() ? margin : screenH - size[1] - margin;
        x = clamp(x + (int) Math.round(dx * screenW), 0, screenW - size[0]);
        y = clamp(y + (int) Math.round(dy * screenH), 0, screenH - size[1]);
        return new WindowLayout(x, y, size[0], size[1], size[0], size[1]);
    }

    private static int[] fit(int sourceW, int sourceH, double maxW, double maxH) {
        double ratio = Math.min(maxW / sourceW, maxH / sourceH);
        return new int[] {
            Math.max(2, (int) Math.round(sourceW * ratio)), Math.max(2, (int) Math.round(sourceH * ratio))
        };
    }

    static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
